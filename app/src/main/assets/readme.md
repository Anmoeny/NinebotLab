# 九号仪控 · 与上游仓库的差异

把 [EVWD1337/NinebotDebug](https://github.com/EVWD1337/NinebotDebug)（MIT）裁成只做
**蓝牙连接 + 自备固件刷写**的本机工具，界面全部重写。

这份文档只记录**和上游的差异**；版本演进见 App 内「关于 → 更新日志」。

## 上游基线

- 仓库：`EVWD1337/NinebotDebug`
- 取用：`app/src/main/assets` 下那批 `.bin` 固件、`com.reawork.tftpatcher` 的协议实现
- 上游原本是带 TFT 主题工坊、灯光控制、功率诊断的多功能调试器

## 保留（原样搬运）

- `VehicleBleClient`：连接、鉴权、握手、DIS / TFT 的 IAP 流程与 CRC 校验
- `NinebotTea` / `NinebotEncryption2`：加密与签名
- `EncryptedNotificationBuffer`：加密通知缓冲
- `TftWifiOtaClient`：TFT 的 Wi-Fi 高速通道（TCP 16868）
- 序列号匹配规则、`0x01` / `0x23` 两个写入目标

## 删除

- TFT 主题工坊整套（主题包构建、图片导入、`Unit02ThemeBuilder`、`NbTheme`）
- 灯光设置、油门联动灯效、呼吸灯、功率峰值与功率诊断
- 仪表形态（Dash）设定
- 随包内置固件库（改为按需在线下载）
- 配对密钥的本地保存与读取（1.3.0 移除，每次连接都重新配对）
- 启动动画
- 「用 50% 油门开度触发模拟氮气」这类模拟功能

## 新增

- **救砖模式**：手输 SN，配对成功后自动写入所选固件，TFT 支持中途停止（仅 TFT 可停）
- **氛围灯工坊**：把静态灯效配置写进 DIS 灯效底包再刷入（9+1 车型，三分区灯效 + 氮气触发 + 可选解 25 表显上限），不占用蓝牙通道
- **固件下载**：下载源从仓库根目录的 `node_url.xml` 读取（下拉选择，节点名取 `name`，没有则用仓库作者名），按体积分类（全部 / DIS <1MB / TFT ≥1MB），下载到 `data/firmware`，支持多任务（最多 3 并发）、镜像重试
- **刷写记录与自动备份**：每次写入把字节备份到 `data/flash_backup`，救砖走 `data/rescue_backup`，各留 5 份
- **运行日志**：全局缓冲（500 行）+ `data/logs` 落盘（上限 10 个文件）+ 独立页面
- **车型表**：内置表 + `data/vehicle_models.json` 本地增删
- **已配对设备记忆**：扫描列表里置顶并高亮，不限于一台
- **自动更新**：启动查 GitHub Release，可在线下载并拉起安装器（自写只读 `ContentProvider` 分发 APK）

## 改写

- UI 全部自绘：无 AndroidX、无 Material（`AppUi` / `LabActionButton` / `UiIconView` / `MarkdownView`）
- 首页三个页签：「连接刷写」「救砖模式」「氛围灯工坊」；顶部右侧「更多」（固件下载 / 运行日志 / 车型过滤 / 关于）
- 关于页与更新日志都用 `MarkdownView` 渲染 `assets` 下的 markdown

## 结构

```
app/src/main/java/com/ninebot/lab/
  MainActivity          连接刷写 + 救砖 + 灯效工坊 + 控制台
  LightingStudioPage    氛围灯工坊页面
  LightingFirmwareBuilder  DIS 灯效底包打包（TEA / CRC32 / 配置块）
  LightingStudioConfig  三区灯效配置模型
  MoreActivity          更多导航
  FirmwareDownloadActivity  固件下载
  RunLogActivity        运行日志
  ModelFilterActivity   车型过滤
  AboutActivity         关于
  ChangelogActivity     更新日志
  FlashVault            刷写记录与备份
  FirmwareRepository    远端清单与下载
  PairedDeviceStore     已配对设备
  RunLog                全局日志缓冲
  LabScrollView         固定高度列表框
node_url.xml            固件下载节点清单（JSON：name + GitHub tree 地址）
firmware/               按车型归档的本地固件（不进 App 包，只做备份）
app/src/main/assets/
  readme.md             本文档
  changelog.md          版本更新日志
```

## 构建

- JDK 17，compileSdk 34，minSdk 26，无第三方依赖
- `./gradlew assembleDebug`，`local.properties` 写 `sdk.dir`

## 权限

- 蓝牙扫描 / 连接（Android 12+ 的 `BLUETOOTH_SCAN`、`BLUETOOTH_CONNECT`）
- 网络（固件清单与下载）
- 附近的 Wi-Fi 设备（TFT 走 Wi-Fi 通道时需要）

## 风险

- 写错固件会让控制器或仪表无法启动，救砖模式就是为这种情况准备的
- 上游的加密与 CRC 逻辑未改动，能做的就是原样重放这些帧
- 备份只在 App 私有目录，卸载即丢失
