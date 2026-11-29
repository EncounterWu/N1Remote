# N1 遥控器（N1Remote）

给 **斐讯 N1 盒子（YYF 固件）** 用的安卓遥控器。

没有方向键按钮——**一整块触控板，拇指划一下走一格，按住就一直走**。纯 Java 手写，零第三方依赖、不需要 Gradle、不需要 Android Studio，一个 `aapt2 + javac + d8` 就能打出 80KB 的 APK。

<p align="center">
  <img src="docs/screenshots/gesture.jpg" width="300" alt="手势模式：一整块触控板控制盒子方向键">
</p>

> 当前版本：**v2.8** · **[⬇ 下载 APK](https://github.com/EncounterWu/N1Remote/releases/download/v2.8/N1Remote-2.8.apk)**

---

## 特色：手势划动控方向

市面上（包括我之前用的那个）手机遥控器，方向键都是屏幕上九个虚拟按钮：上、下、左、右、OK 各占一个小方块。能用，但用着别扭——拇指要在屏幕上找位置，暗光下只能瞎猜，想连按要死死摁住一个小方块，手一偏还容易按成"返回"。

这个项目把整个方向区换成了一块空白触控板。**手指落在哪都行，不用看屏幕**：

| 手指动作 | 盒子收到的指令 |
| --- | --- |
| 从落点向某个方向轻轻一划 | 该方向走一格 |
| 划出后**保持这个姿势不动** | 按节奏继续走，像按住摇杆不放 |
| 手指滑回落点附近 | 立刻停住 |
| 不抬手直接换方向 | 马上按新方向继续走 |
| 几乎没移动就抬指 | 等于按 OK |

关键在于**位移只决定方向，"走多远"由按住的时间决定**——这是摇杆／十字键的真实手感，而不是"滑多远算几格"。所以你可以连续快速翻列表、精准停在某一项、临时反悔往回调，全程拇指不离屏、眼睛不用离开电视。

连走的节奏在设置里可调（慢 / 中 / 快）。

---

## 为什么要重写

家里这台 N1 刷了 YYF 固件之后一直没有遥控器，原装蓝牙遥控早不知道丢哪了，只能拿 USB 鼠标凑合；也试过手机红外，结果 N1 压根没有红外接收窗。

社区里已经有人把这条路走通了，而且开源了完整的安卓实现：**[Jimmuy/N1_controler](https://github.com/Jimmuy/N1_controler)**。它把盒子 `8080` 端口那两个接口（`/v1/keyevent`、`/v1/action`）的用法整理清楚并公开，让后来的人不用再去做协议逆向。我是照着它的思路先做出了能用的版本——**这一步的功劳是它的**。

但用下来觉得方向控制这块还能更顺手，于是交互层整个重做：把九宫格换成触控板（见上一节），把"连发"从死按住某个键改成按住方向不放，再补上局域网自动发现、文字输入、蓝牙鼠标三种兜底。

| | [Jimmuy/N1_controler](https://github.com/Jimmuy/N1_controler) | 本项目 |
| --- | --- | --- |
| 方向控制 | 屏幕上的虚拟方向键 | 一整块触控板，划动控方向 |
| 连接盒子 | 手填 IP，网络变了要重填 | 局域网自动发现，选过一次就记住 |
| 连续移动 | 长按方向键 | 划出方向后保持不动，连走节奏可调 |
| 额外能力 | 基础按键 | 文字输入、蓝牙鼠标模式、振动与速度可调 |
| 分发 | fir.im + 仓库内 APK | GitHub Releases |

两个项目的能力边界是一样的：**都只能关机，不能开机**——开机信号不在这个接口里，得靠智能插座或者遥控器唤醒。

> **致敬**：本项目的思路源自 [Jimmuy](https://github.com/Jimmuy) 的 [N1_controler](https://github.com/Jimmuy/N1_controler)，接口用法来自该项目的文档与 YYF 固件本身。本项目为独立重新实现，未复用其源码与资源。

---

## 关于 AI 辅助开发

这个项目是在 **AI 编程助手（[WorkBuddy](https://www.workbuddy.cn)）辅助下完成的**，分工如实说明：

- **我**：提需求、定交互与手感（比如"位移只决定方向、连走靠按住时间"这个设计）、在真机上逐版试手感并决定下一版改什么、承担全部测试与风险
- **AI**：写代码、画 XML 界面、写构建脚本、排查 adb / aapt / 蓝牙 HID 的具体报错

也就是说：**设计判断和验收是人做的，代码是 AI 敲的**。AI 写的东西不一定都对——比如蓝牙 HID 那部分，第一版报告描述符在真机上直接被盒子拒了，是反复抓日志、试 CoD 类别才调通的。看代码时发现可疑之处，欢迎直接开 Issue。

---

## 三种控制方式

| 模式 | 说明 |
| --- | --- |
| **手势** | 一整块触控板，如上。单手、躺着举着、暗光下都能用 |
| **按键** | 传统虚拟按键：方向、OK、返回、主页、菜单、音量 ±、盒子设置、关机。方向键与音量键支持长按连发 |
| **鼠标** | 手机通过蓝牙 HID 把自己伪装成蓝牙鼠标连盒子：触控板移动光标、轻点单击、按住拖动、两指滚动。适合装 App、点网页这类精细操作 |

三种模式不是互相替代：手势日常翻菜单最快，按键留给习惯实体遥控的人，鼠标负责盒子里那些"非触屏"的 App。

## 其它功能

- **局域网自动发现**：并发扫描手机所在 `/24` 网段的 `8080` 端口，列出候选盒子；也可手填 IP，选过就记住
- **文字输入**：面板里打字，逐字符查表转键码发给盒子（在电视搜索框里输片名用）
- **设置面板**：振动开关与强度、连发速度、手势速度、鼠标速度，全部本地持久化
- **蓝牙连接诊断**（v2.7）：已配对设备选择器、连接重试与超时、CoD 类别标注——盒子固件把自己的设备类别报成"手机"，系统会给它画手机图标，这是正常的
- **鼠标手感打磨**（v2.8）：位移分片上报（单帧 ≤6）、单帧位移封顶、默认灵敏度 0.9、新增鼠标速度档位、拖动判定放宽

---

## 环境要求

- **盒子**：斐讯 N1，刷 YYF 固件（自带 `8080` 端口遥控接口）
- **手机**：Android 5.0+（API 21）；**蓝牙鼠标模式需要 Android 9+**（`BluetoothHidDevice`）
- 手机与盒子在同一局域网

## 安装

下载 **[N1Remote-2.8.apk](https://github.com/EncounterWu/N1Remote/releases/download/v2.8/N1Remote-2.8.apk)**（约 84KB，不需要 Google 服务），或到 [Releases](../../releases) 页看版本说明。

首次使用：点右上角放大镜「扫描」自动找盒子，或点齿轮手填 IP。连上后顶部圆点变绿，就能开始用了。

## 已知限制

- **文字输入只支持 ASCII**：盒子的 `/v1/keyevent` 一次只能带一个键码、带不了 Shift 状态，所以中文、全角标点、需要 Shift 的符号（`? ! ( ) % &` 等）发不过去。这是接口限制，不是偷懒
- 局域网扫描只覆盖手机所在 `/24` 网段；盒子在别的网段就手填 IP
- 蓝牙鼠标模式依赖手机系统支持 HID 设备端，部分国产 ROM 阉割了，表现是提示"这台手机不支持蓝牙鼠标模式"
- 只在 YYF 固件上验证过，原厂固件或其他三方固件是否也开了 `8080` 接口，未知

## 协议

盒子侧两个接口，都是 `POST`，`Content-Type: application/json`：

```
POST http://<盒子IP>:8080/v1/keyevent
{"keycode": 19, "longclick": false}     # 19 = KEYCODE_DPAD_UP

POST http://<盒子IP>:8080/v1/action
{"action": "setting"}                    # 打开盒子设置页
```

`N1Client` 里对请求做了收敛：单次超时 900ms，最多 4 个请求在队列里，超出的直接丢弃，避免长按时把盒子打爆。

---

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

## 目录结构

```
app/src/main/
├── AndroidManifest.xml
├── java/com/n1remote/
│   ├── MainActivity.java      界面与交互总装（模式切换、设置、IP 弹窗）
│   ├── N1Client.java          HTTP 客户端，收键码/动作
│   ├── Discovery.java         局域网 /24 扫描
│   ├── GesturePadView.java    手势触控板（方向、按时间连走、回中、轻点 OK）
│   ├── MousePadView.java      鼠标触控板（相对位移、点击、拖动、滚动）
│   ├── BtMouse.java           蓝牙 HID 设备端实现
│   └── KeyMap.java            字符 → Android 键码查表
└── res/                       纯 XML 画的界面（无图片素材，除 launcher 图标）
build.ps1 / build.sh / build.cmd   三种入口的一键打包
tools/                         图标生成、APK 校验等辅助脚本
docs/screenshots/              README 用的界面截图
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

仅用于控制自己家里的设备。接口来自第三方固件（YYF），本项目与斐讯、与固件作者均无隶属关系。刷机、改装有风险，后果自负。

## License

[MIT](LICENSE) © 2026 EncounterWu
