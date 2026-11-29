#!/usr/bin/env bash
# N1遥控器 一键打包脚本（无需 Android Studio / Gradle）
set -e

ROOT="$(cd "$(dirname "$0")" && (pwd -W 2>/dev/null || pwd))"

# Android 命令行工具目录，需含 jdk/ 与 sdk/ 两个子目录。
# 通过环境变量 N1_DEV_HOME 指定，例如：export N1_DEV_HOME=$HOME/android-dev
DEV="${N1_DEV_HOME:-}"
if [ -z "$DEV" ]; then
  echo "[x] 未设置环境变量 N1_DEV_HOME"
  echo "    它应指向含 jdk/ 与 sdk/ 的目录，例如： export N1_DEV_HOME=\$HOME/android-dev"
  exit 1
fi

# Windows(Git Bash) 下的工具带 .exe 后缀，其他平台没有；路径分隔符同理
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) EXE=".exe"; SEP=";" ;;
  *)                    EXE="";     SEP=":" ;;
esac

JAVA="$DEV/jdk/bin/java"
JAVAC="$DEV/jdk/bin/javac"
JAR="$DEV/jdk/bin/jar$EXE"
KEYTOOL="$DEV/jdk/bin/keytool"
BT="$DEV/sdk/build-tools/35.0.0"
ANDROID_JAR="$DEV/sdk/platforms/android-35/android.jar"
LAMBDA_JAR="$BT/core-lambda-stubs.jar"

if [ ! -f "$ANDROID_JAR" ]; then
  echo "[x] 找不到 $ANDROID_JAR"
  exit 1
fi

BUILD="$ROOT/build"
OUT="$ROOT/out"
APP="$ROOT/app/src/main"
VERSION_CODE=10
VERSION_NAME="2.8"
APK_NAME="N1Remote-$VERSION_NAME.apk"

rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$OUT"

echo "[1/7] 编译资源"
"$BT/aapt2$EXE" compile --dir "$APP/res" -o "$BUILD/res.zip"

echo "[2/7] 链接资源与清单"
"$BT/aapt2$EXE" link \
  -o "$BUILD/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  "$BUILD/res.zip" \
  --java "$BUILD/gen" \
  --min-sdk-version 21 \
  --target-sdk-version 34 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME"

echo "[3/7] 编译 Java"
find "$APP/java" "$BUILD/gen" -name "*.java" > "$BUILD/sources.txt"
"$JAVAC" -encoding UTF-8 -nowarn -source 8 -target 8 \
  -bootclasspath "$ANDROID_JAR$SEP$LAMBDA_JAR" \
  -d "$BUILD/classes" \
  @"$BUILD/sources.txt"

if [ ! -f "$BUILD/classes/com/n1remote/MainActivity.class" ]; then
  echo "[x] Java 编译失败"
  exit 1
fi

echo "[4/7] 生成 dex"
find "$BUILD/classes" -name "*.class" > "$BUILD/classes.txt"
"$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --release \
  --lib "$ANDROID_JAR" \
  --min-api 21 \
  --output "$BUILD/dex" \
  $(cat "$BUILD/classes.txt")

echo "[5/7] 组装 APK"
cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
"$JAR" uf "$BUILD/unsigned.apk" -C "$BUILD/dex" classes.dex

echo "[6/7] 对齐 + 签名"
"$BT/zipalign$EXE" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

KS="$ROOT/keystore/n1remote.jks"
PASSFILE="$ROOT/keystore/pass.txt"
if [ ! -f "$KS" ]; then
  mkdir -p "$ROOT/keystore"
  PASS=$(head -c 48 /dev/urandom | base64 | tr -dc 'a-zA-Z0-9' | head -c 16)
  printf '%s' "$PASS" > "$PASSFILE"
  "$KEYTOOL" -genkeypair -v -keystore "$KS" -alias n1remote \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$PASS" -keypass "$PASS" \
    -dname "CN=N1 Remote, OU=Personal, O=Personal, L=Local, C=CN" > /dev/null 2>&1
  echo "      已生成签名证书 keystore/n1remote.jks（密码在 keystore/pass.txt）"
fi

STORE_PASS=$(cat "$PASSFILE")

"$JAVA" -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KS" --ks-key-alias n1remote \
  --ks-pass "pass:$STORE_PASS" --key-pass "pass:$STORE_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$OUT/$APK_NAME" "$BUILD/aligned.apk"

echo "[7/7] 校验"
"$JAVA" -jar "$BT/lib/apksigner.jar" verify --print-certs "$OUT/$APK_NAME" | head -4
"$BT/aapt2$EXE" dump badging "$OUT/$APK_NAME" | grep -E "^package|^launchable-activity|^sdkVersion|^targetSdkVersion|^uses-permission" | head -10

# 旧版本不删除，统一移到 out/archive/，方便回滚对比
for f in "$OUT"/*.apk "$OUT"/*.idsig; do
  [ -e "$f" ] || continue
  b=$(basename "$f")
  case "$b" in
    "$APK_NAME"*) continue ;;
  esac
  mkdir -p "$OUT/archive"
  mv -f "$f" "$OUT/archive/$b"
done

echo
echo "✔ 打包完成：$OUT/$APK_NAME"
ls -lh "$OUT/$APK_NAME"
