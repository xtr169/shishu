# 第六轮独立进程一报告：0.4.1 / versionCode 6

日期：2026-11-18。分支`fix/optimized-startup-compat`，原交付817feff、需求e86cf83。最新串行执行授权已覆盖旧子文档的等待状态。本进程仅处理optimized启动诊断、兼容规避与交付；未开发第七轮，没有子代理、递归Codex、远程推送、手机操作、个人数据读取或真实模型调用。

## 结论与交付门槛

**用户报告的0.3.0 optimized点击即崩、debug正常，设备根因仍未确认，尚不能宣称原故障已修复。** 本轮修复了可复现的SDK库模型工程缺陷，补齐了启动回归与产物检查，并提供保守R8候选。普通debug继续作为默认交付；optimized暂停推荐，未经设备复测，不能仅凭版本升级或编译成功要求用户反复试装。

已确认的缺陷是API34框架混用SDK29 Java桩，遗漏`ClassValue.computeValue(Class):Object`的库回调契约。真实R8处理合成程序后会删除覆盖方法，在JVM抛出`AbstractMethodError`，官方SDK34模型能保留覆盖并通过。但此调用路径没有进入旧optimized DEX，故**这不是旧APK启动崩溃的已证实根因**。

0.4.1 optimized保留R8未用代码裁剪和资源缩减，停用代码优化与名称混淆作为保守规避。没有新增keep，没有关闭业务、清库、改签名、品牌分支或吞异常白屏。现有列表虚拟化、主线程外索引等UI结构优化保持；必要DEX转换、脱糖与API outline仍执行。是否消除设备故障，仍缺Android/ART运行证据。

## 故障线索、机制证据与排查结果

| 线索/假设 | 实际证据 | 可下的结论与限制 |
|---|---|---|
| optimized失败、同版debug正常 | 用户明确报告；0.3.0/0.4.0双包与原mapping保留，旧样本摘要固定 | 优先启动路径与构建差异；没有机型/系统版本/logcat，不虚构异常 |
| ViewModel反射构造被删 | 0.3.0/0.4.0 optimized实读DEX，public `(Application)V`存在；Lifecycle consumer rules已有保留 | 未发现该构造被删，不增加重复keep；不等于实例化成功 |
| Provider/Startup/WorkManager/Room入口 | 读取manifest、configuration/consumer rules、mapping/usage/resources和DEX；FileProvider、InitializationProvider、三个Initializer及两套Room_Impl构造保留 | 14个精确签名/方法代码检查通过；Android上下文、数据库打开/迁移和回调执行未验 |
| Application→仓储→Activity→Compose | 检查StudyApplication.onCreate异步初始化、仓储初始化/恢复、MainActivity、ViewModel及首屏调用，保留原错误边界 | 未找到可重复的启动异常；类存在不代表可执行 |
| 混合SDK库模型 | 原android.jar 49,456类，官方公开SDK34 5,720类；旧模型无ClassValue，含运行时隐藏继承。实际R8输入dump中官方模型存在ClassValue | 确定工具链缺陷；bootstrap改为完整官方platform34并增加入口守卫 |
| ClassValue导致旧启动崩溃 | 合成正负对照可复现回调被删/AbstractMethodError；旧optimized的ClassValue缓存、方法引用不在最终DEX，实际核心数据探针在旧模型下也通过 | 不能把这一已复现的工程风险移花接木成用户根因 |
| 仅换SDK是否已经修复启动 | 同0.4.0源码/同R8选项整包对照成功，均4148类；逐类反汇编只有J1/v（StudyRepository导图集合调用）及o0/J（Compose反射辅助布局）变化 | 没有可解释启动修复的字节码变化；不据此宣称修好了 |
| R8 API桩 | 旧检查只覆盖android.app下3个；全DEX实际另有WindowInsetsAnimation.Callback、ViewTranslationCallback、两个返回回调接口，共7个 | 均逐项检查精确synthetic标记/父类/接口/空字段/唯一throwing clinit/mapping；另审查SDK分支，不把桩本身归为故障 |
| 资源/非debuggable/profileable | 主题、入口、provider paths、离线资源仍在；debug与optimized的manifest差异及资源表已保存 | 这些差异尚未在设备上逐项运行隔离；不声称已排除 |

