# 构建记录

当前目标 0.8.1/code12：同一干净提交、原项目本地签名、两个真实 AGP 变体。Release 不可调试，关闭 R8 代码裁剪/混淆和资源裁剪；正常 APK 的 ZIP 压缩和编译资源命名仍由 AGP 处理。它不是历史 optimized。本机不应因缺少签名而生成替代身份。旧 optimized 设备闪退根因仍未证实。

## 第十三轮 · 双变体本地归档，公开单包

JDK17、Gradle 8.10.2、AGP 8.7.3、Python 3.11+；此宿主的依赖已缓存。JVM 字形测试还需要系统 Noto Sans CJK SC 和 Java 桌面字体，不下载字体，不向应用引入 AWT。Compose 真机与离屏验证的边界见[本轮阅读说明](iteration13/inline-reader.md)。从干净提交执行：

```sh
tools/build.sh --offline --no-build-cache --rerun-tasks :core:test :app:testDebugUnitTest :app:testReleaseUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug :app:lintRelease
tools/build.sh --offline -I docs/verification/intake.init.gradle :core:intakeVerification --rerun
for domain in background capture dialogue knowledge mastery; do python3 "tools/check_${domain}_architecture.py" || exit 1; done
python3 tools/check_privacy.py
python3 tools/verify_inline_reader.py
python3 tools/test_dual_release.py
tools/package_debug.sh --existing --rehearsal i13local
tools/package_release.sh --existing --rehearsal i13local
```

按顺序等待每个命令正常结束。资源紧张时 Gradle 可加 `--max-workers=1`，并把双 Lint 与测试、assemble 分次执行。不要在构建、Lint 或视觉探针仍在运行时启动打包负例。仅有 XML 或 APK 而无整条命令成功结果，不能视为全部通过。

`--existing` 不构建、不重新签名、不刷新过期标签。换了提交就重新 assemble 两个变体，不能只重写 build-info。原 197 件加上 0.8.0 七件共 204 件固定只读比对；Linux 需要 `renameat2(RENAME_NOREPLACE)`，`build/` 和归档须在同一文件系统。冲突应保留现场。

只有宿主独立验收后才省略两条归档命令中的 `--rehearsal i13local`，在 `dist/0.8.1/` 补入已验证的本地七件：两个 APK、各自 SHA-256 旁件和构建信息、共用安装说明。`v0.8.1` 的标题为「拾数 0.8.1」，**仅公开 `MathStudyApp-0.8.1-release.apk`**，SHA-256 和 versionCode 12 写正文。0.8.0 也仅有 Release APK 公开。历史文档不作为本版发布操作指令。

## 历史：第十一轮构建（仅对应当时提交）

从干净的已提交业务/构建源码、使用项目原签名和 JDK17 执行以下命令。此宿主依赖已缓存，可给 `tools/build.sh` 加 `--offline`；脚本先检查 SDK34 的公开 Java/Android 库模型。

```bash
tools/build.sh :core:test --rerun :app:assembleDebug :app:lintDebug
tools/package_debug.sh --existing
# 可选，同一源码；普通包先独立验收
tools/build.sh :app:assembleOptimized :app:lintOptimized
tools/package_optimized.sh --existing
```

本轮版本化输出只在 `dist/0.7.0/`。普通包来源在 `build-info.json`；小包另存 `build-info-optimized.json`，检查 DEX 内的 mapping ID 后归档匹配的 mapping/configuration/usage/seeds/resources。打包器拒绝用不同字节覆盖已有同版 APK。历史章节中的命令是相应 Git 版本的记录，不是重打旧产物的指令。

## 标准 SDK 环境
JDK 17、Android SDK platform 34 与 build-tools 34.0.0。配置未跟踪的 `local.properties` 或 `ANDROID_HOME`；Bash、Python 3.11+ 和 PATH 中的 aapt2/apksigner/zipalign 用于验收。ARM 宿主直接使用原生命令。脚本和直调 Gradle 都只认本项目预设身份，CI 或新机器没有它时应明确阻断正式发包，不造钥、不寻找或索取替代签名。

Gradle 8.10.2 / AGP 8.7.3 / Kotlin 2.0.21 / Compose BOM 2024.06.00 / Room 2.6.1。Gradle workers ≤2，heap 1536 MB。下载、签名私钥、APK 与日志均不入 Git。

