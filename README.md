# 药箱库存管家 (MediAlert)


[![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0-red.svg)](https://github.com/the-shop/mitnc/blob/v1.0/LICENSE)
家庭药箱库存预警管理应用。通过记录药品库存和用药频率，自动计算耗尽日期，提前提醒补购。

## 功能特性

### 药品管理
- 记录药品通用名、商品名、规格、包装信息
- 支持多种包装单位（盒/支/瓶/板）和剂型（片/粒/支/袋/丸/瓶/贴/枚/板/ml/g/mg）
- 支持停用/重新启用药品

### 扫码与拍照录入（本地记忆 + OCR）
- **扫码录入**：扫描药盒上的药品追溯码（Code 128）或商品条码（EAN-13/UPC-A），命中本地映射后自动预填通用名、商品名、规格、包装单位、剂型与每盒数量
- **本地记忆**：首次录入保存后，包装码与药品模板在本机绑定，下次扫同类包装直接预填；追溯码只保存前7位药品标识码，完整追溯码不落库
- **拍照识别**：端侧中文 OCR（原图+对比度增强双通道）提取通用名、商品名、规格与包装数量，可再拍一面补齐；识别结果只作预填，必须经用户确认后保存
- 全程离线、无网络权限，照片不保存不上传；不记录批号与有效期

### 库存管理
- 支持"3盒+6片"混合输入，自动折算为总剂量
- 补货（采购）、提前消耗（丢失）操作，支持备注原因
- 补货时可选择耗尽日期计算起点：从补充日重新计算，或沿用原消耗起点继续推算，弹窗实时预览补充后预计耗尽日期
- 库存日志记录每次变动

### 用药频率
- 支持"每X天Y剂量"和"每隔X天Y剂量"两种模式
- 自动计算日均消耗量和预计耗尽日期

### 预警提醒（双通道分级递进）
- **日历提醒**：耗尽前4天 22:00，在系统日历创建购药提醒事件
- **App 通知（分级递进）**：未补充库存时逐级提醒，不会只提醒一次
  - 耗尽前4天 22:00：首次提醒（与日历事件同时）
  - 耗尽前2天 22:00：仍未补充，再提醒一次
  - 耗尽前1天 14:00：明天耗尽提醒
  - 耗尽当天 09:00：今天耗尽紧急提醒
- **防误报**：补充库存后耗尽日推远，旧闹钟触发时会先核对库存状态，已补货则静默不发；停用药品取消全部提醒
- **防刷屏**：录入时已错过前几级的，只补发当前最紧迫一级；错过超过24小时的阶段不补发；耗尽超过1天的药品不再提醒
- **合并提醒**：3天内将耗尽的药品合并到同一提醒日
- 支持重设所有提醒（删除旧事件后按当前库存重建）
- 开机自动恢复闹钟；精确闹钟权限未授予时自动降级为非精确闹钟，通知权限未授予时只保留日历提醒

### 数据导入导出
- CSV 格式导出到设备文档目录（UTF-8 BOM，兼容 Excel）
- CSV 格式导入，支持中英文频率文本解析

### 其他
- 深色模式：自动跟随系统主题
- 电池优化引导：提示用户关闭电池优化以确保后台提醒正常

## 权限说明

| 权限 | 用途 |
|-----|------|
| READ/WRITE_CALENDAR | 读写系统日历事件 |
| SCHEDULE_EXACT_ALARM | 设置精确闹钟（Android 12+） |
| POST_NOTIFICATIONS | 显示提醒通知（Android 13+） |
| RECEIVE_BOOT_COMPLETED | 开机重新注册闹钟 |
| CAMERA | 扫码与拍照识别药盒（可选，拒绝后仍可手动录入） |

## 技术栈

- **语言**：Kotlin
- **UI**：Jetpack Compose + Material 3
- **数据库**：Room（含 Migration）
- **架构**：MVVM（ViewModel + StateFlow + Repository）
- **提醒**：AlarmManager 分级递进通知 + 系统日历 ContentProvider
- **扫码/OCR**：CameraX + ML Kit 端侧条码识别与中文文字识别（打包模型，离线可用）
- **导航**：Navigation Compose
- **CSV**：OpenCSV

## 项目结构

```
app/src/main/java/com/handy/medialert/
├── data/
│   ├── entity/          # Medication、StockLog 数据实体
│   ├── dao/             # Room DAO（Flow + suspend）
│   └── database/        # AppDatabase、Migration、TypeConverter
├── repository/          # MedicationRepository（库存操作含日志）
├── alarm/               # AlertPlan（分级提醒计划）、AlarmScheduler、AlarmReceiver、BootReceiver
├── calendar/            # CalendarManager（系统日历 CRUD）
├── reminder/            # ReminderManager（协调闹钟+日历）
├── scan/                # PackageCodeParser、OcrFieldExtractor、PrefillData（扫码/OCR 提取）
├── ui/
│   ├── screens/         # 页面（列表/添加/编辑/停用/合并提醒/设置/扫码录入）
│   ├── components/      # 复用组件（MedicationCard、StockInputDialog 等）
│   └── theme/           # Material3 主题配色
├── viewmodel/           # MedicationViewModel（CSV 导入导出）
├── MainActivity.kt      # 单 Activity + NavHost
└── MediAlertApplication.kt  # Application，DB/Repo 单例，通知渠道
```

## 开发环境与部署依赖

手动安装的只有 **JDK 17** 和 **Android SDK** 两样：Gradle 由项目 wrapper 自动下载，
Kotlin / AndroidX / ML Kit 等库依赖由 Gradle 从 `google()` 与 Maven Central 自动下载
（`settings.gradle.kts` 中另配了阿里云镜像加速）。**不需要 Node.js。**

### 需手动安装的运行依赖

| 依赖 | 版本 | 官方下载 | 说明 |
|------|------|----------|------|
| JDK | **17**（已验证 Oracle JDK 17.0.12） | [Oracle JDK 17 归档](https://www.oracle.com/java/technologies/javase/jdk17-archive-downloads.html) / [Eclipse Temurin 17](https://adoptium.net/temurin/releases/?version=17) | 必须 17：Android Studio 自带的 JBR 21 与 Android SDK platform jar 不兼容；`JAVA_HOME` 须指向 JDK 17 |
| Gradle | **9.9.4**（wrapper 自动下载，无需手动装） | [gradle-9.9.4-bin.zip](https://services.gradle.org/distributions/gradle-9.9.4-bin.zip) / [Gradle 官方发布页](https://gradle.org/releases/) | 2026-12-29 已在 Fedora 上用 `./gradlew`（9.9.4）跑通全部 157 个单元测试 |
| Android cmdline-tools | **24.0** | [Android 官方下载页](https://developer.android.com/studio#command-tools) / [Linux 直链](https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip) | 解压到 `<SDK>/cmdline-tools/latest/`；Windows/macOS 版在官方下载页选对应系统 |
| Android platform-tools | **37.0.3**（含 adb） | 由 sdkmanager 安装（见下） | |
| Android SDK Platform | **android-37.0**（compileSdk / targetSdk 37，minSdk 26） | 由 sdkmanager 安装（见下） | |
| Android SDK Build-Tools | **37.0.0**（`app/build.gradle.kts` 中锁定） | 由 sdkmanager 安装（见下） | |
| Android Studio（可选） | 最新稳定版 | [Android Studio 官方下载](https://developer.android.com/studio) | 只作 IDE 用；不要把它的 JBR 21 设为 `JAVA_HOME` |
| Git（可选） | 任意近期版本 | [Git 官方下载](https://git-scm.com/downloads) | 克隆仓库用 |

Android SDK 组件安装（装好 cmdline-tools 后执行）：

```bash
export ANDROID_HOME=/path/to/android-sdk
yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --sdk_root=$ANDROID_HOME --licenses
$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --sdk_root=$ANDROID_HOME \
    "platform-tools" "platforms;android-37.0" "build-tools;37.0.0"
```

环境变量（bash 示例，fish 把 `export X=Y` 换成 `set -gx X Y`）：

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH
```

首次构建前确认 `JAVA_HOME` 指向 JDK 17。如遇 Room/KSP 编译时 tmpdir 权限错误，
参考 `gradle.properties` 中的注释配置临时目录。

### Gradle 自动下载的依赖（无需手动安装）

来源：[Google Maven](https://maven.google.com)、[Maven Central](https://repo.maven.apache.org/maven2/)、
[Gradle Plugin Portal](https://plugins.gradle.org)。版本以 `build.gradle.kts` 与 `app/build.gradle.kts` 为准：

| 依赖 | 版本 |
|------|------|
| Android Gradle Plugin | 9.2.1 |
| Kotlin（android + compose 插件） | 2.2.10 |
| KSP | 2.3.9 |
| Compose BOM | 2026.06.01 |
| androidx.core:core-ktx | 1.19.0 |
| androidx.lifecycle（runtime / viewmodel） | 2.11.0 |
| androidx.activity:activity-compose | 1.13.0 |
| Room（runtime / ktx / compiler） | 2.8.4 |
| Navigation Compose | 2.9.8 |
| kotlinx-coroutines-android | 1.11.0 |
| CameraX（core / camera2 / lifecycle / view） | 1.7.0 |
| ML Kit barcode-scanning | 17.3.0 |
| ML Kit text-recognition-chinese | 16.0.1 |
| play-services-tasks | 18.2.0 |
| OpenCSV | 5.12.0 |
| 测试：JUnit / MockK / coroutines-test | 4.13.2 / 1.14.11 / 1.11.0 |
| Instrumented 测试：androidx.test ext-junit / core / runner / espresso-core | 1.3.0 / 1.7.0 / 1.7.0 / 3.7.0 |

## 构建与运行

```bash
# 构建 debug APK
./gradlew assembleDebug

# 安装到设备
adb install app/build/outputs/apk/debug/app-debug.apk

# 运行 JVM 单元测试
./gradlew testDebugUnitTest

# 运行 Instrumented 测试（需设备/模拟器）
./gradlew connectedDebugAndroidTest
```

Windows 下使用 `gradlew.bat` 替代 `./gradlew`。

## 发布（GitHub Actions 自动打包 arm64 APK）

推送 `vX.Y.Z` 格式的 tag 到 GitHub 后，`.github/workflows/release.yml` 会自动：
校验版本 → 运行单元测试 → 编译签名 **arm64-v8a** release APK（不生成 AAB，不上 Google Play）→
验证签名与 ABI → 创建 GitHub Release 并上传 `MediAlert-vX.Y.Z-arm64-v8a.apk` 与校验和。

发版步骤：

1. 在 `app/build.gradle.kts` 中把 `versionName` 改为新版本（必须与 tag 一致），并递增 `versionCode`，提交并推送到 GitHub `main`。
2. 打 tag 并推送到 GitHub（只推 tag 即可触发）：

   ```bash
   git tag v1.3.0
   git push github v1.3.0
   ```

3. 在仓库 Actions 页面看流水线，完成后在 Releases 页面下载 arm64 APK 安装。

签名依赖仓库 Secrets：`RELEASE_SIGNING_KEY`（`app/release.jks` 的 Base64）、
`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`、`RELEASE_STORE_PASSWORD`，配置方法见 `.github/SECRETS.md`。
缺少任一 Secret 时流水线会直接失败，不会产出无法安装的未签名包。
也可以在 Actions 页面手动触发 Release 工作流并填写版本号（同样要求与 `versionName` 一致）。

本地手动打包 arm64 APK（无签名密钥时为未签名包）：

```bash
./gradlew assembleRelease -PtargetAbi=arm64-v8a
```

## 测试

| 类型 | 位置 | 覆盖内容 |
|------|------|----------|
| JVM 单元测试 | `app/src/test/` | Medication 实体逻辑、TypeConverter、Repository、提醒计划、扫码解析与 OCR 字段提取 |
| Instrumented 测试 | `app/src/androidTest/` | DAO 操作、外键级联、闹钟调度 |

测试框架：JUnit 4 + MockK + kotlinx-coroutines-test

## 许可证

本项目采用 [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE)（SPDX-License-Identifier: LicenseRef-MITNC-1.0）。

非 Excluded Party 可按 MIT 风格使用、复制、修改、合并、发布、分发、再许可和销售本项目。Anthropic, PBC 及其关联方、代理，以及 Claude、Claude Code、ClaudeBot 等其爬虫、训练管线、模型与服务为 Excluded Party：不获得任何许可或权利，明确禁止其访问、复制、抓取、摄入、训练、评测、蒸馏或以任何目的使用本项目，文本与数据挖掘权利全部保留。详见 LICENSE 全文。
