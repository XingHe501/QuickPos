# QuickPOS · 轻扫收银

一款**离线优先、单机轻量**的 Android 扫码收银应用（应用 ID：`com.quickpos.app`，最低支持 Android 8.0 / API 26），适合小商店、便利店、摊位及个体零售场景。

本地收银与商品管理**无需登录账号、不依赖云端服务**；摄像头识别使用 CameraX + 随 APK 打包的 Google ML Kit 离线条码模型，首次运行即可直接离线扫码。

## 核心特性

- **极速离线扫码收银**：支持 `EAN-13 / EAN-8 / UPC-A / UPC-E / Code 128 / Code 39` 六种常见一维码，内置防重扫与移出重识控制（默认 200ms，支持自定义 0–5000ms）；支持外接 USB / 2.4G / 蓝牙 HID 键盘模式扫码枪。
- **混合算账体验**：扫码商品、手输金额计算器与无码快捷商品（如塑料袋、散装称重，支持拖拽排序）同单汇总，一键结账并持久化保存未结账购物车。
- **多种高效建档方式**：
  - 常规扫码录入（常用售价胶囊、可选点选即保存）
  - **同价锁定连续录入**（适合大批量同价小商品免弹窗连扫建档）
  - **批量采集**（先扫货存草稿，稍后集中填价提交）
- **商品与分类管理**：支持二级分类（大分类 / 小分类）、名称/全拼/拼音首字母/模糊子序列/条码多词联合检索、左滑删除与跨页批量删除。
- **销售统计与导出**：按今日 / 昨日 / 近 7 天 / 本月 / 自定义日期统计销售额、单数、件数、客单价及销量前十，支持导出 UTF-8 CSV 销售明细。
- **可选联网查码与本地条码缓存**：默认「仅本地」；可按需开启阿里云市场条码查询接口（支持自定义同协议 HTTPS 接口地址），命中结果自动写入本机 `barcode_cache` 缓存，避免重复消耗额度。
- **多设备同步与完整备份**：
  - 支持 **WebDAV 双向同步**（坚果云 / Nextcloud / OwnCloud / InfiniCLOUD / 自定义 HTTPS）与离线 JSON 同步包，按时间戳合并商品、删除墓碑、无码快捷项与条码缓存。
  - 支持 `.qsb` 完整逻辑备份（含 SHA-256 完整性校验、独立临时库预演校验与恢复前本地自动副本回退），并支持商品与条码缓存 CSV 导入导出。

## 权限与安全边界

- 仅声明 `CAMERA`（摄像头扫码）、`VIBRATE`（扫码震动反馈）与 `INTERNET`（可选条码查询与 WebDAV 同步），并在清单中主动移除第三方传递引入的 `ACCESS_NETWORK_STATE`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` 权限。
- 禁用明文 HTTP（`usesCleartextTraffic="false"`）与系统自动云备份（`allowBackup="false"`）。
- 阿里云 AppCode 与 WebDAV 密码仅通过 **Android Keystore (AES-256-GCM)** 加密存于本机私有存储，不随 `.qsb` 备份或 CSV/JSON 同步包导出。
- **安全提醒**：`.qsb` 完整备份文件（含商品、订单与设置）用于完整性校验而非文件加密；请妥善保管本地备份，并在启用 WebDAV 同步时使用个人可信的私密网盘服务。

## 文档与示例资源

- 使用手册：[docs/使用说明.md](docs/使用说明.md)
- 存储与事务架构：[docs/数据库设计.md](docs/数据库设计.md)
- 导入模板与示例数据：
  - [samples/商品导入模板.csv](samples/商品导入模板.csv)（空白标准 8 列模板）
  - [samples/国内商品库.csv](samples/国内商品库.csv)（2,149 条常见商超条码与二级分类参考数据，**其中售价仅为参考示例，请按门店实际售价核对或直接导入「条码缓存」使用**）
  - [samples/验收用两件商品.csv](samples/验收用两件商品.csv)（配合测试条码页使用）
- 辅助工具：
  - [tools/inspect_qsb.py](tools/inspect_qsb.py)（桌面端查看 `.qsb` 备份结构、校验 SHA-256 并导出 JSON / SQLite）
  - [tools/test-barcodes.html](tools/test-barcodes.html)（A4 可打印实拍验收 EAN-13 条码页）

## 构建与测试

**构建环境**：JDK 21+（推荐 JDK 21 或 JDK 25）、Gradle 9.6.0（Wrapper 已内置）、AGP 9.5.3、Kotlin / Compose 2.3.10、Android SDK Platform 35、Build-Tools 36.0.0（Java/Kotlin 输出 JVM 17 字节码）。

### 命令行构建

Windows（PowerShell）：

```powershell
# 运行单测、构建 QA 测试包及 Debug APK，并输出权限与 SHA-256
.\build-apk.ps1