## 此 ARM/proot 宿主
官方 Gradle 下载重定向 GitHub 后超时，Google SDK 站连接超时。Gradle 使用华为公开镜像且校验官方发行 SHA256 `31c55713e40233a8303827ceb42ca48a47267a0ad4bab9177123121e71524c26`；Google Maven 使用阿里云镜像，Maven Central 直连。

第六轮开始使用**完整官方SDK Platform34 revision3**（platform-34-ext7_r03.zip），框架与Java库模型来自同一发行包，含core-for-system-modules.jar。下载主地址为Google，失效时使用腾讯公开AndroidSDK镜像，固定SHA256 `16fdb74c55e59ae3ef52def135aec713508467bd56d7dabcd8c9be31fa8b20f3`；本次镜像文件的SHA1也与repository2-1.xml的 `1f2e9478d6a7601425ceaa553311dc43191f103d` 一致。

保留原ARM原生aapt2/zipalign/apksigner及项目私有Gradle8.10.2/AGP8.7.3/R8 8.7.18/JDK17。build-tools辅助文件仍来自官方29.0.3包、平台工具29.0.6，局部目录标识为34.0.0，故**不是完整官方ARM build-tools34**；D8/R8由AGP提供。应用Java8目标及原生aapt2 override保持，核心模块JVM目标17由DEX后端脱糖。未安装模拟器。

原先android-all14 + SDK29 Java桩拼装路径已移除，不能继续bootstrap生成这种混合模型。它缺少ClassValue回调契约；新增守卫既检查类，也检查protected abstract computeValue(Class):Object、公开框架继承与动态SDK_INT。Gradle preBuild另有不依赖Python的旧模型拒绝检查。标准SDK主机继续使用官方platform34。

历史第一次构建曾使用Robolectric框架补齐缺失桩，这是旧方案记录，不再是可复现路径。诊断用旧模型和下载缓存保留在本项目工具目录，没有改写旧APK/mapping。

```bash
python3 tools/bootstrap_arm.py
tools/build.sh --offline :core:test :app:assembleDebug :app:assembleRelease :app:lintDebug :app:lintRelease
```

bootstrap 仅写本项目 `.toolchain/` 与 `local.properties`，校验每个下载的固定摘要，最多有限重试，不安装模拟器、不修改其他项目。首次下载约数百MB，缓存/转换约数GB；不下载大型模拟器。网络失败必须明确报错，不用旧Java桩掩盖缺失API。

已修复的问题：仓库过滤遗漏 Google 测试平台依赖；AGP 自动查询缺失 platform-tools 导致网络停顿；android-all 缺少 Java 基础类桩导致 Kotlin FIR 错误；SDK29 不含 core-for-system-modules 时改用 Android Java8 字节码目标。详见 PROGRESS 与未跟踪日志 `.orchestration/`。

`tools/build.sh` 只在 aarch64 上启用镜像与原生 aapt2 override；其他标准 SDK 主机通过 wrapper 构建。直调 Gradle 打包同样先检查预设身份；缺失或公钥证书指纹不符即失败。脚本不安装应用，不推送。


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


## 第六轮0.4.1与回归命令

```bash
python3 tools/bootstrap_arm.py
python3 tools/test_r8_library_model.py
# 当前诊断主机可加 --legacy-jar .toolchain/diagnostics/legacy-android.jar 对照原模型
tools/build.sh :core:test --rerun :core:startupProbeJar \
  :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized
python3 tools/test_optimized_core.py
tools/package_debug.sh --existing
tools/package_optimized.sh --existing
```

`test_r8_library_model.py`在JDK17运行真实R8 classfile输出；缺ClassValue库模型须复现AbstractMethodError，完整模型须保留实际覆盖方法并成功。关闭优化或混淆均不能替代正确库模型。`test_optimized_core.py`对真正core.jar及生产依赖执行R8，重跑空库/旧schema/provider/任务恢复；两种ClassValue可见性和Android检测只由独立ClassLoader/极小Build标记模拟。其CF后端所需的LambdaMetafactory/StringConcatFactory契约来自主机JDK17，**只用于JVM测试，不添加到Android SDK或APK**。这不是ART、AndroidX启动、Room或Keystore设备验收。

