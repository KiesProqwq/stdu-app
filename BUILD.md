# 构建指南

铁大通采用纯 Kotlin + Gradle 构建，无 Python / Chaquopy 等原生交叉编译依赖。

## 环境要求

- **JDK**：17 及以上
- **Android SDK**：
  - `compileSdk = 36`
  - `buildToolsVersion = "36.0.0"`
  - `minSdk = 26`
  - `targetSdk = 36`

## 常用构建与测试命令

```powershell
# 运行全部单元测试
.\gradlew.bat :app:testDebugUnitTest

# 构建调试包（包名 top.kiespro.stdu，当前版本 1.0.0 / versionCode 1）
.\gradlew.bat :app:assembleDebug

# 构建离线演示包（包名 top.kiespro.stdu.demo，使用虚构演示数据）
.\gradlew.bat :app:assembleDemo

# 构建发布包（若无本地 keystore.properties 则生成未签名包）
.\gradlew.bat :app:assembleRelease
```

输出 APK 位于 `app/build/outputs/apk/` 对应变体目录下。

## 本地可选配置

- `keystore.properties`：参考 `keystore.properties.example` 配置正式发布签名信息（已忽略于 Git）。
- `water.properties`：参考 `water.properties.example` 配置慧生活798 服务网关与 CID（未配置时默认空值，已忽略于 Git）。
