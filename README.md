# N1 遥控器（N1Remote）

给 **斐讯 N1 盒子（YYF 固件）** 用的安卓手机遥控器。纯 Java 手写，**零第三方依赖、不需要 Gradle、不需要 Android Studio**，一个 aapt2 + javac + d8 就能打出 80KB 的 APK。

盒子（YYF 固件）在 `8080` 端口暴露了一个极简 HTTP 接口，收 JSON 键码。这个 App 就是把它包装成一个能用的遥控器：手机和盒子连同一个 WiFi，点一下就能发指令；蓝牙鼠标模式还能把手机变成真正的 HID 鼠标。

> 当前版本：**v2.8**

## 功能

### 三种控制方式

| 模式 | 说明 |
| --- | --- |
| **按键** | 方向、OK、返回、主页、菜单、音量 ±、盒子设置、关机。方向键与音量键支持长按连发 |
| **手势** | 一整块触控板：轻划走一格、按住按节奏连走、滑回中间即停、轻点等于 OK。手势速度可调 |
| **鼠标** | 手机通过蓝牙 HID 把自己伪装成蓝牙鼠标连到盒子，触控板移动光标、轻点单击、按住拖动、两指滚动 |

### 其它

- **局域网自动发现**：并发扫描手机所在 `/24` 网段的 `8080` 端口，列出候选盒子；也可手填 IP
- **文字输入**：面板里打字，逐字符查表转键码发给盒子（电视搜索框里输入片名用）
- **设置面板**：振动开关与强度、连发速度、手势速度、鼠标速度，全部本地持久化
- **蓝牙连接诊断**（v2.7）：已配对设备选择器、连接重试与超时、CoD 类别标注——盒子固件把自己的设备类别报成"手机"，系统会给它画手机图标，这是正常的
- **鼠标手感打磨**（v2.8）：位移分片上报（单帧 ≤6）、单帧位移封顶、默认灵敏度 0.9、新增鼠标速度档位、拖动判定时间放宽

## 环境要求

- **盒子**：斐讯 N1，刷 YYF 固件（自带 `8080` 端口遥控接口）
- **手机**：Android 5.0+（API 21）；**蓝牙鼠标模式需要 Android 9+**（`BluetoothHidDevice`）
- 手机与盒子在同一局域网

## 协议

盒子侧两个接口，都是 `POST`，`Content-Type: application/json`：

```
POST http://<盒子IP>:8080/v1/keyevent
{"keycode": 19, "longclick": false}     # 19 = KEYCODE_DPAD_UP

POST http://<盒子IP>:8080/v1/action
{"action": "setting"}                    # 打开盒子设置页
```

`N1Client` 里对请求做了收敛处理：单次超时 900ms，最多 4 个请求在队列里，超出的直接丢弃，避免长按时把盒子打爆。

## 构建

不需要 Gradle。只要三样东西：

1. **JDK**（含 `keytool`、`jar`）
2. **Android SDK build-tools 35.0.0**（要 `aapt2`、`zipalign`、`lib/d8.jar`、`lib/apksigner.jar`、`core-lambda-stubs.jar`）
3. **Android SDK platform android-35**（要 `android.jar`）

把它们放进同一个目录，结构如下，然后把这个目录告诉构建脚本：

```
<你的工具目录>/
├── jdk/                      # JDK，bin/ 下有 java javac jar keytool
└── sdk/
    ├── build-tools/35.0.0/
    └── platforms/android-35/android.jar
```

```bash
# 环境变量指向上面那个目录
export N1_DEV_HOME=$HOME/android-dev      # Windows: setx N1_DEV_HOME D:\android-dev
```

### Windows

双击 `build.cmd`，或在终端里：

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
```

### Linux / macOS / Windows(Git Bash)

```bash
bash build.sh
```

脚本会自动区分 `.exe` 后缀和 classpath 分隔符。

产物在 `out/N1Remote-<版本>.apk`，旧版本自动归档到 `out/archive/`。

### 签名

首次构建会自动生成 `keystore/n1remote.jks`，随机密码写在 `keystore/pass.txt`。**这两个文件已在 `.gitignore` 里，不会进版本库——请自己备份**，丢了就没法给已安装的用户做覆盖升级。

App 内没有任何网络上传、统计、账号，只有局域网请求和蓝牙。

## 安装

从 [Releases](../../releases) 下载 `N1Remote-2.8.apk` 装到手机即可。首次连接：点右上「扫描」自动找盒子，或手填 IP。

## 目录结构

```
app/src/main/
├── AndroidManifest.xml
├── java/com/n1remote/
│   ├── MainActivity.java      界面与交互总装（模式切换、设置、IP 弹窗）
│   ├── N1Client.java          HTTP 客户端，收键码/动作
│   ├── Discovery.java         局域网 /24 扫描
│   ├── MousePadView.java      鼠标触控板（相对位移、点击、拖动、滚动）
│   ├── GesturePadView.java    手势触控板（方向、连走、轻点）
│   ├── BtMouse.java           蓝牙 HID 设备端实现
│   └── KeyMap.java            字符 → Android 键码查表
└── res/                       纯 XML 画的界面（无图片素材，除 launcher 图标）
build.ps1 / build.sh / build.cmd   三种入口的一键打包
tools/                         图标生成、APK 校验等辅助脚本
```

## 版本历史

| 版本 | 内容 |
| --- | --- |
| v2.4 | 基线：纯 Java 零依赖遥控器（振动、连发、手势计步、IP 发现、版本归档） |
| v2.5 | 文字输入面板（逐字符键码注入） |
| v2.6 | 输入框移到模式切换左侧；新增蓝牙鼠标模式 |
| v2.7 | 蓝牙鼠标连接诊断：已配对设备选择器、重试与超时、CoD 类别标注 |
| v2.8 | 鼠标手感：位移分片上报、单帧封顶、灵敏度 0.9、速度档位、拖动判定放宽 |

## 免责声明

仅用于控制自己家里的设备。接口来自第三方固件（YYF），本项目与斐讯、与固件作者均无关。刷机、改装风险自负。

## License

[MIT](LICENSE)
