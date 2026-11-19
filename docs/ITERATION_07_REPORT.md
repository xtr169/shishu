# 第七轮独立进程二报告：0.5.0 / versionCode 7

开发及交付日期2026-11-18至19；基线c3a93c7、接续1d98725，开发分支feat/method-mastery-curves。只实施第二阶段；没有子代理、递归Codex、第三轮功能、push、手机操作、个人题库读取或真实模型调用。MockWebServer请求仅使用本机合成数据。

## 关机后的原会话恢复

据宿主核对，原执行因关机等中断后exit143；用户明确要求“恢复”，本次沿用原会话/第七轮第二进程及fbca7c6，保留六份未提交文档和交付草稿，没有重建工程或另开功能轮。原记录不覆盖，续跑命令日志使用`.orchestration/i07/resume1-*`，诊断输出单独放在resume1-core-probe。

恢复后实读确认：无残留Gradle/Java/Kotlin进程，业务/测试/脚本均与fbca7c6一致；optimized包内VCS也是fbca7c6；225项测试XML、双Lint和final-build.log成功标志完整。只有gradlew.bat按`.gitattributes`规定使用CRLF，Git对象为LF；首次逐字节比较因这一已声明差异停止，随后只接受该换行规范重验通过，未改文件/忽略其他差异。工作区实际字节摘要仍用于构建来源记录。

因此本次复用已完成且源码一致的225项与双构建/Lint结果，不重复全量构建；本轮尚缺的optimized-core回归在恢复后实际执行，未拿第六轮结果代替。日志的1h43m28s及宿主生命周期总时长都不能解释成持续编码/持续CPU计算；不推断关机或网络重连各占多少时间。

## 交付边界

普通debug为默认。第六轮确定的SDK库模型缺陷与原设备optimized崩溃不是同一个已证实结论；**原设备崩溃根因和保守候选的ART冷启动仍未确认**。本轮功能完成不解除暂停推荐门槛。官方SDK34、原签名、代码/资源裁剪及-dontoptimize/-dontobfuscate保持，不在本轮继续追查或宣称解决原故障。

## 实际功能

| 范围 | 行为 | 证据与限制 |
|---|---|---|
| 分层体系 | DOMAIN/TOPIC/CONCEPT/METHOD/CANDIDATE；11个目录、20个策略；新增/编辑/移动/精确别名、交叉入口 | 循环/孤儿/类型/别名校验；跨入口共享UUID |
| 内容与迁移 | 保留旧正文/ID/题目/事件/用户编辑；旧methods精确匹配或候选；端点效应/极值点偏移/齐次化有适用条件与误用说明 | 不把粗知识失败平摊到方法；内容待结合教材核验 |
| 实际归因 | 可用关系与实际尝试分离；每个方法记录结果、提示、引用、来源可靠度和确认 | A成功不让B/C涨分；计算失误不无依据扣方法理解；笔记/OCR/重分析不强化 |
| 动态估计 | 事件回放产生0–100整数/空值、锚点和H，按时间衰减；间隔换题独立成功增加H | 未校准工程估计，不是正确率；参数版本v1，有边界、权重与先验说明 |
| 纠正与撤销 | 原尝试ID/时间保留；before历史、排除/删除墓碑、版本/epoch/revision失效 | 纠正/移除后数值和H同时回放；旧补丁不能复活 |
| AI核对 | METHODS关联候选、METHOD_ATTEMPT纠正已有表现；解锁、前值、逐项决定、显式应用沿用 | AI不能新增次数、改时间/来源权限或写score/H；双协议Mock验证 |
| 原生界面 | Lazy目录/详情/关联题/记录；Canvas动态曲线，实线历史推算、虚线未来预测、点标实际尝试时刻 | 点的纵坐标仍是模型值；没有全页WebView/网络图表，真机未验 |
| 拆并与导航 | 合并同次去重，冲突拒绝；拆分保留原证据，新方法不复制样本；题/笔记双向导航 | 拆分后的具体证据需逐条核对归属，不自动分摊 |
| 复习/性能 | 参考具体方法当前估计、H、不确定性和时间预算；后台线程投影、前台分钟刷新 | 不建逾期清单，不常驻写库；消息delta不重建方法索引 |
| 存储 | Room5无删表迁移，schema1..4逻辑升级；备份含目录/交叉引用/尝试修订/算法版本 | 宿主SQLite真实重开与Android Room instrumentation严格区分，后者未验 |

## 模型与使用示例