原混合SDK SHA256：`e16377c1927f55d5ce13bc341cd7b909f83313d6f399bbe77a880334824143c9`。旧SDK另存`.toolchain/diagnostics/legacy-android.jar`，不覆写原故障APK。

官方平台为`platform-34-ext7_r03.zip`，63,180,081 bytes；腾讯公开AndroidSDK镜像文件SHA1与仓库metadata的`1f2e9478d6a7601425ceaa553311dc43191f103d`相符，固定SHA256为`16fdb74c55e59ae3ef52def135aec713508467bd56d7dabcd8c9be31fa8b20f3`。实际android.jar SHA256：`6cea1df3efb77103ac3e2beb9bf4718964b0e0869ab16d39d29d5cbae1c147ad`。Google直连/GitHub下载失败没有用于构建。ARM原生工具、JDK17、Gradle8.10.2、AGP8.7.3/R8 8.7.18沿用；build-tools辅助部分仍是29.0.3兼容目录，不能称为完整官方ARM build-tools34。

仅换SDK的诊断对照保存在`.orchestration/i06/sdk34-only.apk`，仍是0.4.0/code5，不进入默认交付目录。SHA256：`4bb2ac8268b334eedda097fceccf383e7f7920f3b83ba193a9f336a50203db58`。`tools/diagnose_apk_pair.py`可重做manifest/resources/逐类DEX对照，依赖固定摘要，报告在`.orchestration/i06/sdk-only-pair/`。R8实际输入、原usage/configuration等也保留在同轮诊断目录。

## 变体隔离与保守规避

| 变体 | 代码裁剪 | R8代码优化 | 名称混淆 | 资源缩减 | debuggable / profileable |
|---|---|---|---|---|---|
| debug | 关 | 关 | 关 | 关 | true / 无shell profileable |
| 原optimized及SDK单变量对照 | 开 | 开 | 开 | 开 | false / shell |
| 0.4.1 optimized兼容候选 | 开 | **关** | **关** | 开 | false / shell |

没有把debug换名。保守候选8574个DEX定义，debug27113个；R8 usage/configuration/mapping和资源缩减报告随版本归档。停用两种变换的因果效果没有设备确认，资源缩减与非debuggable的运行差异也仍是未解问题。未生成无压缩非debuggable交付包。

库模型探针单独隔离了开关：同一程序/同R8，官方模型通过；只删除ClassValue失败；缺ClassValue但只关闭optimization仍失败；缺ClassValue但只关闭obfuscation仍失败；原混合模型失败。失败都是实际覆盖方法缺失后的AbstractMethodError。该探针不涉及manifest、资源或Android debuggable，能证明缺失库契约的机制，不能外推用户手机根因。

## API与启动状态审查

最终DEX中抽取135个相关边界类复核，原始反汇编位于`.orchestration/i06/compat-api-smali/`。这是静态调用/分支审查，不是各API运行通过。

| API范围 | 审查内容 | 设备运行 |
|---|---|---|
| 26–27 | 本地库/仓储、AndroidX Startup；网络回调为API24起；前台服务走双参数startForeground；API28组件工厂manifest属性不由旧框架调用 | 未验 |
| 28–29 | CoreComponentFactory由API28+框架装载，使用系统父类；API29前台服务类型分支；profileable shell仅29+生效 | 未验 |
| 30 | WindowInsetsAnimationCompat.setCallback先比较SDK_INT≥30，再进入Impl30/Callback包装；低版本走Impl21 | 未验 |
| 31–32 | SystemForegroundService$1.run比较0x1f后才进入Api31Impl异常捕获；ServiceStartNotAllowedException仅作其父类；Compose onAttachedToWindow先比较31再创建翻译回调 | 未验 |
| 33 | OnBackPressedDispatcher先比较0x21再注册OnBackInvokedCallback；通知权限仍由原UI按版本请求，不依赖GMS启动本地功能 | 未验 |
| 34及较新版本 | 返回动画再比较0x22后创建Api34Impl回调；SDK模型包含ClassValue回调契约；没有品牌判断 | 未验，不能声称未来系统全兼容 |

