# SwitchConsole · 安卓交换机串口助手

## 现场使用

1. 用 USB 串口线连接手机和交换机。打开「控制台 → 终端」，确认设备名、波特率和提示符。串口连通不代表已登录。
2. 如果出现 Password，请在终端输入密码。等到出现设备命令提示符后再切换到「对话」。不要在对话里填写登录口令。
3. 华为 VRP 可输入「查看 Console 口认证方式」。对话助手读取 Console 0 的认证状态。没有配置模型密钥时，精确匹配的 Console 查询和取消密码请求使用本地规则。
4. 核对变更范围后再执行。取消认证后，任何能接触 Console 线的人都可以直接登录。程序不自动生成密码，也无法从密文恢复旧密码。
5. 在终端核对 CON 0 行。P 表示密码，A 表示 AAA，N 表示免认证。配置核验通过后，退出当前会话再重新登录，才能验证真实登录行为。保存会写入整台设备的运行配置，请先核对其他未保存变更。

### 横屏工作区

左侧终端保留命令与原始回显。可横向滚动或打开换行，用 A+ 和 A− 调整字号。右侧可查看助手、端口和本次记录。点「全屏终端」可展开回显。连接设备后等探测结束，便可读取端口状态或开始巡检。巡检结果可以导出 CSV，供 Excel 打开。保存的端口快照在设备成功回读后会附上变更对比。

终端底部提供「查看当前配置」「返回上一级」「保存到本机」。查看和备份读取整机当前运行配置。备份成功读取后，可用安卓文件选择器把文本保存到手机目录。返回上一级只在配置视图可用。

### 离线语音输入

在「对话」点麦克风，授权后按住说话，松开转文字，上滑取消。单次最长 60 秒。识别结果追加到输入框，核对端口号、英文缩写和数字后再点发送。录音不落盘、不上传。发送后的文字按助手逻辑处理，调用云端对话模型仍需网络及对应密钥。升级时移除旧的语音服务设置。