`inspect_apk.py`扩大检查到全部android命名空间（精确列举合法support兼容类），严格验证7个R8桩，35项原形状负向用例保留原15项。`check_startup_apk.py`检查14个真实DEX入口的类/参数/返回值/构造公开及回调合法可见性/非abstract/有效code，另有25项反向守卫。最终保守R8配置仍有树裁剪及资源缩减；未将无压缩debug改名。

打包默认要求本交付主机保留的8份旧APK、2份mapping都存在且符合版本化摘要清单`tools/compat/preserved-artifacts.json`；全新检出没有历史产物时仍可assemble，但不能声称已验证历史产物保全。不得为绕过守卫修改清单或删除旧样本。产物只写dist/0.4.1，保存两个APK、摘要/签名、精确入口报告、完整R8 mapping/configuration/usage/seeds/resources压缩文件和build-info.json（源码提交/摘要及工具链版本，不记录环境或凭证）。

`.orchestration/i06/`保存本轮失败与重跑日志。R8的dumpinputtofile开关会在导出实际编译输入后主动让构建失败，仅用于诊断，不是交付命令。真实运行结果、未验API矩阵及停止边界见第六轮报告。


## 第七轮0.5.0

继续使用第六轮官方SDK34和原ARM工具链，不改R8保守配置。新增schema5、方法回放与Compose界面；打包器仅写dist/0.5.0，检查方法序列化器与check_mastery_architecture.py。固定历史清单只追加0.4.1两包/mapping，保留原条目；另按启动时58个旧dist文件逐个核对摘要。

```bash
tools/build.sh :core:test --rerun :core:performanceFixture :core:startupProbeJar \
  :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized
python3 tools/test_r8_library_model.py --legacy-jar .toolchain/diagnostics/legacy-android.jar --output .orchestration/i07/library-probe
python3 tools/test_optimized_core.py --legacy-jar .toolchain/diagnostics/legacy-android.jar --output .orchestration/i07/resume1-core-probe
tools/package_debug.sh --existing
tools/package_optimized.sh --existing
```

真实运行结果与SHA256见ITERATION_07_REPORT.md。不安装设备、不实际模型调用；optimized仍只作诊断，原设备崩溃未确认解决。


第七轮关机后按用户指令恢复原会话，仅补验证/归档。225项/双assemble/双Lint的final-build.log与fbca7c6来源一致，未改源码因此未重复构建；本轮optimized-core在resume1-optimized-core.log实际执行6×3场景通过。最终打包日志resume1-package-debug.log、resume1-package-optimized.log及独立debug负向入口日志全部通过。完整结果、源码摘要、两包SHA256见ITERATION_07_REPORT.md；没有把旧第六轮探针结果当作本轮运行。


## 第八轮0.6.0（仅debug交付）

沿用工具链、原包名/签名与保守R8 flags；本轮不构建新optimized、不追查原设备崩溃。Room/schema6、空库与结构协议序列化器由APK检查器验证。命令：

```bash
tools/build.sh :core:test --rerun :core:performanceFixture :core:startupProbeJar :app:assembleDebug :app:lintDebug
tools/package_debug.sh --existing
python3 tools/test_startup_guards.py dist/0.6.0/MathStudyApp-0.6.0-debug.apk
python3 tools/test_knowledge_apk_guards.py dist/0.6.0/MathStudyApp-0.6.0-debug.apk
python3 tools/record_build_info.py --variant debug
sha256sum -c .orchestration/i08/preserved-artifacts.sha256
```

打包脚本拒绝覆盖不同字节的已有同版本APK。dist/0.6.0记录sourceCommit、实际工作区源码SHA256、SDK摘要、签名、DEX入口报告与最终文档提交，历史81份产物原字节保留。日志在.orchestration/i08，恢复后新增resume1-*，未覆盖失败或中断日志。实际执行/结果见ITERATION_08_REPORT。

第八轮最终源码b7a11f7：resume1-final-build-5.log全命令成功（5m2s），275项/0失败/0错误/0跳过，debug/Lint通过（0/9）。resume1-package-debug.log与启动25项/知识9项负向、81旧文件检查均通过。精确sourceCommit/源码摘要在dist/0.6.0/build-info.json，最终文档commit另记delivery-commit.txt。没有生成本轮optimized，不运行手机或真实模型。