旧桩和最终桩的clinit都只是创建/抛出NoClassDefFoundError，不是系统实现；高版本由boot classpath提供实际类，低版本依靠调用保护避免使用。形状验证和分支审查均不证明ART链接/验证在所有ROM上必然成功。

首次空库、已有schema3数据升级到4、运行中/已取消/需手动重试任务恢复已经过真实core逻辑的合成回归与R8后的JVM执行。Android Room/WorkManager自己的数据库迁移、Keystore、冷启动首屏与进程回收仍全部未验。应用schema4、provider ID、KeyVault别名、所有第五轮功能/提示词没有变更；只有设置页版本文字改变。没有破坏性迁移、清数据或签名替换。

## 实际验证与失败记录

- 原189测试保留，新增StartupCompatibilityTest三项。`core:test --rerun`实际 **192 tests / 0 failures / 0 errors / 0 skipped**。
- `test_r8_library_model.py`最终用同一JDK17的javac/java重跑5组实际R8对照，并验证SDK守卫拒绝坏模型；早期探索用过默认JDK21，未把它混称JDK17。
- `test_optimized_core.py`运行真实core.jar与生产依赖：官方完整优化、官方保守、旧模型完整优化，分别模拟ClassValue不可见/可见，共6次执行，每次3个合成场景，全通过。仅模拟Build存在/类可见性；不模拟Android框架、Room、Keystore或ART。CF后端需要的三个invokedynamic bootstrap契约取自主机JDK17，只用于测试，不加入SDK/APK。
- 全部7个桩的35项负向守卫（包含原15项）、启动入口25项负向守卫均通过；最终两包14个实际DEX入口通过。
- 三项原后台/收录/核对架构守卫，源码/最终包隐私扫描，apksigner、zipalign、版本/包名/资源/提示词检查及旧产物保全在最终打包执行；最终结果见下方交付记录。
- `final-build.log`首次最终代码全量成功8m45s；实现提交与重新bootstrap后`release-final.log`再次完整命令成功56s，核心测试真实重跑。debug Lint 0错误/9条GradleDependency提示；optimized 0错误/1条UnusedAttribute（profileable仅API29+），未隐藏提示。

完整命令：

```bash
tools/build.sh :core:test --rerun :core:startupProbeJar \
  :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized
python3 tools/test_r8_library_model.py --legacy-jar .toolchain/diagnostics/legacy-android.jar
python3 tools/test_optimized_core.py --legacy-jar .toolchain/diagnostics/legacy-android.jar
```

| 保留日志（.orchestration/i06/） | 失败→修正/结果 |
|---|---|
| sdk34-only-build.log | R8 dumpinputtofile按设计导出后使任务失败；随后sdk34-only-build-final.log正常构建成功3m44s |
| sdk34-only-build-rerun.log | 过早启动的重跑在配置阶段终止；等前进程退出后才正式重跑，无重复写入继续 |
| startup-core-tests.log / startup-core-tests-rerun.log | Gradle名称遮蔽/测试调用名错误，分别显式导入ZipFile及改用真实update函数 |
| startup-core-tests-final.log | 合成provider非法ID被既有验证拒绝；改为合法合成UUID，没放宽验证 |
| optimized-core-probe.log | CF测试缺JVM bootstrap契约；以仅测试的实际JDK17库补足，未加App桩或dontwarn |
| library-probe-jdk17.log / optimized-core-probe-rerun.log | 5个机制对照、6次R8后领域探针按预期通过 |
| package-debug.log | 新检查器误要求Activity.onCreate必须public；允许Android合法protected/public后，新增5个回调负向用例，25项在两种变体均通过 |
| bootstrap-official.log | 新bootstrap实际运行，四个下载摘要核验并安装官方platform34成功 |

