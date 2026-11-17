# 构建记录

## 标准 SDK 环境
JDK 17，Android SDK platform 34 与 build-tools 34.0.0。设置 `ANDROID_HOME` 或未跟踪的 `local.properties` 后运行 `tools/build.sh :core:test :app:assembleDebug`。

Gradle 8.10.2 / AGP 8.7.3 / Kotlin 2.0.21 / Compose BOM 2024.06.00 / Room 2.6.1。Gradle workers ≤2，heap 1536 MB。下载、签名私钥、APK 与日志均不入 Git。

## 此 ARM/proot 宿主
官方 Gradle 下载重定向 GitHub 后超时，Google SDK 站连接超时。Gradle 使用华为公开镜像且校验官方发行 SHA256 `31c55713e40233a8303827ceb42ca48a47267a0ad4bab9177123121e71524c26`；Google Maven 使用阿里云镜像，Maven Central 直连。

正在验证项目局部兼容工具链：Maven Central 的 Robolectric Android 14 编译框架（仅编译，不打包到应用）与华为镜像的官方 build-tools 29.0.3 辅助文件；本机 ARM aapt2/zipalign/apksigner，D8 由 AGP 提供。兼容目录被标识为 build-tools 34.0.0 供 AGP 识别，但不是 Google 官方完整 SDK 34，不宣称等同官方 SDK 验证。禁用不适用的 JDK image transform。标准电脑不需要这个后备路径。

具体构建结果、修复与可复现脚本在验证后更新；当前尚未产生交付 APK。