安装包包含 [Vosk 中文模型](https://alphacephei.com/vosk/models) vosk-model-small-cn-0.22，首次识别在应用私有目录解压，需额外约 66 MiB 空间。模型无需另行下载。模型压缩包 SHA-256 为 `3af8b0e7e0f835ae9d414ce5df580237a3cfb08d586c9fbbb0f7ff29ad5b14ba`。开源声明见 app/src/main/assets/ThirdPartyNotices.txt。

### 故障定位

| 现象 | 处理 |
| --- | --- |
| 出现 Please Press ENTER | 会话已经结束，按回车并查看下一条提示 |
| 终端等待文件名 | 当前仍处在保存交互中，先完成或取消该交互 |
| 设备拒绝命令 | 查看报错位置和当前视图，核对修正卡片。修正后仍需要确认 |
| 检查结果为空或串口超时 | 查看终端并重新探测，核实当前配置后再操作 |

### 项目结构

| 目录 | 职责 |
| --- | --- |
| transport | USB、蓝牙和模拟交换机的连接与字节收发 |
| serial | 识别提示符、采集回显、分页、识别厂商、提取认证状态和遮盖密码 |
| ai | 处理对话、查询、变更卡片、错误反馈和核验 |
| safety | 校验只读及变更命令，识别上联风险 |
| storage | 设置、审计和快照 |
| ui、voice | Compose 界面、语音输入和播报 |

调试版包名为 `com.switchconsole.ai.debug`，与原版分开安装和存储。GitHub Actions 的临时签名可能随构建变化。要长期覆盖升级，请使用固定的签名密钥并独立保管。

免 Root 的独立原生 Android App（Kotlin + Jetpack Compose + `usb-serial-for-android`），支持使用普通 Android 手机通过 Type-C 转 RJ45 Console 线直连交换机 Console 口，通过内置普通话识别与 OpenAI 兼容大模型，以 **ReAct“先侦察后生成”** 方式安全完成多品牌交换机的查询与配置修改。

## 核心特性

### 1. 免 Root USB 串口与多形态接入（优先适配 FTDI FT232R）
- 基于 [`usb-serial-for-android`](https://github.com/mik3y/usb-serial-for-android) 实现免 Root 有线直连串口读写，**优先适配实测线材 FTDI FT232R / FT232RL（VID `0x0403` / PID `0x6001`）**：
  - **插线即用**：有线串口线一端接交换机 Console 口、一端插手机授权后，App 自动建立连接并探测交换机品牌指纹；
  - **FT232R 硬件联调优化**：打开与切换波特率时自动拉高 `DTR/RTS` 并执行 `purgeHwBuffers(true, true)` 清理芯片 FIFO 杂波；
  - **9600 bps 防丢字节节流**：低速波特率下分片发送（≤48 字节/片），避免老款交换机 Console 口 UART FIFO 溢出；
  - 连接期间自动保持屏幕常亮。
- 同时完整兼容 **WCH CH340/CH341/CH9102、Silicon Labs CP2102/CP210x、Prolific PL2303、USB CDC/ACM**。
- 默认 `9600 8N1`，支持一键切换与自动试探 `115200`。
- 预留并实现了 **蓝牙串口（SPP/RFCOMM）** 扩展通道。
- 内置 **3 品牌离线仿真交换机**（中兴 ZXR10 5950/9904 V3、华为 VRP、华三 H3C Comware V7），无需物理 Console 线即可完整验收测试。
- 保留完整实时串口终端与手动 CLI 输入栏，**弱网/无网或需要登录鉴权时随时可手动接管**。

### 2. 自动初始化与多品牌指纹识别
- 连接后自动识别设备提示符（`<HUAWEI>`、`[HUAWEI]`、`<H3C>`、`ZXR10#`、`ZXR10(cfg)#`、`Switch#`、`Ruijie#` 等）与登录/提权状态。
- 自动关闭分页显示（`screen-length 0 temporary` / `screen-length disable` / `terminal length 0`），并在命令执行状态机中内置 `--More--` 自动空格翻页兜底。
- 自动执行 `display version` / `show version` 提取厂商、型号与版本（自动区分中兴老 V2 `set vlan` 与新 V3 `switchvlan-configuration` / `gei-0/1/1/1`）。

### 3. ReAct“先侦察后生成”与报错自纠
- **DeepSeek 模型接入**：默认对接 DeepSeek API（`https://api.deepseek.com/v1`），设置页内置 `deepseek-chat`（推荐）与 `deepseek-reasoner` 一键切换，支持填写 API Key 与一键连通性测试。
- **离线语音输入**：内置 Vosk 普通话模型，结果可编辑。语音播报仍由 Android TTS 提供。
- **先侦察后生成**：AI 在修改配置前自动调用受只读白名单保护的 `run_readonly_command`，核实真实接口全称、当前配置、目标 VLAN 是否存在、LLDP/CDP 邻居以及 `?` 帮助语法。
- **报错即刻中止 + AI 自纠**：逐行下发时实时检测 `Error`、`% Invalid`、`Please renew` 等报错关键字，一旦报错立即中止后续命令，将错误上下文回传给 AI 生成修正方案并重新请求人工确认。
- **执行后自动核验**：执行完成后自动复查端口最新配置与 `UP/DOWN` 物理状态并提示执行 `save` / `write`。

### 4. 生产网安全防呆机制（强制）
- **读写分级策略**：只读查询直接执行并播报；配置修改类指令必须弹出「变更确认卡片」，展示设备指纹、当前接口配置、LLDP 级联风险高亮告警、可手动微调的逐行 CLI 命令，确认后才执行。
- **高危命令硬拦截**：代码层硬编码正则黑名单，在语音入口和命令下发入口双重拦截 `reboot`、`reload`、`reset saved-configuration`、`erase`、`format`、`undo/no vlan`、批量 `shutdown` 等高危操作。
- **端口级快照与一键/语音回滚**：每次端口修改前自动留存本地配置快照，支持在「快照」页一键回滚，或直接语音说“撤销刚才的端口修改”。
- **本地审计日志与导出**：按日期持久化记录串口交互、语音原文、AI 提案与执行回显，支持一键导出/分享文本日志。

## 编译与测试

```bash
# 运行全部单元测试（涵盖 4 大验收用例）
gradle testDebugUnitTest

# 编译 Debug APK
gradle assembleDebug
```

编译产物路径：`app/build/outputs/apk/debug/app-debug.apk`