知识→函数与导数→导数→含参函数→端点效应：先读条件，方法是有条件的策略而非定理。题目页关联可用方法，再记录**实际用过**的方法及表现。首条有效卡点仍可查，尚无数值；至少2次有效机会且权重达到1.2才显示数值。间隔后换题、无提示、有原作答依据的成功更能增长H；同题24小时内重复只取首个有效机会，需改结论时修订原条。刚看答案重做、自述看懂和OCR确认不算独立强化。

曲线采用M0·2^(-Δ天/H)，H在0.5–180天；平滑先验、提示/自述/重复限权、卡点保守更新与95分锚点上限均在[METHOD_MASTERY.md](METHOD_MASTERY.md)解释。这些参数由开发提出，不假称用户指定或经个体数据拟合。错题库有选择偏差，不采用错题数/总收录数。时间降低只是预测，不证明已经不会。

误把一次尝试归为端点效应，可在记录中手动纠正，或“和AI核对已有方法归属/证据”提出局部更改，解锁、逐项认可并确认应用。ID/时间不变，原方法及新方法都重算；不能把修订当新学习。记忆关闭不构建个人数值，概念与题库仍可浏览。

## Git阶段与实际验证

- c5881eb：领域/存储/受限核对/原生UI与28项新测试；phase1-final.log的220项全通过，Android Kotlin编译通过。
- 1f06abd：0.5.0/code7版本、打包路径、序列化器/架构守卫、追加第六轮历史摘要；保守R8文件未改。
- fbca7c6：规范ID/别名/重命名/合并身份贯通检索和复习，改归属补齐来源导航，缓存交叉目录校验，新增5项回归。navigation-ready.log的225项与Android Kotlin编译通过；最终包按此源码构建。

中间失败保留：domain-test-1.log的204项中9项因schema预期/新增目录定位失败，逐项更新断言版本与原ID定位；domain-ui-2.log核心204项通过，Compose上下文/跨模块空值两处编译错误已修正；domain-ui-3.log为213项与Android编译成功。没有删除旧192项测试或放宽安全断言。原收录静态守卫从直接调用检查改为追踪完整资料→方法词表包装→Worker的调用链，原完整图片/草稿门控断言保持。

release-build.log为中间完整构建（8m24s）：220项、性能夹具、启动探针、双assemble/双Lint通过；debug 0错误/9条GradleDependency提示，optimized 0错误/1条profileable API属性提示。随后名称/合并补充验证：navigation-fix.log为223项成功；navigation-identity-final.log为224项/1失败（拆分夹具继承了合并别名），按真实UI清空子别名并补足合并后编辑/稠密目录用例，navigation-ready.log为225项全通过（2m50s）。

通过源码/执行名称比对，第六轮c3a93c7的192项全部仍执行，缺失0；清单在.orchestration/i07/original-test-preservation.json。旧断言仅调整schema5、未来拒绝版本6和新增目录下按原ID定位，原行为断言保留。新增33项分布：MethodMasteryTest12、MethodStorageDialogueTest8、MethodBoundaryTest7、MethodNavigationTest5、MethodPerformanceTest1。

最终统一命令在 `.orchestration/i07/final-build.log` **BUILD SUCCESSFUL**，日志耗时 **1h43m28s**（不推断期间的宿主调度情况）：

```bash
tools/build.sh :core:test --rerun :core:performanceFixture :core:startupProbeJar \
  :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized
```

**225 tests / 0 failures / 0 errors / 0 skipped**；两包编译成功。debug Lint 0错误/9条GradleDependency提示；optimized 0错误/1条UnusedAttribute（profileable shell仅API29+），未屏蔽警告。Kotlin、DEX/R8与Lint任务在最终源码上运行，报告结果不变的部分Gradle标记UP-TO-DATE，不伪称重新生成不同结果。

最终合成性能：5000题/500方法/10000尝试，索引构建+回放94ms、100次消息delta共2ms/0重建、时间投影34ms；原5000题/5000媒体/5000事件/60知识索引构建654ms，100次消息变化0重建。`performanceFixture`生成并校验合成备份，未导入手机。这些是宿主JVM耗时，不是手机fps/内存或模型校准成绩。

官方SDK、四项后台/收录/核对/方法架构守卫、源码隐私扫描通过，恢复后再次实跑通过，见architecture-and-privacy.log与resume1-architecture-and-privacy.log。

`library-probe.log`为中断前本轮已完成的5组真实R8/JVM对照：官方模型通过，缺ClassValue、分别停用优化/混淆的缺失模型与原混合模型按预期抛出AbstractMethodError，SDK守卫拒绝坏模型。这是已知库契约机制回归，不是用户原APK的设备故障复现。

