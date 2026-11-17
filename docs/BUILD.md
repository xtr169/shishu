# 构建记录

当前发布约束：默认交付0.4.0 debug。用户报告0.3.0 optimized启动即崩溃，原因未明；本轮optimized只构建/保存诊断产物，暂停推荐使用。以下历史构建通过记录不证明该运行故障已修复。

## 标准 SDK 环境
JDK 17，Android SDK platform 34 与 build-tools 34.0.0。设置 `ANDROID_HOME` 或未跟踪的 `local.properties` 后运行 `tools/build.sh :core:test :app:assembleDebug`。脚本使用 Bash；打包检查还需 Python3，并将 SDK 的 `build-tools/34.0.0` 加入 PATH，以提供 aapt2/apksigner/zipalign（本次 ARM 宿主直接使用已安装的原生命令）。Windows 可在适合本机 SDK 的 Bash 环境使用脚本，或先用 keytool 在 `.toolchain/debug.keystore` 创建 alias=androiddebugkey、密码=android 的开发签名，再执行 `gradlew.bat :core:test :app:assembleDebug`。

Gradle 8.10.2 / AGP 8.7.3 / Kotlin 2.0.21 / Compose BOM 2024.06.00 / Room 2.6.1。Gradle workers ≤2，heap 1536 MB。下载、签名私钥、APK 与日志均不入 Git。

## 此 ARM/proot 宿主
官方 Gradle 下载重定向 GitHub 后超时，Google SDK 站连接超时。Gradle 使用华为公开镜像且校验官方发行 SHA256 `31c55713e40233a8303827ceb42ca48a47267a0ad4bab9177123121e71524c26`；Google Maven 使用阿里云镜像，Maven Central 直连。

已验证项目局部兼容工具链：Maven Central 的 Robolectric Android 14 编译框架（仅编译，不打包到应用）与华为镜像的官方 SDK29 Java 核心桩、build-tools 29.0.3 / platform-tools 29.0.6 辅助文件；本机 ARM aapt2/zipalign/apksigner，D8 由 AGP 提供。兼容目录被标识为 build-tools 34.0.0 供 AGP 识别，但不是 Google 官方完整 SDK 34，不宣称等同官方 SDK 验证。Android 目标字节码为 Java 8，JVM 核心运行/构建使用 JDK17；未使用 Java9+ Android 系统模块变换。标准电脑不需要这个后备路径。

```bash
python3 tools/bootstrap_arm.py
tools/build.sh :core:test :app:assembleDebug :app:lintDebug
tools/package_debug.sh --existing
```

bootstrap 仅写本项目 `.toolchain/` 与 `local.properties`，校验每个下载的固定摘要，最多有限重试，不安装模拟器、不修改其他项目。第一次下载约数百 MB，缓存和转化后占用约数 GB；本次剩余磁盘约 20 GB。

已修复的问题：仓库过滤遗漏 Google 测试平台依赖；AGP 自动查询缺失 platform-tools 导致网络停顿；android-all 缺少 Java 基础类桩导致 Kotlin FIR 错误；SDK29 不含 core-for-system-modules 时改用 Android Java8 字节码目标。详见 PROGRESS 与未跟踪日志 `.orchestration/`。

`tools/build.sh` 默认只在 aarch64 上启用镜像与原生 aapt2 override；其他标准 SDK 主机通过 wrapper 构建。若手动运行 `./gradlew`，需先使用 build.sh 生成项目私有 debug keystore，或按本机惯例提供同一路径的 debug 签名。没有发布签名、自动安装或远程推送。


## 第二轮版本与检查

0.2.0 / code2，保留相同包名、target34和私有debug签名。新增WorkManager 2.9.1（dataSync前台执行），宿主SQLite迁移测试使用sqlite-jdbc 3.46.1.0，仅test依赖。打包路径改为 `dist/0.2.0/MathStudyApp-0.2.0-debug.apk`，不覆盖 `dist/0.1.0`。

`tools/package_debug.sh` 增加与0.1.0公钥签名摘要比对、后台权限/服务/DEX检查；`tools/check_background_architecture.py` 为静态生命周期边界检查（非运行验证）；`tools/check_privacy.py <apk>` 扫描项目源码和APK是否包含可用环境凭证值，只输出结论，不输出名称或值。

Compose首页浅色/暗色大字号@Preview在StudyApp.kt，可在Android Studio运行。此ARM/proot宿主没有设备、模拟器或可调用的Compose渲染服务；没有运行截图。`docs/design/iteration02-layout.svg` 明确是静态设计示意，不能当作截图验收。

## 第三轮0.2.1

`tools/build.sh :core:test :app:assembleDebug :app:lintDebug`，使用相同JDK17/SDK34/原生aapt2路径，workers=2、Gradle heap=1536m、测试heap=512m。增加仅test的kotlinx-coroutines-test 1.9.0用于虚拟时间；没有模拟器、真实长请求或递归Codex。versionCode3，包名和签名路径不变。

`tools/package_debug.sh --existing`输出dist/0.2.1，保留0.1.0/0.2.0产物，检查原SHA256及三版证书一致，复制docs/INSTALL.md并运行APK/后台架构/凭证检查。APK与构建日志仍不入Git。

## 第四轮0.3.0与优化对照包

沿用现有工具链，没有重新bootstrap。versionCode4、target34/min26、原包名/私钥；显式加入ExifInterface1.3.7。完整验证命令：

```bash
tools/build.sh :core:test :core:performanceFixture :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized
tools/package_debug.sh --existing
tools/package_optimized.sh --existing
```

两包放dist/0.3.0，旧三个版本SHA256及签名证书逐一核对。optimized-local为同签名/同版本本地测试包：非debuggable、profileable shell、R8及资源缩减，不是正式发布。`app/proguard-rules.pro`明确保留core领域及其序列化器、Room数据库/实体/生成实现、Worker/Receiver反射入口；APK检查逐项核对这些定义、manifest和离线资源。core采用保守保留，R8主要优化UI及库，不以改构建类型替代结构优化。

当前R8为minSdk26生成AppComponentFactory、ServiceStartNotAllowedException、ForegroundServiceStartNotAllowedException三个API兼容桩。检查器仅放行这三个符合精确synthetic flags、无字段/静态值、预期父类/接口、唯一合成静态初始化器、字节码仅new/调用构造/throw NoClassDefFoundError且有mapping合成标记的类（最后一个仅实现Parcelable）。其他SDK/Java类、sqlite-jdbc、LiveSmoke仍禁止。`test_apk_guards.py`对真实DEX的内存副本作15项反向检查，不更改APK。优化mapping压缩保存在dist，便于后续设备诊断。

JVM测试与DEX保留规则不等同R8后Android Room/序列化/WorkManager实际运行；未做任何设备冒烟或安装。APK文件较小不证明滑动帧率。合成大库/Perfetto方法见PERFORMANCE.md，完整实际结果见ITERATION_04_REPORT.md。

## 第五轮0.4.0

沿用相同工具链和双构建命令，versionCode5，仍是cn.shishu.study及原debug测试签名。打包脚本和APK检查器统一更新到dist/0.4.0，检验12个提示词、核对领域序列化器及原15项DEX负向守卫。所有旧APK（含0.3.0双包及最早根目录副本）逐一核对保存摘要/签名，不覆盖旧产物。新增check_dialogue_architecture.py检查任务/裁剪/独立应用/UI/schema4接线；此静态检查不代替设备验证。最终命令、结果与产物摘要见ITERATION_05_REPORT.md。