## 最终产物与独立交付

两包均为`cn.shishu.study / 0.4.1 / code6 / min26 / target34`，保留原本地测试签名，位于`dist/0.4.1/`。

| APK | 字节数 | 用途 |
|---|---:|---|
| `MathStudyApp-0.4.1-debug.apk` | 18,489,426 | 默认交付 |
| `MathStudyApp-0.4.1-optimized-local.apk` | 3,428,044 | 保守候选，暂停推荐 |

SHA256：

```text
d31b1bb3087f3eb3d56fdfe818e1cf7e6286b664c32dfc353f3576740489f293  MathStudyApp-0.4.1-debug.apk
0a4511cd977b084c4f6561af47491d888e005a3fe27a3b00c561b13391575bb5  MathStudyApp-0.4.1-optimized-local.apk
```

两包及全部旧APK的证书SHA256一致：`d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae`。不是正式发行签名。

`release-provenance.log`在守卫修正提交后只重建提交来源元数据（34s成功），没有修改核心代码；`package-debug-final.log`和`package-optimized-final.log`完成最终打包，14入口、签名/zipalign/包内容、三项架构、源码/两APK隐私与历史证书检查均通过。完整192测试/双Lint结果来自同一最终业务源码的release-final.log。原dist的**38个文件**全部逐一核对原摘要未变，固定清单的8份APK与2份mapping也通过。

构建源码提交`272196f7a6fb5c07a9ce0857c0c386d064ab335a`，构建源码摘要`a5244aa3cedb0050957f46b5be1f495eab3b72bde23e40dfdb0b92b01121eaaf`，与SDK、变体开关一并记录在build-info.json。目录另含每包.sha256、两份signature、upgrade-signature、两个精确入口报告、optimized的mapping/configuration/usage/seeds/resources压缩文件、安装/本报告和暂停推荐标记；APK、日志、mapping、SDK与私钥均未入Git。

由用户自行备份后以系统安装器覆盖默认debug，或自行执行`adb install -r MathStudyApp-0.4.1-debug.apk`。同签名覆盖保留现有资料/密钥，不卸载、不清数据、不强行降级。本进程未安装、发布或push。完整步骤见[INSTALL.md](INSTALL.md)。

## Git阶段与接续

- `7106668`：固定历史样本摘要，复现并测试错误库模型删除回调。
- `f36aa6a`：官方SDK、构建守卫、0.4.1保守R8、三种启动数据回归、打包/对照工具。
- `272196f`：修正debug protected生命周期回调的守卫误报，增加反向用例。
- 最终文档/验收提交为本报告所在的`build: deliver 0.4.1 compatibility candidates with explicit runtime limits`提交；只更改交付文档，作为宿主核验后的接续基线。完整提交号可由`git rev-parse HEAD`取得，dist另存delivery-commit.txt，避免把报告内自引用哈希误写成构建源码提交。

本进程到最终提交后停止，不实现或启动docs/ITERATION_07.md。宿主是否继续第二进程须依据本报告核验；不能将“有0.4.1产物”解释为optimized故障已闭环。

## 剩余真实阻塞

本环境没有可用Android设备/模拟器/ART运行环境，也没有原崩溃堆栈。现有静态和受控JVM证据无法区分未确认的R8变换、资源缩减、非debuggable、系统链接/初始化行为。**原故障的设备根因与保守候选实际冷启动结果仍是阻塞项**；不宣称全Android适配、真机已修、稳定帧率或真实模型数学质量。

已交付默认debug及有依据且明确限界的候选，不要求用户反复试旧故障包。后续若具备测试环境，可一次性核对同签名覆盖、冷启动、首屏、本地保存重开、已有任务恢复；若失败，所需最小证据是此App首个异常及对应版本/API，配套mapping已保留。没有新增自动日志采集、读取全局系统日志或上传诊断能力。