恢复后运行：

```bash
python3 tools/test_optimized_core.py \
  --legacy-jar .toolchain/diagnostics/legacy-android.jar \
  --output .orchestration/i07/resume1-core-probe
```

resume1-optimized-core.log和子目录results.json记录：本轮真实core/依赖经R8 classfile处理，官方完整优化/官方保守/旧模型完整优化，各两种ClassValue可见性，**6次执行×3个合成启动数据场景全部通过**。场景覆盖空库、旧schema/provider保留、未完成/手动重试/取消任务恢复；模拟Build与类可见性，不模拟ART、Room或Keystore。

恢复后的 `tools/package_debug.sh --existing` 与 `tools/package_optimized.sh --existing` 均成功，日志为resume1-package-debug.log、resume1-package-optimized.log。签名、zipalign、版本/minSdk/targetSdk、12个提示词/离线数学资源、方法序列化器、四项架构、源码/两APK隐私扫描均通过。两包各14个精确启动入口通过；optimized的7个精确API桩/35项负向守卫通过；25项启动负向守卫在两包分别通过（debug另见resume1-debug-startup-negative.log）。没有改动或执行APK来做负向检查。

最终debug含27360个DEX定义、optimized8828个。13份固定历史APK/mapping摘要及全部APK证书通过；本轮开始时58个旧dist文件再逐一实读核对未变。恢复后无业务/测试/构建脚本修改，现有测试和构建结果与交付包来源一致；两包字节和12个提示词再次与成功构建输出/当前源码比对一致，记录在resume1-final-artifact-audit.json。

## 最终产物与交付

两包均为`cn.shishu.study / 0.5.0 / code7 / min26 / target34`，原本地debug测试签名。新目录`dist/0.5.0/`，全部旧版本保留。

| APK | 字节数 | 用途 |
|---|---:|---|
| `MathStudyApp-0.5.0-debug.apk` | 19,260,088 | 默认交付 |
| `MathStudyApp-0.5.0-optimized-local.apk` | 3,514,860 | 仅诊断保留，暂停推荐 |

SHA256：

```text
087ef0d8c0d0fe8a7af728a8161b1c7bf48547bd10efa5e3bc393f64d4bac007  MathStudyApp-0.5.0-debug.apk
cafea4fee21f72db510dcff8b39ea815f114199df12644c4e37122d31aac2372  MathStudyApp-0.5.0-optimized-local.apk
```

两包及全部旧APK证书SHA256：`d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae`。这仍是本地测试签名，不是正式发行签名。

构建源码提交：`fbca7c6bea6120cc90b45572cd29f038d2c34407`；实际工作区构建源码摘要：`a89eeeeb94fdc0f3d95b768c321d6caf398ae3793657e570b1daa2e2e532a42b`。APK内optimized VCS来源与此一致。官方SDK34 android.jar SHA256：`6cea1df3efb77103ac3e2beb9bf4718964b0e0869ab16d39d29d5cbae1c147ad`。工具链沿用JDK17、Gradle8.10.2、AGP8.7.3/R8 8.7.18与现有ARM原生工具，没有换SDK/签名/KeyVault/provider配置。

目录附每包.sha256、signature、upgrade-signature、两份入口审计、完整R8 mapping/configuration/usage/seeds/resources压缩文件、build-info.json、安装说明/算法说明/本报告和`OPTIMIZED-DO-NOT-RECOMMEND.txt`。最终文档提交是本报告所在的`build: finalize verified 0.5.0 mastery delivery after session recovery`，准确提交号另写delivery-commit.txt；它只补交付文档，不冒充APK构建源码提交。

由用户自行备份后覆盖安装默认debug，或自行执行`adb install -r MathStudyApp-0.5.0-debug.apk`。不卸载、不清数据、不强行降级；详细步骤见[INSTALL.md](INSTALL.md)。开发期间未安装、发布或push，APK/日志/SDK/缓存/签名私钥不入Git。恢复后的验证与交付完成后结束本轮，由宿主独立核验，不启动第三阶段。

## 未验事项

没有设备、模拟器或ART；真实冷启动、Room迁移/KeyVault覆盖升级、Compose触控/大字暗色/键盘、前后台恢复、手机内存/fps未验。宿主SQLite、编译、JVM探针和DEX守卫不能替代Android运行验收。没有真实学习校准、识图或高成本模型请求，HTTP合成测试只验证协议与权限，不证明数学/识别质量或模型有效性。原optimized故障仍未闭环、暂停推荐。本轮完成后退出，由宿主独立核验，不开始第三阶段。
