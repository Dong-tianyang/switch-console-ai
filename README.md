# SwitchConsole AI — Android 手机 Console 口 AI 语音配置交换机工具

免 Root 的独立原生 Android App（Kotlin + Jetpack Compose + `usb-serial-for-android`），支持使用普通 Android 手机通过 Type-C 转 RJ45 Console 线直连交换机 Console 口，通过系统语音识别与 OpenAI 兼容大模型，以 **ReAct“先侦察后生成”** 方式安全完成多品牌交换机的查询与配置修改。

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
- **系统语音（ASR + TTS）**：按住说话使用 Android 系统 `SpeechRecognizer`（中文），关键查询与执行结果由系统 `TextToSpeech` 播报；嘈杂机房也支持“AI文字”快捷输入。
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