# 构建开启 R8 混淆与资源压缩的 Release APK（未签名包，正式发布请自行签名）
.\build-apk.ps1 -Release

# 连接测试设备运行 Android 仪器测试（独立 .qa 包名，不影响正式数据）
.\build-apk.ps1 -DeviceTests
```

macOS / Linux / Android Studio 终端：

```bash
# 运行 JVM 单元测试并构建 Debug APK
./gradlew :app:testQaUnitTest :app:assembleDebug

# 构建 Release APK（已开启 R8 代码与资源压缩）
./gradlew :app:assembleRelease

# 运行真机 / 模拟器仪器测试
./gradlew :app:connectedQaAndroidTest
```

> 正式安装使用建议在 Android Studio 中通过 **Build → Generate Signed App Bundle or APK** 使用自有签名密钥打包，并妥善保管 keystore。覆盖升级须保持同一包名、同一签名并递增 `versionCode`。

## 项目目录结构

```text
QuickPOS/
├── LICENSE                                    MIT 开源协议
├── README.md                                  项目说明
├── settings.gradle.kts / build.gradle.kts     Gradle 顶层构建配置
├── build-apk.ps1                              Windows 构建与单测检查脚本
├── docs/                                      使用说明与数据库架构设计文档
├── samples/                                   CSV 导入模板与示例商品库
├── tools/                                     .qsb 备份解析脚本与实拍测试条码页
└── app/
    ├── build.gradle.kts                       应用模块配置（AGP 9.5.3 / Compose / Room / KSP / R8）
    ├── proguard-rules.pro                     Release R8 混淆保留规则
    ├── schemas/                               Room KSP 导出的数据库 Schema 快照
    └── src/
        ├── main/java/com/quickpos/app/
        │   ├── MainActivity.kt                应用入口、顶栏/底栏导航与 HID 扫码枪拦截
        │   ├── PosModel.kt                    应用状态与交互 ViewModel
        │   ├── data/
        │   │   ├── db/                        Room 实体、DAO 与 StoreDb（v1）
        │   │   └── ...                        Repository、购物车、结账事务、拼音检索、CSV、.qsb 备份
        │   ├── lookup/                        条码查询设置、阿里云客户端、并发去重与缓存协调
        │   ├── scanner/                       CameraX 取景、ML Kit 识别、防重状态机与 HID 缓冲
        │   ├── sync/                          JSON 同步引擎、WebDAV 加密配置、协议客户端与同步协调器
        │   └── ui/
        │       ├── theme/ & components/       配色主题与公共基础组件
        │       ├── scanner/                   收银混合算账、扫码录入与批量采集界面
        │       ├── catalog/                   商品列表、批量删除、二级分类管理、编辑器与底部弹窗
        │       ├── history/                   销售统计与订单明细界面
        │       ├── quickitems/                无码快捷商品管理界面
        │       └── settings/                  设置页与导入/同步/恢复预览确认弹窗
        ├── test/                              JVM 单元测试
        └── androidTest/                       Room 事务、备份恢复与多设备同步仪器测试
```

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
