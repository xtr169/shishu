# 开发进度

## 第十三轮 · 0.8.1 原位连续阅读

**交付口径：** 七件仅供本地归档。第十二轮记录中的七附件是当时计划，不是现行下载说明；0.8.0 线上也仅公开 Release APK。0.8.1 尚待宿主独立验收，届时只公开 `MathStudyApp-0.8.1-release.apk`，最终 SHA-256 与 versionCode 12 写入发布正文。

- 从 `a0489cd` 的干净 main 开始。改版前只读调用 `verify_delivery_history()` 通过 197 件旧摘要、样本和签名；用 `source_identity`、两包内标记、`build-info`、旁件与 `apksigner` 逐一核实 0.8.0 七件，再按相对路径排序独立计算并固定 204 件集合。版本改为 0.8.1/code12；未写正式归档、未发布。下一步替换网页阅读及相关测试，尚无新版构建或机测结论。
- 去掉网页双模式，改为原生正文、逐式离线矢量排盒和透明 Canvas 分块验墨。题目、回复、分析、回执、核对、修订、复习与知识等以共享区间进入外层列表。离线 `:core:compileKotlin`、`:app:compileDebugKotlin` 成功；`:core:test` 定向运行 `I12LongReaderTest`、`I12RenderStabilityTest`、`I13InlineReaderTest` 通过 11＋10＋8。`tools/check_{background,capture,dialogue,knowledge,mastery}_architecture.py` 五项通过。`:core:verifyInlineReader` 首轮两视口有中文和真实公式墨迹，宽式 2900/4349 像素、末行和下一条可达，高式 1715 像素，四种负控均拒绝；不等于 Android 实测。
- Debug 卡片首轮 6 项中 2 项失败（换缓存后等待超时、字号变化仍读到旧环境）；重复验证及增加读层断言定位到外侧值已变但组合内仍读旧值，单加重组键未解决。改成由页面统一取当前环境并显式传递给生产区间。旧 06/08 探针转到新入口，替代断言与待授权机测见 [本轮记录](iteration13/inline-reader.md)。
- `tools/build.sh --offline :app:testDebugUnitTest --tests '*CardTest'` 重跑 6/6 通过，包含三问、空图/异常、首呈、字号、宽式横读、末行、下一条与显式重发正控。下一步补充边界回归并在干净提交运行双变体、Lint、intake 和打包验收。未连接设备，未向远端或正式归档写入。
- 补齐错因作答引文与记忆候选，恢复无来源标注；冷返前同步绑定行租约，宽式只提交相交字形，异常密集换行按原串分段。新增无回调超时、答案门槛、主动行内占位和硬换行预算断言。与基线按文件核对 373 个无关 `@Test` 未改、原四类 25 个阅读用例等数替换。新版 `verify_delivery_history()` 204 件、固定样本及签名通过。`tools/build.sh --offline :core:test`（三组定向）及 `:app:testDebugUnitTest :app:lintDebug` 成功，30＋17，零失败、错误、跳过。Lint 发现原回执可变集合和新增 Modifier 默认值两条警告，已按提示改后者；待干净提交全量复跑。未正式归档或机测。

- `5e9dc36` 首次全量命令在 Lint 阶段中断，原 `build/i13-full.log` 无成功结尾，`build/i13-dual.log` 不完整；不把旧 XML（393＋17＋17）当整轮成功，也未确认中断原因。恢复后无在跑的构建，先核实原两包及来源回执，再独立运行 `python3 tools/test_dual_release.py`，11/11 通过（`build/i13-resume-dual1.log`）。后续重任务串行，原日志保留。
- 新增合成三问组合回归，首次只出现两个有效公式占位：三角式、带希腊字母与分式的伸缩区间正常，带 `\Bigl` 的下标区间仍为原串。补齐定尺寸括号与命名定界符。Compose 核对实际占位矩形，缺失、过小或 Canvas 抛错时仅撤回该式的墨迹，缓存同步失效。`tools/build.sh --offline --max-workers=1` 定向跑三个核心阅读套件及 Debug `*CardTest`，31＋9 通过，零失败、错误、跳过（`build/i13-resume-trig1.log`、`build/i13-resume-trig2.log`）。APK 守卫也拒绝旧 `ReaderView`。下一步由干净提交串行复跑全套本地验收，未上机。

### 续跑结果 · 代码提交 `c9aad8c`

- 干净 main 串行执行 `tools/build.sh --offline --max-workers=1 --no-build-cache :core:test --rerun :app:testDebugUnitTest --rerun :app:testReleaseUnitTest --rerun :app:assembleDebug :app:assembleRelease`，成功生成两份 APK 和回执。XML 实核 50 套 394 项、两变体各 6 套 19 项，失败、错误、跳过均为 0，变体方法逐名一致（去重 413 项）。另起同选项 `:app:lintDebug :app:lintRelease` 成功，各 0 错误、1 条既有 `IntakeScreens.kt:67` 可变集合警告。见 `build/i13-resume-build1.log`、`build/i13-resume-lint1.log`。
- 离线单 worker `-I docs/verification/intake.init.gradle :core:intakeVerification --rerun` 3/3；background、capture、dialogue、knowledge、mastery 五项架构及 `tools/check_privacy.py` 通过。指定独立 `SHISHU_VERIFY_WORK` 无参运行 `python3 tools/verify_inline_reader.py` 通过，包含实际生产排盒、离屏墨迹、Debug 组合与四种负控。见 `build/i13-resume-intake1.log`、`build/i13-resume-guards1.log`、`build/i13-resume-probe1.log`。
- 手工核验脚本首次误将 `evidence` 的二元返回值与回执对象直接比较；按打包器接口解包后，两份回执均与 `c9aad8c` 和实际 AGP 字节一致，未改写回执。待所有 Gradle 进程完成，再跑 `python3 tools/test_dual_release.py` 11/11，含两入口沙盒演练、签名/来源、冲突与篡改负例及 204 件历史保护（`build/i13-resume-dual2.log`）。
- 此后仅提交说明。宿主须从最终干净提交重新双构建、独立复核、归档并取新包摘要，不可复用本次回执。未写正式 `dist/`、未发布、未连接设备或访问真实模型；Android 首帧、字库、触摸和覆盖安装均待授权实测。

## 第十二轮 · 09 同源双安装包

- 从约定的 `f894cb7941195625855332e20e89e58047568efc` 开始。旧归档只读盘点 197 个文件。配置 0.8.0/code11 的 Debug 与不裁剪、不混淆的 Release，均只绑定原项目身份；删除脚本的造钥及创建归档目录行为。为 AGP 增加运行依赖、签名前证书、签名内源码标记和 package 任务结束回执。
- `bash -n tools/build.sh`、`python3 -m py_compile tools/build_origin.py` 通过；`python3 tools/build_origin.py source` 在未提交更改时按预期拒绝。本阶段未声称产包；下一步在干净提交验证两个变体，补齐只读归档及负例。
- 首轮离线 `:app:assembleDebug :app:assembleRelease :app:lintDebug :app:lintRelease` 在 `:app:packageDebug` 失败：其 `doLast` 执行时 AGP 尚未落盘 `output-metadata.json`。证书与 Debug 运行依赖守卫已执行；未得到双包/Lint 结论。改为依赖 `SingleArtifact.APK` 的独立回执任务，由 `assemble` 消费；不自行生成 metadata，下一轮实跑。

- `2e029d6` 的离线构建产出真实双 APK 和各自回执。两次 `apksigner verify --verbose --print-certs` 均为唯一原证书，两次 `zipalign -c 4` 通过。整组命令因 `:app:lintDebug` 失败：`MethodUi.kt` 的 `ProduceStateDoesNotAssignValue`，另有 `IntakeScreens.kt` 的 `MutableCollectionMutableState` 警告。以已有 `backgroundValue` 代替该处 `produceState`，保留外层快照/条目身份切换、记忆关闭时的空结果、后台计算和排序，不抑制 Lint；待双变体复跑。

- 新增双入口的整组预检、原字节暂存和不覆盖归档；独立正负套件只用 `build/` 沙盒。`bash -n` 和 Python 编译通过。对中间版本实际核 `inspect_apk.py` 时，发现 01–08 已有第 14 份方法观察提示词，且标准 Release 用短资源路径；现逐份核对原始资源字节，并沿 manifest 资源 ID 找编译后备份规则，不依赖 XML 文件名。两变体载荷检查通过。实际只读核对旧 197 件树摘要、固定样本、旧 APK 签名和校验文件通过。下一步在干净提交拒绝旧输出，再独立执行双 Lint、单测和沙盒负例；未归档、发布或做设备验收。

- 在干净 `94b8dda`，两个 `--existing --rehearsal` 入口实际拒绝了 `2e029d6` 的已签 APK，未创建目标。全量离线双 assemble、双 Lint、强制 JVM 成功；与实施前 XML 逐名比对原 384 core + 14 App 全在，Release 镜像 14 项一致，不重复计数。两份 Lint 各 0 错误/1 条 `MutableCollectionMutableState` 警告。两包内标记、Release 的 AGP VCS 与当前提交一致。无参沙盒套件首轮 9 组有 1 组失败：proot 模拟硬链接残留隐藏文件，暂存目录清理报 `ENOTEMPTY`。未把它计为成功，亦未清旧现场。独立最小试验实证 `renameat2(RENAME_NOREPLACE)` 保留冲突两端、成功时无残留，采用它并补中途竞写负例。下一步重建并完整复跑。

- `c478e4c` 再次全量双构建、双 Lint 与 JVM 成功；无参 `python3 tools/test_dual_release.py` 的 10 组全部通过（含预检后突然出现同名文件的无覆盖/回滚）。两个真实入口在私有沙盒验签/对齐、核对全部七件与校验行。独立 `:core:intakeVerification` 的 3 项通过；实际跑 06 桌面几何（3 种内置字体）和 08 热返回（28 冷/15 热、28 次 HTML GET、热回绑不多排版）通过。两变体各过 5 个架构及隔离环境的源码/载荷隐私检查。没有设备/真实模型或正式归档结果。
- 补强私有签名文件丢失/被替换时的 `--existing` 阻断：使用仅在本地回执中的文件元信息摘要，不读取或复制私钥，实际证书仍由 Gradle 和 apksigner 核验；模拟缺失和替换只用沙盒空文件。metadata 版号须为整数。下一步在新提交复跑，不沿用上一提交的标签。

- 收尾实测 `9753b1a`：在本机直调离线 Gradle 的 `:app:verifyProjectSigning` 注入合成路径，按预期拒绝。再次运行 `tools/build.sh --offline :core:test --rerun :app:testDebugUnitTest --rerun :app:testReleaseUnitTest --rerun :app:assembleDebug :app:assembleRelease :app:lintDebug :app:lintRelease` 成功。JUnit XML 核对 384＋14 项与原 398 个名称完全一致，Release 镜像 14 项一致，零失败/错误/跳过。两份 Lint 各 0 错误/1 条原警告。`python3 tools/test_dual_release.py` 全部 **11 组通过**；另按原 `git ls-files` 算法独立核对源摘要，并以等长异字节文件实测无旁件补写。旧 197 件仍与基线相同。详见 `docs/iteration12/09-dual-release.md`。
- 下一步归宿主：从最终文档提交再核两包、两份 Lint、独立环回/桌面与其余门禁，正式目录、tag、同一草稿七附件及一次公开仅由宿主操作。实施侧没有写正式 `dist/`、打 tag、推送或上传；没有设备/ART、覆盖升级或真实模型结论。

## 第十二轮 · 08 同页往返阅读

- 基线 `46a6f5e`，留存两模块 XML 中原有 385 个类名＋用例名。实现读者域、版次和源前缀核对、受票据保护的读页与加载、有界图面预留及淘汰。离线 `:core:test --tests '*I12RenderStabilityTest' --tests '*I12LongReaderTest'` 通过（8＋11）。这是领域验证，不是屏幕证明；下一步把实测卡高、已排视口和同一张图的首呈接入共享阅读器。
- 所有 `MathText` 入口显式绑定来源；卡片实际测量并显示核验过的视口像素。编译最先找出了三处漏接的方法证据字段。JVM 实挂还发现此版本 Compose 对内联 `key` 内带标签的提前返回生成无效字节码；改用具名读页函数。App 单测不用 Android SDK 不含的桌面 AWT：宿主绘制适配器提供有分式墨迹的像素，真实 KaTeX 另由 Chromium 核对。页域在转场共享预算，热预览不用异步索引。定向核心 10 项、原全文卡与新消息／笔记回绑用例通过。
- 首轮离线强制 `:core:test --rerun :app:compileDebugKotlin :app:testDebugUnitTest --rerun` 通过：核心 384、App 14，原 385 个名称全在。包括挂起索引、迟到的流式旧版、读者与列表解绑、SQLite 学习记录和环回请求对照。另保留全文关闭时仍精确匹配的背景图，不因未移动源锚而再建预览；此收尾调整待最终复跑。五项架构和隔离环境的源码隐私守卫已通过，未作设备结论。
- 独立入口 `python3 tools/verify_render_stability.py` 离线通过。曾在非零锚点样本发现测试要求根号、输入却只有分式，已补齐合成输入而未放松字形断言。生产票据和内容生成器＋桌面 Chromium：28 次冷建页对应 28 次文档 GET、28 次排版波次；15 次热回绑不建页也不补排。首次进入视口的字形和完整图均逐 RGB 比较，普通整块 210 CSS px，列表项内偏移 11px。放大到 1600×592 真实像素，第七张先触发字节淘汰而非 8 张限额。06 原桌面几何入口在新临时目录复跑通过（3 种内置字体）。下一步核对最终两模块逐名结果与独立收录环回。
- 收尾：核对冻结方案 SHA-256 与指定基线相符。最终业务源码 `23d1423` 离线复跑 `:core:test --rerun :app:compileDebugKotlin :app:testDebugUnitTest --rerun` 成功，逐名 385/385 保留，新增 13，合计 398/398，无失败、错误或跳过。另用原 init 脚本跑 `:core:intakeVerification --rerun`，3/3；五项架构及隔离环境源码隐私守卫通过。08 独立入口补上小图确为八张的对照后再跑通过。学生操作、配置／容量失效和验证层次见 `docs/iteration12/08-stability.md`。未实测手机合成首帧、renderer 进程、触控、峰值内存或帧率。只做本地分段提交，不改版、不打包、不推送；本项止于交给宿主独立验收与同步。

## 第十二轮 · 07 多行草稿编辑

- 核对 `e33aa38f` 和绑定方案；从基线 XML 留存 375 个「类名＋用例名」。本机 BOM 解析为 Material3 1.2.1、UI/Foundation 1.6.8；用 `javap` 核实 `OutlinedTextField(TextFieldValue, …)`、原生纵滚、窗口属性及输入语义。失焦路径也会发出结束组合的值，故用输入连接身份和未定文字处理，不在销毁时保存正文。
- 实现页内短框、展开单视口及表单内切换；编辑状态按页面、字段和表单隔离，只驻内存。定向 `tools/build.sh --offline :app:testDebugUnitTest --tests '*I12MultilineEditorTest'` 通过 6/6：长作答、同文不同身份、组合断连、代理对与上限、旧回声和发送版本。此阶段为生产状态测试，尚非输入组件或真机验收；下一步接入业务并验证实际按钮、原生文本语义和落库。
- 收录／校正、聊天、核对反馈及两类修订表单已接线。按导航条目保稿，按字段更新最新同题对象；核对发送只取走本次版本，旧表单和旧写回不能覆盖新稿。原确认、解锁和应用仍分开。为短屏把收录完成区放入列表，修订窗在同一面板切换；通用 `Field` 和凭证设置未改。
- 定向离线运行 `:app:compileDebugKotlin :app:testDebugUnitTest --tests '*I12MultilineEditorTest' --tests '*ReviewFeedbackEditorTest' --tests '*ChatRequestBarTest'`：10/10 通过（状态 7、实际 App 组件入口 3）。JVM 补齐 mock Android 缺失的文本基础服务，未替换输入框；核对从独立 SQLite 连接重读，取消和过期修订均未应用。初跑区分了「无 IME 的反向范围语义替换」和真实选区/正向替换，也发现取消后需等旧表单确实退出才能点新表单；未以设备手势作结论。下一步复跑原 375 项、三个收录环回及 06 桌面阅读回归。
- 首次全量 385/385、收录环回 3/3、06 桌面阅读均通过；随后的后台架构守卫指出，清理临时页不能一并关闭属于应用的串行保存队列。保留守卫和队列原样，改用本机 Lifecycle 2.8.2 的 `addCloseable` 单独释放编辑页，离线编译与定向 `I12MultilineEditorTest` 7/7 通过。收录／反馈的返回也在原有序写入之后确认草稿可离开：存在未定词或冲突留在原页，不用自动写入来绕开提示。
- 最终源码 `2f25080`：离线 `:core:test --rerun :app:compileDebugKotlin :app:testDebugUnitTest --rerun :core:longReaderFixture --rerun` 成功。XML：48 套核心 374/374、4 套 App 11/11；原 375 项逐名全在，新增 10 项，零失败、错误或跳过。独立 `:core:intakeVerification --rerun` 3/3、06 Chromium 几何、五项架构守卫、隔离环境的源码类型检查通过。操作、命令和设备未验项见 `docs/iteration12/07-editor.md`。未打包、推送或进入 08；止于 07，交宿主独立验收。

## 第十二轮 · 06 只读排版阅读

- 从 `2b3f602` 核对旧的单次测高与 600dp 上限，留存基线 XML 中 363 个具名用例作对照。新增按源区间的格式页索引、逐式恢复、原文／格式页位置映射和转义 HTML；未动输出限额或存储。离线 `:core:test --tests '*I12LongReaderTest' --tests '*LongOutputTest'` 通过（7 + 12 项）。下一步接通共用卡片和全文视口，尚非 UI 或触控结论。
- 共用 `MathText` 已接到标明的卡片预览和一步全屏排版，工具栏与文档各占空间；取消测高追卡，宽式有式尾按钮。`:app:compileDebugKotlin`、`:app:testDebugUnitTest --tests '*LongReaderCardTest'` 通过。宿主实际组合分析消息卡并调用按钮语义；窗口、WebView 出口及页码 IME 不冒充设备。翻页和原文跳页前后，环回请求数和 SQLite 行变更数均未增加；点用户卡的再次发送，两个探针均有变化。早期宿主尝试碰到未挂接的 Android 服务，改为明确区分平台出口；曾被库校验拒绝的合成 ID 改用合法 ID。下一步收紧边界并强制全量复跑。
- 单遍索引保留每式源区间，补验跨空行、相邻定界符、CRLF 和无空尾页。4 MiB 巨式仅给原因与原文页码。离线 DOM 增加不稳定公式、跨页和高过视口的多行式实滚；一度测出大字宽式盒还有 5 CSS px 纵滚，已按实际滚动下沿与可见字形修复，未放宽断言。`python3 tools/verify_long_reader.py` 完整复跑通过：两种宽度 × 两种字号，首末行、式尾及最后分母均可达，三种内置字体实际加载。下一步交付累计结果；不把桌面几何记作手机触控。
- 实施侧收尾（源码 `7c6b777`）：`tools/build.sh --offline :core:test --rerun :app:compileDebugKotlin :app:testDebugUnitTest --rerun` 成功。按 XML 逐名核对，48 套 374/374（基线 363 + 06 新增 11），另有 App Compose 1/1。独立 `:core:intakeVerification --rerun` 3/3；五项架构与源码隐私检查通过。操作、桌面尺寸和复跑入口见 `docs/iteration12/06-reader.md`。未做真机 WebView、触控或真实模型验收，未打包或推送。止于 06，待宿主独立复跑、普通快进同步。

## 第十二轮 · 05 默认采用

- 已将有派发凭据的当前收录接到多题正文写入器；AI 来源、人工决定与独立目录提案分别保存。未明分界、替换响应与跨题证据仍有负例。
- 基线离线 `:core:test --tests '*IntakeFlowTest'` 通过。改动后首次 `:core:test --rerun` 实跑 354 项，20 项失败；针对旧手选前提和缺少真实派发的测试已调整，最终回归与学生路径见 `docs/iteration12/05-defaults.md`。不涉及 APK 或真机。
- 结果和单题均已接到「修订」；题号与分题使用稳定资料身份，作者和归属更正复用逐项写入器。离线 `:app:compileDebugKotlin` 通过。定向 `:core:test --tests '*I12DefaultAdoptionTest' --tests '*I12ReviewLinkBoundaryTest'` 通过（首批 6 项新用例和原 11 项），实测 SQLite 重开、环回请求、局部撤证、回滚保护和备份。
- 补测移到有独立依据的目标题时沿用原场次、撤回未判片段的人工归属、手工绑定与错裁冲突的隔离；加入拆题还原 AI 来源及原批目录影响签名保护。阶段性离线 `:core:test --rerun :app:compileDebugKotlin :app:testDebugUnitTest` 通过，47 套 363 项，应用单测无源码。收尾复跑包含重裁后的锁定/跳过、备份历史篡改负例和 UI 写权限接线。
- 补强重裁保护时，全量复跑发现 01 的「重复行、重排、旧题保护」1 项失败：把上次手存的相同 AI 正文也判作冲突。改为区分手改/否决与逐字相同的旧转录；新收录不覆盖旧题，保留逐行和跨作者撤回断言。修后全量复跑通过；最后另核对未明处计数和手存/修订操作标识不能串用。
- 实施侧收尾（源码 `70f1727`）：离线强制复跑核心 363/363，按名保留基线 354 项，05 新增 9 项；Android Debug Kotlin 编译通过，App 单测 `NO-SOURCE`。另跑收录环回 3/3、五项架构检查及源码隐私检查通过。学生路径、局部撤证和验证边界见 `docs/iteration12/05-defaults.md`；未做真机或真实模型验收，待宿主独立回归后同步。

## 第十轮 · 0.6.1（仅笔记归类和任务模型显示）

- 从干净 `f773997` 建立 `fix/notes-model-ids`，`sha256sum -c .orchestration/i10/preserved-dist.sha256` 初检 163/163 通过。
- 一级类别为错题、笔记、收藏；笔记来源与原因分别可选，收录、搜索索引、详情、备份和 AI 核对共用同一 NOTE。旧 CLASSROOM 只作 JSON 解码别名，没有新增迁移、清库或回填。收录不增加表现事件。
- JDK17 `tools/build.sh --offline :core:test` 按 NoteCollection、AnalysisAssessment、CropPayloadBackup、KnowledgeMigration 四个测试类运行，33 项通过、零跳过（`notes-tests.log`）。下一阶段处理任务覆盖；尚未构建 APK 或做设备验证。本轮详细日志在 `.orchestration/i10/`。
- 任务设置现以完整 `Provider.model` 为主文字、配置序号/名称为次文字；点选与持久化都用完整内部配置 ID，跟随默认不保存覆盖。原默认/删除规则和实际请求适配器不变，移除设置页过时版本。JDK17 定向 `:core:test`（TaskModelChoice、ProviderApi、ProviderSettings）及 `:app:compileDebugKotlin` 通过，3 类 22 项、零跳过；其中 7 次环回 mock 请求核对模型、端点、协议、预算与合成凭证。详见 `model-tests-compile.log`。下一步为版本化交付和全量验证。
- 首页选类与新建（手输、拍照、相册）改为进入同一既有收录命令队列，避免刚选笔记就开始收录时读到上次类别。`python3 tools/check_capture_architecture.py` 静态连接检查通过；此处不是 Android 触控验证，最终编译随整包执行。
- 版本与 APK 检查升至 0.6.1/code9，双打包器按新版本目录输出，保留主包独立来源信息；小包归档前核对 DEX/mapping ID。未改 R8 flags、Room、签名或历史交付。`bash -n` 和 Python 编译检查通过；JDK17、官方 SDK34 android.jar 固定摘要及上一版已归档 mapping 与临时构建输出一致性检查通过（`toolchain-check.log`）。接下来从本阶段干净提交实跑全量测试、构建、Lint 与守卫。
- **已交付**：从干净 `abf6fbd861c32fa54019a9468e73f8af241e2918` 顺序完成 `:core:test --rerun :app:assembleDebug :app:lintDebug`、普通包验签/守卫，再完成 `:app:assembleOptimized :app:lintOptimized` 与小包验签/守卫。37 类 / 282 项全过、零跳过；普通/小包 Lint 分别 0 错误 0/1 警告。旧交付 163/163 哈希一致。两份 APK、源码摘要、匹配 mapping、安装说明均在 `dist/0.6.1/`；具体 SHA256、限制和日志索引见[第十轮报告](ITERATION_10_REPORT.md)。未做 Android ART/设备/真实模型验收；本轮结束，无后续自动任务。

## 当前状态（第二轮0.2.0已构建）
- 原生UI四入口、独立知识、授权后的自动分析、证据聚合/复习、可恢复WorkManager学习任务与通知已实现。低置信/多题/图片过程需确认，画像有证据边界；详见 ITERATION_02_REPORT.md。
- 最终79项核心测试（旧31+新增48）通过；assembleDebug/lintDebug成功，Lint为0错误、9条依赖可升级提示。无真机/模拟器/原生运行截图或真实模型第二轮行为验收。
- 新APK在 dist/0.2.0，签名与保留的0.1.0一致；源码/产物凭证扫描、包资源/DEX检查通过。没有安装/操作手机、发布或push。

## 第一版历史交付事实
- 第一版实现离线收录/编辑/拆并/检索、手动联网整理与辅导、单题事件/记忆、复习与备份。它没有独立知识实体、自动上传分析、跨题知识评估或可恢复后台执行，不能称为已验收的自动学习闭环。
- 31 项 JVM 测试通过；assembleDebug 成功；Android Lint 0 errors / 0 warnings。
- 少量真实请求验证 Chat Completions 和 Responses 的 gpt-6-astra / max 字段均被环境中转接受；总计 3 次玩具文本请求，无个人资料。真实题图、工具、流式、数学行为尚未验证。
- `dist/MathStudyApp-debug.apk` 已生成，17,889,733 bytes；签名 v2、zipalign、包名/版本/离线资源/DEX 构建专用类排除均通过。
- APK SHA256：`afddbb9c1320f78b606a9d96c08ccb77aa62d6c51854c25b405f088f2993508e`。
- 未执行真机/模拟器验收、安装、发布或 Git push。完整限制与逐项状态见 TEST_REPORT.md。

## 已完成环境检查
- Ubuntu 24.04 / aarch64 / proot。
- Codex CLI 0.166.0、Git 2.43.0 可用。
- JDK 17、21；原生 ARM aapt2、apksigner、zipalign 可用。
- 尚无完整 Gradle/Android SDK，需建立可复现构建链。
- 开发中转接口的模型列表请求成功，列有 `gpt-6-astra`；不代表 App 图片/工具/思考参数能力均已验证。
- API key 仅存在于运行环境，未写入项目；App 需要用户在设置自行配置。

## 执行计划（2026-11-17 开始）
1. P0：建立 Kotlin/Compose/Room 与独立 JVM 核心模块、Gradle wrapper；先构建最小 APK，记录 ARM 工具链。
2. P1：实现离线资料、持久图片、来源关系、搜索/编辑/拆并和原生导航；验证核心逻辑。
3. P2：实现提供商与安全密钥、两种协议/流式/取消、整理任务和结构验证；模拟 HTTP 测试。
4. P3：实现版本化提示词、受控工具、题目/全局辅导、可追溯事件和可排除记忆。
5. P4：实现灵活题池、证据总结、变式与安全备份恢复；测试恶意/损坏备份。
6. P5：全链路检查、测试和 APK 构建/签名校验，补齐 README、设计文档和逐项验收报告。

每个阶段在本地分支 `feat/android-v1` 提交；不推送。未完成步骤会继续推进，不把阶段计划当作交付。

## 执行记录
- 已完整读取 AGENTS.md、产品需求、验收、当前任务与原进度。
- `git status --short --branch`：工作区干净，分支 `feat/android-v1`；基线提交 `208c0d1`。
- `uname -m`、`java -version`、`df -h /workspace`：aarch64，JDK 21（亦有 17），可用约 22 GB；原生 aapt2/apksigner/zipalign 可用，无 Gradle/adb。
- 下一步：最小构建与依赖下载验证。所有构建日志放入忽略目录，不提交。

### P0/P1 进行中
- 建立 Kotlin 2.0.21、Compose、Room、纯 JVM core、Gradle 8.10.2 wrapper；限制 heap/workers。实现本地记录仓储、中文组合搜索、保存原来源的拆并、相机/多图入口和基础原生导航。
- 官方 Gradle/GitHub 与 Google SDK 下载超时，改用华为 Gradle/SDK 辅助包镜像与 Maven Central 的 API34 编译框架；下载 SHA256 固定在 `tools/bootstrap_arm.py`。本机 ARM aapt2 可读取该资源表。
- 首次依赖解析漏配 `com.google.testing.platform`，已取消过窄过滤；AGP 默认 SDK 查询与 platform-tools 缺失触发不可达网络请求，已固定 build-tools 并补齐项目内 platform-tools 包。未运行其 x86 adb，不安装设备。
- `tools/build.sh wrapper :core:test :app:assembleDebug` 已生成 wrapper 并进入 core 编译，日志 `.orchestration/p0-build.log`；尚未宣称测试或 APK 通过。
- OpenAI Docs 官方页面（developers.openai.com 与 platform.openai.com）均返回 HTTP 403。实现将依据两种协议的明确字段及模拟服务回归测试；真实模型行为另列未验证，不把提供商自定义 max 能力当作官方保证。
- 首批 `LibraryTest` 3 项已实际通过（中文组合检索、收录不推断薄弱、拆并保留来源/图片）。报告在 `core/build/test-results/test/`。
- Android 编译遇到 Kotlin FIR 内部错误（Room databaseBuilder 的 Class 类型解析）；定位后备 android-all 不含 java.lang.Object/Class 等 SDK 核心桩。正补齐公开 SDK 29 的基础类桩与 core-for-system-modules；尚无 APK，日志同上。

### P0/P1 构建通过；P2/P3 核心通过
- 本地提交 `0a7e3bb` 建立工程与工具链。已用公开 SDK29 的 Java 核心桩补齐 API34 框架；该 SDK29 包不含 core-for-system-modules，所以 Android 编译目标改为 Java 8 字节码，构建仍使用 JDK17。修复后 `tools/build.sh :core:test :app:assembleDebug` 成功，首个 APK 已生成，尚未作为最终交付包。
- `.orchestration/p1-build.log` 与 `p2-build.log`：构建成功；P2 核心 21 项测试通过（Library 3 / ProviderApi 7 / Learning 5 / PolicyAndTool 6）。包含真实 MockWebServer HTTP/SSE、取消、max 字段、端点规范化、覆盖优先级、来源排除、复习与数学规则检测。
- `apksigner verify --print-certs app/build/outputs/apk/debug/app-debug.apk` 成功，签名为项目独立 debug key；密钥文件未跟踪。
- 实现两种协议、Keystore 密钥、版本化提示词、结构化整理校验、受控检索工具、学习记忆与上下文预算。官方文档 403 仍为记录中的外部核验限制。
- 后续整合已实现模型设置/任务取消、整理预览、辅导、离线 KaTeX、记忆管理、灵活复习、变式及备份 UI；尚在整体加固，不能把“代码存在”视作真机验收。

### P4/P5 进行中
- `.orchestration/p4-build.log`：整合构建成功，加入备份 round-trip、损坏/缺失附件、路径穿越、大小上限、重复 ID/引用/循环检查测试。
- 自审发现并修复：图片导入与清理竞争、取消边界后的提交一致性、变式复核文字可能提前泄露答案、一次普通尝试错误覆盖旧学习状态、记忆排除后历史总结失效标记。正在执行最终回归与 APK 检查。
- 无设备或模拟器，尚未执行相机、SAF、Keystore、Compose 布局和进程恢复的真机验收。
- `p5-build.log`：单元测试/assembleDebug/lintDebug 成功，lint 0 error / 1 warning（Android12 数据提取规则）。已补充明确排除云备份和设备迁移的 XML，等待最终复验。
- 首轮真实无个人数据冒烟通过实际 core ProviderApi 发起两次请求：Chat Completions + gpt-6-astra + max 返回成功；Responses 暴露成功响应 `error:null` 的误判。已修正 JsonNull 检查并加入回归用例，只追加一次 Responses 重测。环境密钥未输出、未写入文件、未加入 APK；日志仅记录协议/成功与否/响应字符数。

### P5 最终验证与交付
- `.orchestration/release-validation.log`：31 tests / assembleDebug / lintDebug 成功；Responses 重测成功（响应 2 字符），未再增加真实请求。
- 最后修复排除事件仍影响复习优先级的问题、共用来源的记忆失效，以及归档导出大小需包含清单/ZIP 开销的边界；`.orchestration/delivery-validation.log` 完整回归成功，耗时 3m03s。31 tests、0 failures/errors/skipped；Lint `No issues found.`。
- `tools/package_debug.sh --existing`：生成 dist APK/SHA256/安装说明/签名报告；`tools/inspect_apk.py` 验证 minSdk26、targetSdk34、包名 cn.shishu.study、版本0.1.0、10 个提示词和离线公式资源；检查 25,679 个 DEX 类，无 SDK/Java 基础类或 LiveSmoke 测试代码混入。
- 交付产物与日志均忽略。自动检查跟踪文件/APK 未包含开发环境密钥；没有输出密钥值。
- Room schema 1 已导出版本化。测试临时目录和 Android 构建用户目录均限定项目路径；未改其他项目、全局 Codex 配置，不使用整任务 timeout。
- 后续验收重点：实际设备相机/多图/文件选择与恢复、Keystore/杀进程、长内容/大字号/暗色、真实图片和工具流、逐题高中数学人工复核。后续优化：大规模库分页、自动后台整理续跑、精密裁剪。
- 功能交付提交：`106213c`（此前工程 `0a7e3bb`、协议/学习核心 `2f2d67c`）。随后仅整理交付文档，无功能改动。
- `tools/build.sh :core:test` 再次验证项目内临时目录配置成功（44s）；31 项仍全通过。提交前 staged 路径/体积/开发密钥检查通过，APK/SDK/缓存/日志/私钥均未 stage。

## 核验约束
未实际运行的测试不得写通过；构建失败不得宣称存在 APK；无真机记录不得声称 UI/设备兼容性已验证。

### I02-1 设计与基线核对
- 读取 AGENTS、PRODUCT_REQUIREMENTS、ITERATION_02、PROGRESS、ACCEPTANCE 与现有 core/Compose/仓储/构建代码。当前分支 feat/v2-learning-profile，起点 60f582d，工作区原本干净。
- 明确第一版缺口，修正 README/本进度/TEST_REPORT 的自动化边界；可评审布局、tokens、迁移/后台/证据设计见 ITERATION_02_DESIGN.md。
- 执行 git status/log、源码读取、磁盘/旧交付目录检查：dist/0.1.0 存在约18MB，剩余约20GB。未访问手机、未读取用户学习资料。
- 此阶段未运行新测试；下一步实现 schema2 迁移、知识实体与可测证据规则。

### I02-2 数据迁移与独立知识
- 新增知识实体/多对多角色、集合身份、输入版本及分析/持久任务数据结构；精确别名归一、未知标签待归类、双向知识检索、用户编辑与冲突检查。
- Room 1→2 保持 records 表不删库；逻辑 schema1→2 在事务加载时迁移，原图片/来源/事件/提供商/偏好保留。旧标签不猜测评估证据。备份兼容 schema1/2，拒绝未来版本，签名路径未变。
- `tools/build.sh :core:test :app:compileDebugKotlin` 实际成功（1m58s），40 项 JVM 测试通过（旧31+新增9）；日志 `.orchestration/i02-model.log`。包括真实宿主 SQLite 关闭重开、合成 schema1 备份及媒体、别名/类别/迁移/未来版本检查。
- 旧备份测试未来版本从2改为3以保持其拒绝未知版本的断言；未弱化旧测试。宿主 SQLite 不等同 Android Room/真机升级验证；设备安装和 Keystore 升级未验。
- 下一步：带证据引用的分析应用、跨题评估、持久队列状态机与幂等/取消/恢复测试。

### I02-3 自动分析与知识评估核心
- 实现同题/同输入版本防重、网络/配置等待、租约写入校验、有限指数退避、暂停/取消/恢复与阶段产物；修改题干/过程/图片角色会使旧任务失效。
- 一次结构化请求合并识别与错因候选；只接受可核对学生原文，纯题干/课堂资料不生成负面证据。图片提取过程、低置信、多题需确认；保存分析不展开答案。已有手工题干不被模型改写。
- 本地知识评估跨题聚合，独立样本按题去重、重复验证要求不同日期；区分AI推断/用户自述，自述看懂不算掌握。排除/删除/修订会改变画像与复习推荐；关闭记忆停止画像计算。
- `tools/build.sh :core:test` 成功（1m16s），60 项测试全通过（40+分析评估12+任务8），日志 `.orchestration/i02-analysis.log`。此阶段只是核心逻辑测试，Android 调度/通知尚在下一阶段接入，不声称手机后台已验收。

### I02-4 可恢复 Android 后台执行
- WorkManager 按稳定任务ID/代次/阶段创建唯一工作，网络阶段设置联网约束与指数退避，应用级互斥限制并发。原图/文字事务完成后才可调度；删除/失效/暂停/取消会取消对应 Work。
- 所有学习网络操作从 ViewModel 移到应用持久队列。整理、辅导/检索、总结、变式、记忆候选均由 CoroutineWorker 执行；变式生成/复核分阶段保存。流式约800ms节流落盘，中断内容明确不完整；无 token 续传承诺。
- 声明 dataSync 前台类型/权限、通知权限；WorkManager 前台通知提供回到任务页与显式取消广播。前台启动被系统拒绝时保存失败原因，可重试。无任务时不常驻。
- 首次编译出现集合名称与 Kotlin Collection 冲突/跨模块 smart cast 错误，已改名 ItemCollection 并修复。`tools/build.sh :core:test :app:compileDebugKotlin` 重跑成功（1m33s），64 项测试通过；日志 `.orchestration/i02-background-fix.log`。初次失败日志 `.orchestration/i02-background.log` 保留。
- `python3 tools/check_background_architecture.py` 静态架构约束通过：应用作用域所有权、WorkManager、阶段保存、前台声明、取消入口；这不是设备生命周期测试。新增4项验证离线应用已保存结果、变式复核复用、迟到结果和旧画像失效。
- 包版本已增至0.2.0/code2，包名和私钥路径保持。UI任务入口/通知授权说明正在整合；锁屏/划走/强停/通知取消在手机上的行为未验。

### I02-5 原生UI整合与回归
- 四底部入口、突出拍照收录的首页、真实证据巩固入口、分类搜索与缩略图题卡、独立知识/详情、题目四分区及底部辅导、折叠高级编辑和分组设置均已实现。新增自动联网授权与后台任务页、通知权限说明/主动系统设置入口。
- 学习记录/复习可明确选择被检验知识，事件修订/排除/删除可用；结果低置信确认、跨题判断依据和双向题库跳转接入。已完成变式/记忆候选在任务页可重开查看与保存，变式按任务ID幂等。
- 自审修复输入修改后单题推荐仍读取旧证据、历史总结失效、重复原图/重复题干计数、取消误触及其他任务，以及规范知识名/旧别名筛选遗漏。所有画像/复习/模型上下文共用有效事件边界。
- `.orchestration/i02-ui-fix.log`（3m31s）、`i02-regression.log`（3m34s）、`i02-final.log`（3m16s）、`i02-delivery.log`（2m59s）实际测试/assembleDebug/lintDebug成功；最终Lint为0错误、9条依赖可升级提示。最后一次别名回归 `i02-alias-final.log` 已完成79项测试与APK构建，Lint在本阶段提交时继续执行，结果记下一交付阶段。
- 当前79项=旧31+新增48，0 failures/errors/skipped；包含模拟HTTP自动流水线、schema1记忆/消息/任务/复习/媒体迁移、schema2新实体备份往返、SQLite重开。静态后台架构与源码凭证扫描通过。
- Compose浅色/暗色大字@Preview定义已编译；另提供明确标注非截图的SVG设计示意。没有原生渲染截图，不声称UI视觉/手机生命周期已验收；下一步完成最终签名/资源/凭证检查与交付文档。


### I02-6 最终交付与文档
- UI/回归提交 e791b13。最终 `tools/build.sh :core:test :app:assembleDebug :app:lintDebug` 成功（2m44s），日志 `.orchestration/i02-alias-final.log`；79 tests / 0 failures / 0 errors / 0 skipped。
- Lint报告 `app/build/reports/lint-results-debug.txt`：0 errors / 9 warnings，全部GradleDependency可升级提示。本轮保留固定的SDK34兼容依赖，不隐藏警告。先前阶段读取的“无问题”报告为当时结果，最终以此报告为准。
- `tools/package_debug.sh --existing`、静态后台架构检查、`tools/check_privacy.py <新版APK>` 全部成功；日志 `.orchestration/i02-package-final.log`。APK 18,496,001 bytes，cn.shishu.study / code2 / 0.2.0 / min26 / target34；签名、zipalign、11个提示词/离线公式资源/26,468个DEX类检查通过。
- 新版SHA256：ae628bbc7ba95c1f24dc5ecd42ab9f1ecc6be6a6900ecacfda42e9af89807187。0.1.0备份原SHA256未改变；公钥证书与新版一致。APK与签名私钥/工具链/日志均未stage。
- README、ARCHITECTURE、PROMPTS_AND_MEMORY、BUILD、UPGRADE_AND_BACKGROUND、ITERATION_02_REPORT已更新，报告逐项区分触发、手动确认、核心检查与设备/模型未验。
- 后续由用户自行验收：同签名实际覆盖升级/Keystore、相机/SAF、锁屏/后台/划走/强停重开、通知取消、真实Compose视觉及大字号、真实题图与数学正确性。未操作手机，不承诺永久保活。开发范围内无编译阻塞；设备与模型质量仍未验收。

### I03-1 模型设置与统一请求参数
- 搜索弹窗取代模型 chips：固定搜索/数量、LazyColumn、完整ID详情、大小写无关搜索、精确ID、去重排序、10000候选防御上限及省略提示；当前编辑端点/协议/密钥参与获取，代次阻断过期回调。
- 删除 supportedEfforts 输入与 membership 校验；旧字段仍可恢复。单一档位按协议原样发送。能力测试128 token/30秒，结果绑定精确配置、区分接受/拒绝/未确认，仅保存时持久化；模型列表不视为能力证明。
- 统一128..524288及10..6000，建连20秒/写入30秒独立；UI新建工厂524288，旧缺省仍2048/90；一键长思考回填需保存。Agent/Worker预算策略已定义，下一阶段接入。
- 实际执行 tools/build.sh :core:test :app:compileDebugKotlin：首次因新增测试括号遗漏失败，修复后成功（41s），89项测试全部通过，日志 .orchestration/i03-settings-fix.log。原79项保留，将旧“未声明必须失败”改为未知枚举仍拒绝、未声明max可发送的断言。
- 此阶段未做设备UI/真实模型测试。正在继续接入多轮时限、大输出分块持久化与备份，不能把此阶段当成最终交付。

### I03-2 长请求预算与大输出闭环
- Agent按每请求provider预算、最多4轮/一次修订计算上限；Worker按REQUEST或CHECK实际覆盖模型计算阶段上限；本地工具仍2秒。调度只派队首，旧并发Worker取锁失败即退避，不在普通Worker中空等100分钟。
- 长配置（>300秒或>32768 token）及超时不自动重发，恢复后待手动确认用量；取消/租约/输入版本校验保留。任务显示已等待时间与实际轮次/修订状态。
- 4 MiB UTF-8可见正文、32 MiB事件、64 MiB传输、26 MiB阶段artifact统一边界。非SSE增量JSON提取可见正文，SSE节流快照；到限/断流/长度终止均保留已收部分并报不完整。输入上下文仍80000字符，超长修订跳过并标记人工核验，不重复高成本生成。
- 去掉消息/partial/checkArtifact的80k静默剪裁。逻辑记录分成最多24000字符物理行以避开CursorWindow大行，旧未分块记录仍可读；缓存序列化、事务只写变化行；长输出15秒检查点、结束立即刷新。UI每页2400字符及跳页/原文入口。JSON备份流式读写，data.json上限64 MiB、归档总量256 MiB。
- 实际执行 tools/build.sh :core:test :app:compileDebugKotlin 成功（1m47s），103 tests / 0 failures/errors/skipped，日志 .orchestration/i03-long-regression.log。此前接入编译及89项基础回归亦成功（2m15s，i03-output.log）。
- 新增虚拟时钟验证350秒、四轮5999秒、一次修订、CHECK覆盖、6000秒有限超时/主动取消；MockWebServer双协议SSE/JSON >2 MB → partial →阶段记录→宿主SQLite关闭重开→最终消息→备份恢复无丢失，4 MiB到限保留前缀，400/422/504、延迟/间歇/中断、9 MiB备份及Unicode分块分页均通过。
- 宿主SQLite和虚拟时钟不等于Android Room运行/真实100分钟/真机UI验收；这些仍未测。下一步版本、签名、APK与Lint全量交付验证及文档。

### I03-3 0.2.1最终交付
- 固定code3/0.2.1；同包名/同debug签名。补充Header及跨delta密钥脱敏、无delta终止帧length判错、跨分片Unicode字节预算及记录复用测试。原始结构化回应只在任务页查看，不进入辅导历史。Worker原子领取执行快照，避免运行中改配置造成外层预算与实际provider不一致。
- `tools/build.sh :core:test :app:assembleDebug :app:lintDebug`最终成功：108 tests / 0 failures/errors/skipped（3m42s，.orchestration/i03-wire-final.log），包含SSE原始字节（CRLF/注释/封装）限额回归。此前107项全量成功（4m15s，i03-final.log）、Worker快照修正后assemble/lint成功（2m58s，i03-snapshot-final.log）、106项全量成功（3m55s，i03-delivery.log）。Lint最终0 errors / 9 GradleDependency warnings。
- `tools/package_debug.sh --existing`成功（.orchestration/i03-package-final.log）：签名、zipalign、包名cn.shishu.study/code3/0.2.1/min26/target34、资源/26585 DEX定义、后台静态约束、源码/APK凭证扫描通过。打包脚本语法检查通过。
- 新APK 18,423,790 bytes，dist/0.2.1/MathStudyApp-0.2.1-debug.apk；SHA256 07ab082dde9e67afb298f2cde781cc25d8434c8c555703354de51defc890623f。旧0.1.0和0.2.0 APK原SHA256不变，三版证书一致；签名私钥、SDK、缓存、日志、APK均不入Git。
- README、ARCHITECTURE、PROMPTS_AND_MEMORY、BUILD、UPGRADE_AND_BACKGROUND、INSTALL及ITERATION_03_REPORT更新，明确旧配置不变、6000秒为单请求、长阶段手动重试、正文4 MiB/事件32 MiB/传输64 MiB、备份data64 MiB和输入独立限额；不保证完整524288可见token。
- 本轮没有真机/模拟器/截图/100分钟真实请求或真实模型测试，没有操作手机/安装/发布/push。待用户自行验收覆盖升级/Keystore、弹窗键盘与暗色大字、长文公式及手机内存、FGS/锁屏/取消/强停重开、真实接口能力与数学正确性。开发交付无构建阻塞；工作继续需要设备的部分不冒充已通过。

### I04-1 滚动结构与索引（先于收录功能）
- 按第四轮授权开始，不再等待第三轮；分支 feat/scroll-performance-capture，基线 76148f2 / 第三轮最终4868aea。沿用 tools/build.sh，没有重建SDK或操作手机。
- 首页/知识关联与证据/详情多图与事件/记忆/任务/复习的动态数据逐项Lazy组合；题卡改读后台构建的索引，消息delta和任务正文不进入索引键。中文搜索、知识分组和模型筛选移出UI线程。画像一次索引有效证据与样本，不逐知识反复扫描全库。
- 保留原MathPage HTML tag去重，增加纯文本轻量路径及安全WebView复用/测高回调清理；分页全文入口、KaTeX隔离及轻量页面/展开动效保留。Coil仍按布局约束异步加载缩略图。
- 增加同包名/同debug签名、非debuggable且profileable的optimized构建定义，R8/资源缩减与显式Room/Worker/序列化保留规则；此构建只是本地对照用途。
- tools/build.sh :core:test :app:compileDebugKotlin 成功（1m47s，.orchestration/i04-performance-compile.log），原108测试通过。后续新增6项性能/失效回归，114 tests / 0 failures/errors/skipped；5000题+5000媒体+5000事件+60知识本次宿主索引96ms，100次消息变更0重建，不是手机帧时间。
- :core:performanceFixture 已生成并通过备份自检的5000题合成包 core/build/performance/synthetic-only.zip；不自动导入或安装。原生Perfetto/gfxinfo与重组验证方法见 PERFORMANCE.md。
- 首次全量build因Compose Lint对通用produceState赋值检查报1错失败（8m18s，i04-performance-check.log）；已改用remember状态与LaunchedEffect明确更新，正在重跑debug/optimized/Lint，最终结果补记后提交。设备帧率、触控及R8后的设备冒烟均未验证。
- 性能阶段提交前：重跑中的 :core:test 114项保持通过、:app:assembleDebug 已成功；debug APK包内容/DEX/环境凭证扫描通过，与保留0.2.1证书相同。i04-performance-final.log 中optimized与Lint仍在执行，最终核验会在本轮交付报告补充，不把它们提前记为通过。性能结构和领域回归先独立提交，继续收录功能。

### I04-1 补记最终验证
- 性能提交为 `18a3867`，先于以下收录/裁剪功能。`.orchestration/i04-performance-final.log` 最终 BUILD SUCCESSFUL（7m31s），114项测试、debug/optimized构建、lintDebug通过。初次produceState Lint问题已修复。
- 优化包检查发现R8生成3个带synthetic标记、仅抛NoClassDefFoundError的API兼容桩；不是整个SDK混入。最终交付将限定名称、类/方法结构、字节码及mapping标记校验，不关闭SDK类禁止规则。R8设备运行仍未验证。

### I04-2/3 收录会话、混合角色与真实裁剪
- CaptureSession/PendingImage、统一队列门控、应用作用域FIFO保存接入：仅明确返回/完成才结束；异步原图、未确认范围协调后提交一次最终版本。相机/相册、锁屏、旋转、恢复与裁剪返回不提交。未改动编辑恢复旧任务，长请求需手动重试；实际追加/重裁/文本/角色更正使旧租约和自动证据失效，人工历史保留。
- 默认AUTO、同图多片段/作者/题号/来源与人工校正；单次请求联合所有当前图片，不凭笔色判断作者。教师/未知作者不产生学生错误，多题只分配明确归属证据。旧AI填充与原输入区分，追加后发送完整最新资料。
- 拍照/相册逐张自由矩形裁剪：边角/移动、缩放、旋转、重置、预览及明确整图。原图保留；派生PNG原子写入、EXIF 1–8方向/镜像、分区异步解码与尺寸预算，整数像素映射避免逐像素临时对象。所有联网图片路径校验当前派生来源/参数/大小/哈希，缺图不回退原图。相同重裁幂等，选图顺序不受确认顺序影响。
- Room schema3非破坏迁移，记录/备份新增会话、待处理图、人工片段、选区和历史来源；备份与清理共用引用闭包。旧图先确认范围，provider ID/KeyVault/既有设置保留。恢复未复制URI要求重选。详见 `CAPTURE_AND_SCHEMA.md`。
- 实际验证：`i04-capture-regression.log` 148测试/Android编译成功（55s）；`i04-capture-check.log` 150测试/assembleDebug/lintDebug成功（3m59s）；`i04-capture-final-compile.log` 150测试/Android编译成功（1m56s）。新增4项迁移回归后 `tools/build.sh :core:test` 成功（53s，`i04-migration-tests.log`），154 tests / 0 failures/errors/skipped。
- 最后整数像素映射、题卡有效图、历史入口及逐图UI状态修正后，`tools/build.sh :core:test :app:compileDebugKotlin` 再次成功（1m56s，`i04-capture-ready.log`），154项通过。静态收录/后台架构、凭证检查及 `git diff --check` 均通过。
- 原108项未删除。4处旧用例按新契约更新：BackupTest未来schema3→4；KnowledgeMigrationTest期望2→3及未来3→4；AnalysisAssessmentTest图片证据补充真实来源与明确学生片段，保留待确认/确认后断言。新测试包含业务生命周期模拟、队列门控、SQLite重开、真实PNG像素、EXIF×旋转、原子失败、双协议本地HTTP图片载荷、辅导/重试和备份往返。
- 未调用真实模型、未操作手机。宿主SQLite/像素/业务事件测试不是Android Room迁移、ExifInterface/BitmapRegionDecoder、相机/手势/生命周期或识别准确率验收。下一步升0.3.0/code4，完整双构建/Lint、APK检查、同签名交付和报告。

### I04-4 版本与交付检查
- 收录/裁剪提交 `9b4fa04`，先前性能提交 `18a3867`。版本升为0.3.0/code4，提示词版本2026-11-v3；README、INSTALL、架构、提示词/记忆、schema/备份、BUILD、升级与第三方资源文档已同步，保留旧版报告。
- 首轮全量 `tools/build.sh :core:test :core:performanceFixture :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized` 成功（9m26s，`i04-delivery.log`），154项全过。debug Lint 0 errors/9 GradleDependency warnings；optimized 0 errors/1 UnusedAttribute（profileable shell仅API29+生效，26–28忽略），未隐藏提示。
- APK检查器增加Room/Worker/序列化器保留及精确R8兼容桩验证。首次匹配aapt2完整命名空间/true表示、ForegroundServiceStartNotAllowedException的Parcelable接口时拒绝；按实际结构修正后，两包检查通过，15项负向DEX守卫用例通过，未修改APK字节。该次产物不是最终包。
- 复查旧schema2标题来源不足，迁移改为保守保留旧标题，避免人工标题被新分析覆盖；新增第155项测试已通过（`i04-final.log`中的core:test）。另收紧备份恢复：无论有无本地原图都清空外部URI，仅用备份内原图继续裁剪或要求重选；此新增测试及最终双包待下一完整运行，最终结果继续补记。
- `i04-final.log`相同全量命令最终成功（9m54s），155项通过。此时源码已补上外部URI恢复防护，故该次中间包不交付；已串行启动 `i04-release-final.log` 对全部最终源码重新验证，没有并发Gradle写入或整任务timeout。
- `i04-release-final.log`中core:test与performanceFixture已完成，156 tests / 0 failures/errors/skipped。新增用例拒绝把备份中的外部URI当作读取授权，同时保留本地原图供裁剪；当前继续最终双assemble/Lint，尚未将中间包写入交付目录。
- 最终源码debug构建/Lint完成后，`tools/package_debug.sh --existing`成功（`i04-package-debug.log`）：18,665,753 bytes、SHA256 `248ea96edfcee7106e33da7b4b635a0f29c868ad76a339c3d90d49d203775c0a`，26,882个DEX定义/Room/Worker/序列化器/资源/zipalign/签名/凭证检查通过。0.1.0、0.2.0、0.2.1旧APK原SHA256不变，证书相同。optimized仍在最后R8构建，完成后单独核验。
- 最终全量构建结束：`i04-release-final.log` BUILD SUCCESSFUL（9m26s），156 tests / 0 failures/errors/skipped、performanceFixture、assembleDebug/assembleOptimized、lintDebug/lintOptimized全部成功。debug Lint 0错误/9依赖提示，optimized 0错误/1 API29 profileable属性提示。最终5000题宿主索引332ms、100次消息变化0重建；不是手机帧时序。
- `tools/package_optimized.sh --existing`成功（`i04-package-optimized.log`）：2,248,156 bytes，SHA256 `e560493beafc621af5413d2f04cd922bdd8608c92d4e03a98efa1d141243e013`；4,060个DEX定义、Room/Worker/序列化器、3个精确R8兼容桩、15项负向守卫、非debuggable/profileable、资源/zipalign/签名/凭证检查通过。与debug及旧版证书一致：`d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae`。
- 两包和SHA256/签名/优化mapping/安装说明已在dist/0.3.0，旧包保留。ITERATION_04_REPORT列出先性能后功能提交、实际日志、行为、预算和设备边界；README/INSTALL/架构/提示词/升级/备份文档更新，未抹掉旧验收历史。源码/产物扫描无环境凭证，APK/日志/缓存/私钥不入Git。
- 本轮开发交付无构建阻塞。尚未执行手机帧率/触控/相机/大图清晰度、Room/KeyVault真实覆盖、R8设备冒烟、后台系统行为或真实模型质量验收；不宣称稳定60/120fps、准确识别或永久保活。不安装、不push、不操作手机，后续设备方法见报告与PERFORMANCE.md。

### I05-1/2 来源绑定的核对领域、回写与持久请求
- 以0992af4交付、2d70099需求为基线开始；第五轮子文档的“第四轮仍运行”是历史排队描述，未等待或打断第四轮。没有递归Codex、真实模型调用或手机操作。
- 新增ReviewDialogue/ReviewTurn、稳定分项与人工保护、受限before/after补丁、待应用提议/输入草稿/应用历史。低置信和已归档分析均可核对；整份确认核心入口不能绕过现有会话。模型不能设确认状态/事件ID/目标/置信权限。
- 明确局部应用原子修改资料、人工片段、分析与有效证据；稳定事件ID和时间不重复计次，教师/未知来源不算学生错误，人工历史保留。多题只保存选中子题、归属可转移，源页变化使子题证据失效；删除子题使旧会话只读，不能重建已删子题。排除/删除/人工改写证据不复活。
- 输入修订同时协调当前分析/会话/源任务版本，避免立即过期及自动整理重复收费。新图/重裁/真实编辑继续遵守草稿门控。记忆权限/恢复epoch失效，重新载入需明确清除未应用提议。
- 新增TaskKind.REVIEW，共享Worker、完整有效裁剪输入和动态provider预算，每次发送最多一次请求；超上下文不截断。原始回应与结构提议分开，断流/非法JSON不应用。schema4保留records物理表，3→4非破坏迁移；旧1/2/3、provider ID/KeyVault路径不变。设计见DIALOGUE_AND_SCHEMA.md。
- 实际执行：i05-core-first.log首次156测试中5个schema版本预期失败；修改仅为BackupTest未来4→5，KnowledgeMigrationTest期望3→4/未来4→5，CaptureMigrationTest及CropPayloadBackupTest迁移期望3→4，旧安全断言保留。i05-domain.log一次测试编译因Companion通配导入失败，已改显式导入。
- i05-domain-tests.log：183测试通过；i05-dialogue-ui.log：183测试与Android编译成功（2m7s）；i05-scope-regression.log：187测试与编译成功（2m7s）；i05-phase1-final.log成功（2m4s）；最后i05-phase1-ready.log执行tools/build.sh :core:test :app:compileDebugKotlin成功（2m21s），188 tests / 0 failures / 0 errors / 0 skipped（旧156+新增32）。
- 新测试包括真实本地HTTP双协议、多轮持久任务/保存阶段/确认回写到评估与复习、有效裁剪PNG载荷、非法补丁/断流/取消/恢复、SQLite重开、备份与旧schema迁移、删除/归属移动/排除/记忆关闭、幂等及消息不重建索引。源码隐私扫描与三项静态架构检查通过。设备Room迁移/生命周期、真实数学与识图质量未验。下一阶段提交原生UI并运行双APK/Lint交付。

### I05-3 原生逐项核对UI与恢复续跑
- 核心阶段提交48fa84d。待核对任务与已归档分析接入独立“和AI核对”页面：自由反馈、正确/有误/不确定、离线手动编辑、旧值→新值/来源、冲突解锁、明确选中范围确认应用、会话草稿/取消/原文/应用历史。动态行使用Lazy/stable key/contentType和后台投影，长文继续离线分页。旧整份确认按钮移除；清晰普通整理自动应用、图片错因/低置信/多题/归属不明需确认的原门槛没有放宽。
- 补齐原候选歧义说明与备份中分析来源/稳定事件ID验证；局部修改保持未涉及旧AI事件全文，不给未核对项贴“已认可”标签。新增歧义/来源用例及无关事件完全不变断言。
- i05-delivery.log实际完成中间188测试、performanceFixture、双assemble与双Lint（10m18s）：debug 0错误/9条GradleDependency提示，optimized 0错误/1条UnusedAttribute提示。中间两包结构检查、optimized15项守卫通过；它们不是最终交付。
- i05-release-final.log在最终源码的189测试及performanceFixture成功后，于Android构建阶段被用户误停宿主命令8aad8d07，无BUILD SUCCESSFUL，未打包到dist/0.4.0。用户明确恢复后，从同一会话/分支及全部未提交改动续跑；没有重建/回退/清理用户改动，原codex-v5和构建日志保留。
- 续跑使用独立i05-resume1-final.log：tools/build.sh :core:test --rerun :core:performanceFixture :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized。提交本阶段时，重新执行的189 tests / 0 failures/errors/skipped、performanceFixture与assembleDebug已完成；optimized和Lint仍在继续，结果补记交付阶段。三项静态架构检查、源码隐私检查与git diff --check通过。
- 版本/设置文字/检查器/打包路径统一0.4.0/code5，提示词2026-11-v4。用户追加的发布约束已落到安装/构建/性能说明及优化包打包标记：0.3.0 optimized启动即崩溃、debug正常是已知设备报告，根因未明；本轮不修复，0.4.0 debug为默认交付，optimized仅诊断保留、未经设备复测、暂停推荐使用。保留全部旧APK/mapping，不拿编译/DEX守卫声称故障修复。
- 本轮完成后停止；排队的优化包故障修复、通用兼容专项和小方法数值掌握/记忆曲线均未开工。接下来只完成本轮最终双构建检查、签名/隐私/旧包保全、报告与交付提交。

### I05-4 最终统一验证与交付

- 原生UI与发布约束阶段提交 `cdeb48b`。意外停止后沿原会话、`feat/analysis-clarification` 分支及全部现场改动续跑，未重建/回退项目、覆盖原日志或递归启动Codex。
- 最终 `tools/build.sh :core:test --rerun :core:performanceFixture :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized` 已全部成功（8m3s，`.orchestration/i05-resume1-final.log`）。实际重跑189 tests / 0 failures / 0 errors / 0 skipped，旧156保留，新增33项；debug Lint 0错误/9条GradleDependency提示，optimized 0错误/1条UnusedAttribute提示。
- 最终合成5000题/5000媒体/5000事件/60知识的宿主索引119ms，100次消息变化0重建；performanceFixture合成备份生成及检查成功。不是手机帧率/内存或真实模型质量验证。
- `tools/package_debug.sh --existing`、`tools/package_optimized.sh --existing` 均成功，独立日志为 `i05-resume1-package-debug.log` 与 `i05-resume1-package-optimized.log`。两个最终包均为 `cn.shishu.study / 0.4.0 / code5 / min26 / target34`，资源/zipalign/签名/Room/Worker/序列化器检查通过；debug27113个DEX定义，optimized4148个DEX定义与3个精确R8兼容桩，15项负向守卫通过。
- 默认交付 `dist/0.4.0/MathStudyApp-0.4.0-debug.apk`：19,028,791 bytes，SHA256 `c78e0be854177f4b1b9ad5a3f8b62dcdc4b321e78a7487d1ca4e91f8b6ea7d7b`。仅诊断保留 `dist/0.4.0/MathStudyApp-0.4.0-optimized-local.apk`：2,312,999 bytes，SHA256 `83d976a40f90d6eb3ac7a1650a431c5c801a851e10b7f59b75bf2078e013a4bf`。
- 两包和全部旧包证书一致：SHA256 `d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae`。六份旧APK的原SHA256检查全部通过；最终目录保存校验文件、证书比对、mapping、安装说明和optimized暂停推荐标记。APK/日志/密钥/缓存均未纳入Git。
- 三项静态架构检查、源码/最终APK隐私扫描、打包脚本语法、文档本地链接及 `git diff --check` 通过，未打印凭证。README、架构、提示词/记忆、安装/迁移与ITERATION_05_REPORT已反映最终行为和核验事实，旧验收历史保留。
- 没有设备/模拟器、真实模型或手机操作。真机对话UI、进程恢复、覆盖升级/Room/KeyVault、R8运行、帧率及真实数学/识图质量未验。已知0.3.0 optimized启动故障原因未明，本轮未修复/复测；0.4.0 optimized不推荐安装使用，静态检查通过不代表崩溃解决。第五轮到此完成并停止，不push，不启动后续崩溃修复或数值掌握功能。


### I06-1 启动诊断与可重复库模型缺陷（独立进程一）
- 从需求e86cf83/交付817feff、fix/optimized-startup-compat开始。最新串行授权覆盖旧等待状态；本进程不实现第七轮，不启动Codex/子代理，不操作手机或调用真实模型。
- 保存dist全部38个文件摘要到`.orchestration/i06/old-dist-sha256.json`，将8份旧APK与2份mapping摘要固定到`tools/compat/preserved-artifacts.json`。原SDK模型另存`.toolchain/diagnostics/legacy-android.jar`，SHA256 e16377c1927f55d5ce13bc341cd7b909f83313d6f399bbe77a880334824143c9；旧产物未改。
- 实际解码0.3.0/0.4.0 manifest、mapping及0.4.0全DEX，核对Startup/WorkManager/Room生成实现、Application/Activity/ViewModel入口。ViewModel的public Application构造确实存在，未增加重复keep。现有守卫只核验android.app下3个桩；全DEX另有4个R8高API桩，后续一并核查其形状/路径，不把它们的存在归为故障。
- 发现混合SDK缺少API34的java.lang.ClassValue。`tools/test_r8_library_model.py --legacy-jar .toolchain/diagnostics/legacy-android.jar`实际运行5组R8 8.7.18/classfile/JDK对照：官方库通过；只删ClassValue、旧库、删除ClassValue但关闭optimization或obfuscation均按预期抛AbstractMethodError，字节码确认computeValue覆盖被删。SDK守卫拒绝两种坏库。日志`.orchestration/i06/library-probe.log`及library-probe子目录；不是ART/手机验证。
- 此缺陷不能直接认定为用户崩溃根因：旧两APK的ClassValue缓存及引用没有进入最终DEX，未发现这条启动调用路径。修正库模型仍有必要，继续整包对照与其他启动检查。
- 已从腾讯公开AndroidSDK镜像取得官方platform-34-ext7_r03.zip，63180081 bytes，SHA1与repository2-1.xml的1f2e9478d6a7601425ceaa553311dc43191f103d一致，SHA256 16fdb74c55e59ae3ef52def135aec713508467bd56d7dabcd8c9be31fa8b20f3。Google直连SSL超时、GitHub jar下载超时，未使用不完整下载。平台完整解压在本项目，ARM原生工具沿用。
- 提取R8实际输入时，dumpinputtofile按其行为写出zip并故意使minify失败（sdk34-only-build.log），不算构建通过。一次过早启动的重跑在配置阶段终止以恢复串行；随后等待原进程退出，再用sdk34-only-build-final.log单独重跑。当前整包SDK单变量对照仍在运行；下一步完成工具链修复、优化后合成启动数据回归及0.4.1最终双包。


### I06-2 官方SDK、保守R8候选与启动数据回归
- 仅更换SDK、保持0.4.0业务代码与全部R8开关的对照构建成功（sdk34-only-build-final.log，3m44s）。仍有4148个DEX类；逐类反汇编仅StudyRepository导图集合调用及Compose反射辅助方法的寄存器/常量布局变化，启动链未出现可解释故障的修正。因而不把SDK修正冒称用户崩溃根因。
- bootstrap_arm.py移除混合桩构造，安装完整、固定摘要的官方platform34；build.sh检查真实ClassValue回调签名与公开SDK模型，Gradle preBuild也拒绝旧模型。沿用ARM工具、同一签名。实际重新执行bootstrap成功，4个下载摘要均核验；旧工具链诊断样本未删。
- 0.4.1/code6 optimized保留代码与资源裁剪，明确添加-dontoptimize/-dontobfuscate作为保守规避；未增加keep、关闭业务、吞启动异常或清库。必要DEX转换/脱糖仍由AGP执行。debug默认，optimized未获设备闭环，暂停推荐。schema4/provider ID/KeyVault/提示词与全部原业务代码保持（仅设置页版本文字更新）。
- 新增3个合成启动场景与startupProbeJar：空库、schema3→4/provider原样保留、未完成/长请求/取消任务经过序列化恢复。原189测试未改，最终core:test --rerun实际192 tests / 0 failures/errors/skipped。
- 失败记录保留：startup-core-tests.log为Gradle脚本java名称遮蔽，改显式ZipFile导入；startup-core-tests-rerun.log为测试投影函数名写错，改真实update；startup-core-tests-final.log为合成provider非UUID被既有Validation拒绝，修正夹具ID而未放宽验证。最终统一构建final-build.log成功（8m45s）：192测试、startupProbeJar、双assemble及双Lint；debug 0错误/9依赖提示，optimized 0错误/1 profileable API29提示。
- test_optimized_core.py将真实core及生产依赖经R8 classfile处理，官方完整优化/官方保守/旧模型完整优化各两种ClassValue可见性、每次3场景均通过（6次执行×3场景）。Build存在与ClassValue缺失由隔离ClassLoader模拟，不是ART/Android框架/Room/KeyVault运行。首次CF编译缺JVM invokedynamic bootstrap契约，修复为只在测试库加入JDK17的真实LambdaMetafactory/StringConcatFactory/StringConcatException；没有给App SDK加桩或加dontwarn掩盖问题。失败与重跑日志分别optimized-core-probe.log、optimized-core-probe-rerun.log。
- 库模型探针早期用默认JDK21，现以同一javac/java JDK17重跑5例成功（library-probe-jdk17.log），旧库及单类缺失均按预期AbstractMethodError，官方库通过。
- APK静态检查扩大到全部android命名空间，精确列举support兼容类，7个高API桩全部做形状/字节码/mapping核验（35项负向，保留原15项）；新增14个精确启动入口检查及20项反向守卫均通过。此时保守optimized 8574个类/3428044 bytes，debug27113类/18489426 bytes；尚待提交后最终打包摘要。
- 三项原架构守卫、源码隐私、10份历史APK/mapping固定摘要及bash语法检查通过。新增可复现只读APK对照脚本、固定历史摘要/签名检查和版本化完整R8报告/构建来源记录。下一步只完成最终提交后打包、报告与交付；设备启动根因仍未确认，不进入第七轮。


### I06-2b 交付守卫的debug回调可见性修正
- 实现提交f36aa6a之后、重新bootstrap之后，release-final.log再次执行完整命令，192测试与双包/双Lint全部通过（56s）。
- 对0.3.0 debug和最终debug运行新增入口检查时，发现检查器误要求Activity.onCreate为public；Kotlin正常保留父类protected，R8则可能拓宽。package-debug.log因此真实失败，尚未完成该次打包。它是新守卫误报，不是App崩溃根因。
- 只对MainActivity.onCreate接受框架合法的protected/public，构造器和其他public入口仍严格要求公开；继续拒绝private/static/abstract/无代码方法。增加MainActivity的5项负向测试，总25项（两变体都实际通过），旧0.3.0 debug精确14入口通过。没有改应用生命周期可见性或放宽未知入口。
- 后续只重建提交来源元数据及重新打包；核心业务和测试源码未变化，192项最终核心回归结果有效。所有失败日志保留，下一步交付文档补齐最终摘要。


### I06-3 最终交付与停止边界
- 代码/工具最终提交272196f。release-provenance.log只更新APK的提交来源元数据，双assemble成功（34s）；最终核心源码已在release-final.log真实重跑192项并双构建/双Lint通过，之后没有改核心代码。
- tools/package_debug.sh --existing及tools/package_optimized.sh --existing最终均成功（package-debug-final.log、package-optimized-final.log）。debug 18,489,426 bytes，SHA256 d31b1bb3087f3eb3d56fdfe818e1cf7e6286b664c32dfc353f3576740489f293；保守optimized 3,428,044 bytes，SHA256 0a4511cd977b084c4f6561af47491d888e005a3fe27a3b00c561b13391575bb5。
- 两包与所有旧包同证书SHA256 d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae。14入口、7桩/35反向、25入口反向、资源/zipalign/签名/三项架构/隐私检查通过。原dist38个文件摘要逐一不变，8份旧APK/2份mapping固定清单通过。未打印凭证。
- dist/0.4.1保存APK、校验/签名、完整R8报告、构建来源与入口审计、安装说明/本轮报告及optimized暂停推荐标记；新旧产物和日志不入Git。README、BUILD、INSTALL、ARCHITECTURE和ITERATION_06_REPORT明确仅发现并修复库模型缺陷；SDK单变量对照没有证明启动修复，保守R8是规避，原设备根因仍未确认。
- 未做Android/ART/设备冷启动、Room/KeyVault覆盖、WorkManager系统恢复、帧率或真实模型验收。普通debug继续默认，optimized暂停推荐。最终文档提交后退出本进程，不进入第七轮，不启动新Codex，不push。宿主从最终交付提交核验并决定后续串行接续，不能把候选包视为原故障已闭环。

## 第七轮阶段一：方法实体、回放模型与原生接线（进行中）

从接续提交1d98725 / feat/method-mastery-curves开始，未启动子代理/递归Codex，保留普通debug默认与optimized暂停推荐。新增显式目录类型、20个可编辑策略、具体方法关联、实际尝试/修订和版本化工程估计；schema5/备份记录、核对受限补丁、原生目录/曲线/记录入口已实现。算法与边界见METHOD_MASTERY.md。

已运行 `tools/build.sh :core:test --rerun`（domain-test-1.log）：204项，其中12项新模型测试通过，9项旧测试因schema版本/种子目录扩展而失败。只更新当前schema断言、未来拒绝版本及按原ID查卡片的定位，没有删除旧断言。

随后 `:core:test --rerun :app:compileDebugKotlin`（domain-ui-2.log）：核心204项通过；Android编译发现首页在Lazy构造中读取CompositionLocal及跨模块可空智能转换，已改为组合上下文读取/显式空值处理。双协议/备份/SQLite/500方法合成性能回归已补，正在重跑。未做真机、模型质量或原崩溃验收。

阶段一最终验证：`tools/build.sh :core:test --rerun :app:compileDebugKotlin` 在 `.orchestration/i07/phase1-final.log` 成功（2m17s），**220项/0失败/0错误/0跳过**。保留原192项，新增28项涵盖数值、完整纵向、目录/拆并、输入失效、双HTTP协议、备份/SQLite与性能。此前213项成功的日志domain-ui-3.log记录5000题/500方法/10000尝试：构建+回放51ms，100次消息变化5ms/0重建，时间投影43ms（仅宿主JVM）。

四项后台/收录/核对/方法架构守卫与源码隐私扫描通过。原收录检查改为追踪Worker→AnalysisPipeline.requestText→ImageInputs.fullText的完整调用链，并验证词表/预算，原裁剪完整性断言保留。严格父级/别名/拆并环、同次修订与新增尝试失效回归通过。Room5 schema导出及Android Kotlin编译完成，尚未运行双变体打包/Lint与R8机制回归，下一阶段执行版本0.5.0/code7交付检查；设备/ART仍未验。

## 第七轮阶段二：独立版本与兼容打包准备

功能提交c5881eb之后设置0.5.0/versionCode7，提示词版本2026-11-v5；两种打包脚本仅写dist/0.5.0，新增方法序列化器和架构接线检查。历史固定清单仅追加第六轮两份APK/mapping的实读摘要，原条目没有修改。官方SDK34守卫、现有产物保全、方法架构/源码隐私检查与shell语法检查通过。未修改proguard-rules.pro，-dontoptimize/-dontobfuscate及暂停推荐门槛保留。

本阶段尚未声称已构建0.5.0；接下来在已提交版本源码上运行220项核心回归、性能夹具、启动探针、双assemble/双Lint与R8机制验证，随后才归档实际APK/摘要。

## 第七轮阶段三：方法名称、检索与合并身份回归

第一轮完整命令在release-build.log成功（8m24s）：220项、原合成备份夹具、startupProbeJar、双assemble/双Lint；debug 0错误/9条原依赖提示，optimized 0错误/1条原profileable属性提示。此为中间构建，尚未归档成最终交付。

交付审查补齐：规范ID自动转可读方法名、重命名保留人工/AI标签来源；手动方法关联进入本地检索和按方法/父目录的复习筛选；改归属同步新方法导航；合并旧ID/别名持续解析到唯一目标。交叉目录环/深度检测复用已检查结果，保留旧版有效深链，避免多入口重复遍历。核对历史使用中文方法名与表现标签。

navigation-fix.log的223项/Android编译通过；navigation-identity-final.log新增合并别名后出现1项失败（拆分合成子方法误继承相同别名），修正夹具按真实UI清空子别名，并新增合并后编辑/旧ID解析/稠密交叉目录回归。navigation-ready.log再次 **225项/0失败/0错误/0跳过，Android Kotlin编译通过（2m50s）**，原192项保留，新增33项。最后的核对历史文字呈现调整将在最终全量构建再编译；尚未把中间APK当交付。下一步仅最终双包、双Lint、原兼容守卫与产物核对。


## 第七轮阶段四：原会话恢复、最终验证与0.5.0交付完成

- 原宿主关机等中断后exit143；按用户“恢复”指令接续本原会话，HEAD仍为fbca7c6，六份文档修改和报告草稿均保留。恢复时没有残留Gradle/Java/Kotlin；未新开Codex/子代理或第三功能轮。续跑命令日志均为`.orchestration/i07/resume1-*`，原日志未覆盖。
- 实读final-build.log为BUILD SUCCESSFUL in1h43m28s：`:core:test --rerun :core:performanceFixture :core:startupProbeJar :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized`完成。225tests/0failures/0errors/0skipped，原192项名称全部保留；debug Lint0/9、optimized0/1（错误/警告），不屏蔽原提示。宿主生命周期总时长不当作持续编码时间。
- 本轮library-probe.log在中断前已经完成5组R8/JVM库契约对照及SDK拒绝回归，本次未重做。恢复后真正执行`test_optimized_core.py --legacy-jar .toolchain/diagnostics/legacy-android.jar --output .orchestration/i07/resume1-core-probe`，官方完整优化/官方保守/旧模型完整优化各两种ClassValue可见性，6次×3场景全通过；不是第六轮旧结果，也不是ART/Room运行。
- 构建来源审查：源码/测试/工具没有未提交变动，与fbca7c6一致，optimized内VCS也相同；因此保留有效的最终构建/测试结果，不重复全量构建。首次原字节与Git对象比较因gradlew.bat的CRLF/LF差异停止；`.gitattributes`明确声明*.bat eol=crlf，只按该规则归一后重验通过。没有修改或忽略其他源码差异。resume1-source-audit.json记录真实字节摘要a89eeeeb94fdc0f3d95b768c321d6caf398ae3793657e570b1daa2e2e532a42b。
- 恢复后官方SDK、四项架构、源码隐私和打包shell语法检查通过。`tools/package_debug.sh --existing`及`tools/package_optimized.sh --existing`在resume1-package-debug/optimized.log均成功；同签名/zipalign/版本/资源/方法序列化器/隐私检查通过。每包14启动入口、optimized35项APK负向与两包各25项启动负向守卫通过。
- 最终dist/0.5.0：debug19,260,088bytes，SHA256087ef0d8c0d0fe8a7af728a8161b1c7bf48547bd10efa5e3bc393f64d4bac007；optimized3,514,860bytes，SHA256cafea4fee21f72db510dcff8b39ea815f114199df12644c4e37122d31aac2372。证书d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae与全部旧包一致。13份固定历史APK/mapping及原58个dist文件逐一核对未变；最终包字节/12提示词/构建来源审计通过。
- 最终合成性能：5000题/500方法/10000尝试，构建回放94ms，100次消息变化2ms/0重建，时间投影34ms；旧5000题索引654ms/100次消息0重建。仅宿主JVM数据，不是手机fps、真实学习模型校准或数学正确性保证。
- README/ARCHITECTURE/BUILD/DIALOGUE_AND_SCHEMA/PROMPTS_AND_MEMORY/INSTALL/METHOD_MASTERY与ITERATION_07_REPORT反映0.5.0行为、参数与局限，交付报告填写真实产物/测试及恢复经过。dist保存摘要/签名/入口审计/完整R8报告/构建来源/安装与算法说明/本轮报告/暂停推荐标记；产物和日志不入Git。
- 没有Android设备/ART/instrumentation、Room/Keystore覆盖升级、UI大字暗色触控/前后台恢复、手机帧率或真实高成本模型/学习校准验证。普通debug默认；optimized保留-dontoptimize/-dontobfuscate、仅诊断且暂停推荐，原设备启动故障仍未确认解决。完成文档提交后结束第二进程，等待宿主核验，不push、不安装、不继续第三阶段。

## 2026-11-20 · 第八轮阶段0：基线核验

- 实际执行 `git status --short`、`git branch --show-current`、`git rev-parse HEAD`；工作区干净，分支与171d6e0基线一致。已创建 `feat/ai-knowledge-hierarchy`，未改动旧分支。
- 已阅读 AGENTS、需求/验收、上一轮报告、方法模型、进度和 ACTIVE_TASK；本轮输入优先于历史 CODEX_TASK。
- 定位两套运行时播种及自动整理/Worker/Repository/RecordCodec/Compose路径；初步设计统一事务与持久提案，尚未声称功能完成或测试通过。
- 下一步：去播种、schema6领域与图约束，保留旧数据与证据；再接入两个真实入口。

## 2026-11-20 · 第八轮阶段1：空库、结构引擎与原生入口

- 删除两套运行时 seeds、按旧名补全固定路径和强制 unclassified 父节点；真实旧标签只生成必要的独立概念/候选。schema1..5升至6，已有节点/UUID/内容/证据全部保留。旧预置仅保留55份只读SHA256指纹（包含旧概念两种父级状态），用于显式清理预览，不可创建节点。
- 添加METHOD_GROUP、归档、节点revision、全局目录revision、类型化有界提案/历史。新增、移动、内容更新、交叉入口、合并、归档、恢复、资料关联共用当前库原子规划；批内ID由程序分配。模型无用户确认、尝试/分数/H写权限。清晰新增可遵循已有收录授权；既有改变/不确定父级/模糊候选须确认。
- 接入独立KNOWLEDGE持久任务、WorkManager Worker、双协议通用请求适配；自动分析复用结构引擎。知识页/单题入口、资料和子树选择、提案逐项前后/来源/影响、接受/拒绝/修订/历史、归档恢复、真正子方法均已接入Compose。Room6和RecordCodec/备份记录新状态。
- 父方法转组后不评分，原尝试及修订时间保留；子方法无证据。结构确认不会确认错因；新的具体AI错因只有用户明确确认后才产生学习事件。
- 实跑 `.orchestration/i08/integration-2.log`：`tools/build.sh :core:test :app:compileDebugKotlin`，BUILD SUCCESSFUL（2m42s），233tests/0failures/0errors/0skipped。基线225项测试名称全部保留；审计original-test-preservation.json缺失0。
- 保留中间失败：core-compile-1为枚举/RecordCodec注册错误；core-tests-1为测试字符串插值错误；core-tests-2为233项/19失败，修复结构独立确认及旧夹具假设；integration-1为Long指纹版本比较错误。没有隐藏或跳过suite。
- 旧断言调整：schema6/未来版本7；旧方法测试明确使用测试专属目录夹具；别名只在夹具显式声明；根方法现在合法；未知候选须确认；既有错因历史测试显式确认合成分析，保留原去重/撤销/引用安全断言。新的纯收录不造证据断言保持。
- 下一步：新增双协议HTTP/来源时序/清理保护/性能与SQLite回归（新写的KnowledgeSafetyTest/KnowledgeHttpTest尚未执行）；完整debug/Lint/APK守卫未运行，无设备验收。

## 第八轮阶段2 · 原线程恢复、权限与持久化硬化

- 用户明确恢复宿主exit143中断的同一线程；HEAD55181e6，19修改/8未跟踪文件全保留。核对无残留构建进程后新开可等待session，日志resume1-*；未覆盖preflight备份、旧日志或宿主生命周期文件。
- 新增真实双协议MockWebServer测试，使用Worker相同KnowledgeRequests/AnalysisPipeline请求与TaskResults结果路径；包含空库→提案持久化→确认→后续修订，以及自动清晰新增和危险结构待确认。没有真实App模型/私人数据。
- 补齐图/角色/证据、schema1..6空库/旧预置保护、备份/RecordCodec、宿主SQLite事务回滚/重开、5001节点树索引、角色转换与关联墓碑回归。父组停止评分，子方法不复制分数/H/次数；归档不能被旧核对或备份复活。
- 当前库时序防护：清理确认排除自身提案后重查所有引用；取消/撤销授权在同一次Repository协调中失效提案；有效事件关联先更新再捕获任务revision；移动同时校验后代深度；合并冲突关联拒绝。自动整理标签须已由同批结构建立/关联，不能绕过引擎隐式造目录。
- UI增加有界邻接索引/分页、归档历史、失败/取消任务使用当前资料重新提出要求，手动方法合并转统一影响预览；现有裁剪/草稿/后台/局部核对权限保留。
- resume1-regression-1.log：`tools/build.sh :core:test :app:compileDebugKotlin`成功，266项/0失败/0错误/0跳过。resume1-regression-2.log：272项/1失败，为HTTP夹具缺显式LINK而被新守卫拒绝；补齐LINK、保留原安全断言。resume1-regression-3.log成功（1m18s），**272项/0失败/0错误/0跳过**；Android Kotlin已是本轮成功编译结果，Gradle标为UP-TO-DATE。
- resume1-original-test-preservation.json确认基线225名称全部仍执行，缺失0。未删suite/skip/放宽权限断言。hierarchy-regression-4在上次中断时没有最终结果，未当通过。
- resume1-architecture-1.log：官方SDK检查、后台/收录/核对/方法/结构五项静态守卫、源码隐私扫描、打包shell语法全部通过；静态检查不替代运行。
- 版本/脚本改为0.6.0/code8，schema6、13提示词和新序列化器检查；打包拒绝覆盖不同字节的同版APK，debug构建来源记录不拷贝旧optimized mapping。README/需求/验收/架构/安装/方法/提示词/协议已更新，最终报告待实际产物补齐。
- 尚未完整assembleDebug/Lint或APK/签名/负向/81历史文件最终校验，没有设备/ART/真实模型质量验收；下一阶段执行正式构建和交付。本轮不构建optimized、不改保守flags。

## 第八轮阶段3 · 最终构建源码准备

- 272项回归通过的阶段2已提交7a910d7。交付前补两处UI边界：合并/改归属的原节点详情也查历史before中的尝试；预览名称索引移至后台，手工编辑既有节点显示名称/角色/父级及直接关联影响的确认，并校验编辑前revision。
- 这些UI改动不改变算法/协议；未另写镜像UI测试。静态/语法检查和git diff --check先行，随后在本阶段源码commit上运行完整core/性能/debug/Lint。完整APK尚未归档，未声称设备通过。

## 第八轮阶段4 · 完整构建后补齐保守清理边界

- 9c0252b上的resume1-final-build.log实际成功（4m42s）：完整272项core回归、performanceFixture、startupProbeJar、assembleDebug和lintDebug。此包尚未归档；不是最终交付源码。
- 审查发现旧清理扫描只匹配完整JSON字符串，名称嵌在自由文本中或用户自建节点正文中时可能漏掉使用痕迹。改为匹配转义后的名称片段，并把非原样预置的节点正文纳入扫描；仍排除纯种子自身定义和当前清理提案。新增合成笔记/自建节点引用保护测试，保持无引用纯旧预置可确认清理的既有测试。
- 本修正的测试将在下一条完整构建命令实际执行；没有把此前272项当作包含新测试的结果。官方SDK/五项架构/源码隐私和81历史文件检查此前全部通过；本轮不改R8/签名/其他项目。

## 第八轮阶段5 · 预览路径最后校正

- 8f2ecd8上的resume1-final-build-2.log成功（4m59s）：273项/0失败/0错误/0跳过，完整性能夹具、debug与Lint完成；Lint无错误，保留9条原依赖版本提示。无引用旧预置可清理及新的自由文本/节点正文保护同时通过。
- 最后校正纯UI前后路径：同批父级改名时，旧路径从before节点名查找，新路径从after查找，两个名称索引均在后台建立。避免预览旧路径误带新父名；不改领域算法或协议。此UI变更将在最终源码上再次编译，并重跑完整core/debug/Lint；尚未归档交付包。

## 第八轮阶段6 · 稳定ID关联最终回归

- 40d7a8c上的resume1-final-build-3.log成功（3m57s）：273项、性能夹具、debug/Lint；仅报告草稿未提交，未归档APK。
- 审查真实自动完成路径发现：旧库不同角色共享名称时，明确按ID的LINK在后续标签sync可能被歧义匹配丢掉；已改为保留已有ID关联，仍不从歧义词猜新身份。不同角色新节点共用名称须用户核对，不能借新增自动确认旧候选。角色转换后的人工移除墓碑也跨后续无关标签编辑保留。
- 新增两项真正TaskResults.finish→TaskQueue.reconcile回归，并增强角色转换墓碑测试；预期总275项，尚待下一条完整构建实际验证。无模糊强合并、无新增尝试/事件，原歧义且无链接时保持空关联的断言保留。此修正完成后只做最终验收与归档。

阶段6编译更正：resume1-final-build-4.log在core编译失败（46s），新增名称歧义检查少一个lambda闭括号，导致后续函数被误解析；未执行275项测试，未生成最终包。已把判断拆为具名变量和多行lambda，下一条命令完整重跑；失败日志保留。

## 第八轮最终交付完成

- 最终构建源码b7a11f7189ee081c0bfeb06cbb1842316502d130；实际源码SHA256 3b6a241d977f394d25bd23dcbcff1ec35fea0cd2357ba84914c429803d3b1b13。resume1-final-build-5.log完整命令成功（5m2s）：35 suites / **275 tests / 0 failures / 0 errors / 0 skipped**、performanceFixture/startupProbeJar、assembleDebug/lintDebug。原225项全保留，新增50，审计resume1-final-test-source-audit.json；Lint0错误/9条原依赖提示。
- 最终合成性能：5001节点构建72ms/100消息0重建/分页搜索20ms；5000题/500方法/10000尝试构建回放22ms、100消息1ms/0重建、时间投影9ms；原5000题索引110ms/消息0重建。只为宿主JVM，未导入手机。
- tools/package_debug.sh --existing在resume1-package-debug.log成功：0.6.0/code8、13提示词、27606个DEX定义、14启动入口、zipalign/apksigner、五项架构、源码/APK隐私及所有旧APK证书均通过。另跑25项启动负向、9项结构资源/序列化器负向通过；13份固定APK/mapping及原81历史文件全部未变。
- APK dist/0.6.0/MathStudyApp-0.6.0-debug.apk，20,068,525bytes，SHA256 c9982113e4e6291c50c88f3015f5a27d832329a783cbe64bb8a92cd532d0457d。证书SHA256 d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae，与原签名一致。最终APK与assemble输出及13提示词源码逐字节一致，见resume1-final-artifact-audit.json。
- build-info在最终源码HEAD处生成，保留精确源码commit/hash、SDK摘要与ARM兼容工具说明；最终文档commit另写delivery-commit.txt。新目录附摘要/签名/审计/Lint/安装/协议/方法说明/报告，全部历史产物保留。本轮未构建optimized、不改保守flags，不宣称原设备闪退已解决。
- README/需求/验收/架构/构建/安装/进度/方法/提示词/核对/ITERATION_08/协议与最终报告已更新。没有Android ART/设备/模拟器/instrumentation、Room/Keystore覆盖升级/触控/帧率、真实模型质量/学习校准或服务端6000秒/524288能力验收。
- 没有push、递归Codex、子代理、其他项目改动、私有资料/密钥复制、自动安装或发布。交付文档提交后结束本轮，工作区只保留说明过的忽略产物/工具链/日志。

## 2026-11-21 · 单独授权：0.6.0 保守优化候选1

- 从clean `0e5b981b5fbfb55e5c05a4a98d96db4e7781d0f1` 创建本地 `build/0.6.0-optimized-candidate1`，没有业务/版本/schema/构建脚本或守卫变更。191个版本化构建输入聚合SHA256仍为 `3b6a241d977f394d25bd23dcbcff1ec35fea0cd2357ba84914c429803d3b1b13`，与普通包源码b7a11f7相同。官方SDK34摘要、原签名和保守flags保持。
- 实跑 `tools/build.sh :core:test --rerun :core:startupProbeJar :app:assembleOptimized :app:lintOptimized`，`.orchestration/i09/candidate1-build.log`：5m40s成功，minify/shrink/package实际执行；35 suites/275 tests/0 failures/errors/skips；Lint0错误、1条profileable shell从API29生效的提示。不是原0.5.0/code7缓存。
- 新APK3,604,998bytes，SHA256 `d46a2b44cb366a67c57abfad2330bb0bb61c6d81fc62121fb1355c1d327eb736`，比普通包20,068,525bytes减少82.04%。APK版本0.6.0/code8、Git revision0e5b981、min26/target34、Room6、非debuggable/profileable通过；与本次构建输出字节相同。
- aapt/inspect、zipalign、双包独立apksigner比较、14启动入口、25/35/9负向守卫、13提示词/离线资源逐字节比较、原保留/5项架构/隐私检查全部通过。有效R8配置、seeds/usage/resources及DEX marker与mapping ID6436a29匹配；五份报告gzip归档。证书仍为 `d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae`。
- 实跑 `python3 tools/test_optimized_core.py --output .orchestration/i09/optimized-core-probe`：官方库模型full/compat × 有/无ClassValue四组，每组3项合成空库/迁移/恢复场景全部通过。仅当前core的R8/JVM回归，不是Android设备或真实Room/Keystore验证。
- 唯一新交付 `dist/0.6.0-optimized-candidate1/`，附安装/普通版回退说明、摘要/签名/版本/源码/build-info/测试/完整R8审计。没有运行会覆写旧目录的打包器；原97个文件SHA256最终全部通过，第八轮“未构建optimized”历史与原普通debug交付未改动。交付报告 `docs/OPTIMIZED_0_6_0_CANDIDATE_1.md`，文档提交另记候选目录delivery-commit.txt。
- 无业务开发、真机/ART/模拟器/真实模型/私有库操作；此前loader/R8模型缺陷修正不等于原闪退根因已定位。本候选只供先本地完整备份后的自愿同版覆盖冷启动/原库与知识页复测；拒绝覆盖时不卸载、不清数据。完成归档、Git文档提交与末尾复核后结束本次打包；不启动功能或设备调查阶段。
# 第十一轮 · 0.7.0

- 切片 1：`git status --porcelain` 为空，HEAD 与交接 base 均为 `556ede8a290831a1db0750639bcfab7a6e10d449`；`sha256sum -c` 验过独立方案与 preserved-dist 清单。新分支 `refactor/study-flow`。两种打包脚本均从 inspect_apk 的版本派生目录，不改历史 APK。已定位 Compose/VM → StudyRepository → TaskQueue/StudyWorker → AnalysisPipeline/ReviewApply/KnowledgeChanges 生产入口。本步未构建。下一步是回执、恢复和共享投影。
- 切片 2：新增 schema7 回执、原/有效图保活、校验、旧记录兼容与共享投影；Room 物理表不变。JDK17 `:core:test --tests '*IntakeReceiptTest' --offline` 两项通过（`impl-02-test.log`）。旧版没有提交时摘要，不把写回后摘要猜作收录身份，旧资料保留原 ID。下一步：正文事务。
- 切片 3：稳定目标正文可原子批存、跳过，保存返回真实 ID。`impl-03-test.log` 定向 23 项，新增两项通过；旧核对测试 4 项用非正文隐式建子题，被新保护正确拒绝。将其前置改为显式保存正文，保留全部证据断言，待全量复跑。后续接入同一响应的目录事务。
- 切片 4：完成收录是唯一自动建任务事件；当次有效响应落盘，正文命令与有界目录批分别判定。合成环回 HTTP 验证两题两请求、单页一次、先收正文/先同意或拒绝目录、过期拒写、无配置/离线和送达不明。JDK17 `tools/build.sh --offline :core:test`：40 类 290 项，零失败/错误/跳过（`impl-04-flow.log`）；含上一片 4 个旧证据用例。尚未完成 UI/设备验证。
- 切片 5：`StudyNavState` 驱动根抽屉、详情栈、通知与收录保护；系统选图回调绑定会话和持久一次性标识。后退只退草稿，空白取消不留卡。`impl-05-nav.log` 中 `:core:test --tests '*StudyNavTest'` 3 项通过（导航/导入状态机，不是真机）。下一步验收日常页面接线。
- 切片 6：首页、题库、详情、回执、知识、进度接同一投影；题库筛选及滚动锚点纳入可序列化的实际导航。普通收录没有通用 AI 目录按钮；来源可双向查，部分结果能原路重开，手动调整/已有建议修订仍在。历史节点只读，可明确预览恢复。收录正文置信与学习判断解耦。补了 SQLite 故障注入/并发、ZIP 附件与恢复排除、目录安全等待不催批准、导航恢复。四条学生路径、点击数口径与兼容取舍见 `ITERATION_11_FLOW.md`。
- 切片 6 验证：`JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64 tools/build.sh --offline :app:compileDebugKotlin :core:test`，`impl-06-location.log` 成功；JUnit XML 实计 42 类、302 项、0 失败/错误/跳过。中间 `impl-06-body-confidence.log` 曾因一个 JUnit 测试方法返回非 void 而失败，已修正并全量复跑。五个 `check_*_architecture.py` 及源码隐私扫描通过；360dp、1.5 倍字体、浅/深/少动效预览已编译，不是渲染或手机点测。末尾移除一个编译器指出的恒真判断，待下一片完整构建复验。
- 切片 7（构建输入）：更新中文安装说明、README、验收入口及普通 APK 守卫；新守卫拒绝无收录/导航序列化器、缺提示词或混入合成服务/fixture 的包，旧负例保留。`impl-07-prepackage.log`：五项架构接线、源码隐私、宿主 189 项旧交付及交接原件摘要通过。下一步用本次干净提交实跑指定 assemble/test/lint，取得 APK 后再记录签名、体积、摘要和限制。不将预检写成已交付。
- 交付核验：干净源码 `9a17accbd6ee79332aadda3da336aebf5b860869`，指定 `tools/build.sh :core:test --rerun :app:assembleDebug :app:lintDebug` 实跑 4 分 11 秒成功。42 类、302 项、0 失败/错误/跳过；基线 282 项逐名在场。Lint 0 错误、10 警告。`tools/package_debug.sh --existing` 与独立复算通过，普通包 18,919,101 字节，SHA-256 `b661c9fde1f17a1a3628e71fa78375b476e41a2207bf6efb72fa0f435a6488b6`；签名延续、对齐、资源/启动负例、隐私及 189 项旧交付摘要通过。
- APK 后另做独立环回验收，不改构建输入：`tools/build.sh --offline -I docs/verification/intake.init.gradle :core:intakeVerification` 成功（`impl-07-loopback.log`）；单独 2 项，0 失败/错误/跳过。两道不同的 QUESTION 累计请求 1→2，返回/导航恢复后仍为 2；第一道实际只传 12×12 派生图而非 24×12 原图。301 秒预算的请求在假服务收到后断开，重开及再次领取仍为 1，明确重试后为 2。与常规 302 项的 XML 分开保存。下一步只归档验收文档与限制。
- 收尾：实测结果和限制归档到 `ITERATION_11_REPORT.md`，区分 302 项常规测试与 2 项包外环回补测。此文档提交不改变 0.7.0 的源码与 APK。没有构建小包、未连接用户设备或真实模型；下一步如需设备验收，请先备份并核签后自愿覆盖安装。

## 迭代 12 · 03 方法表现

- 输入与授权：仅扩展收录时的一次整理响应。可评分方法来自当次目录白名单，观察逐行限额，坏行不阻断正文。单独的学习授权、派发代次和写入检查点防止关闭后迟到的观察落盘，结构化半包不写入会话。
- 离线运行 `:core:test --tests '*I12AutoMethodPerformanceTest' :app:compileDebugKotlin` 成功，首批 3 项覆盖两种协议各一次本地 HTTP、无效输入和授权撤回。尚未验证观察入账、回放与设备；下一步接到实际作答来源。
- 来源与回放：保存题目时自动核对作答、题号、引用、版本、作者与具体方法；方法候选不计入。只有帮助明确的成功或方法卡点按半权参与，未知／看解答／仅算错均不改分，保留原出分门槛、作答时刻和滚动去重。新增可选来源、稳定身份与恢复前校验，旧人工记录继续使用原权重。
- 离线运行 03、01、02 与 `MethodMasteryTest` 四套核心回归及 `:app:compileDebugKotlin`，39/39 通过。已验证实际入账、文本负例、零追加请求及重开；下一步核验多题图、重裁、人工处置与隐私界面。未做设备验收。
- 方法页分开显示可用关联与真实作答。可核对引文、逐行纠正／否定、另记新作答；本地方法核对不会创建题目分析或发请求。多题重排沿用原题身份，教师纠正撤出回放，人工优先和排除随备份保留。
- 首次全量运行发现未派发的旧请求在关闭记忆后仍持有租约；已收紧为仅容许派发过的回应脱敏保存，未修改旧安全断言。修复后 `:core:test` 定向运行 `I12AutoMethodPerformanceTest`、`TaskQueueTest`、`MethodStorageDialogueTest`，32/32 通过（本项 16 项），`:app:compileDebugKotlin` 通过。下一步全量复跑与交接。
- 收尾：学生可在同次学习记录中明示用过提示；撤回后重新按原文判断，不从「没点提示」推断独立。补录与重新作答分开，按行保护人工接管，保留学生原稿。用合成记录验过旧回放版本迁移，不从旧档补造观察。
- 最终离线运行 `:core:test :app:compileDebugKotlin :app:testDebugUnitTest`：45 套、343 项核心测试全部通过（本项 19 项；零失败／错误／跳过），Android Debug Kotlin 编译成功；应用单测任务为 `NO-SOURCE`。运行 `tools/check_{background,capture,dialogue,knowledge,mastery}_architecture.py` 五项架构检查以及 `tools/check_privacy.py`，均通过。
- 验收与限制见 `docs/iteration12/03-mastery.md`。未做真机、ART、触控、实拍或真实模型验收；未打包、创建标签、推送或发布。下一步由宿主独立验收并快进同步，本项不启动 04 或 09。

## 迭代 12 · 04 逐项核对与关联

- 分开保存请求范围与落定决定；旧回执不补造结果。同一操作标识只接受原修订号与范围。离线运行 `:core:test --tests '*I12AutoMethodPerformanceTest' --tests '*ReviewValidationTest'`：首次发现旧断言将重复标签当作无效；改为按集合核对，仍拒绝超限、空名称、跨类型和伪造引用，复跑通过。同次方法的原结果重放保留，另断言其他修订号被拒。下一步接入真实关联裁决、按钮和持久回执。
- 核心执行：先验证收录、裁剪与修订，再在同一候选快照保存普通字段、按活动节点集合裁决关联；只有完整且低影响的 `LINK` 可以执行。明确否决绑定到原收录和目标题，备份恢复、目录续办不代替用户重选。首次离线全量 343 项中 4 个旧核对场景失败：其前置依赖正文确认暗建知识或空应用建分析。证据用例改为先明确批准合成目录；整次否定用例先核对真实片段。保留原证据数量、撤回、归属和失效断言，待全量复跑。
- 按钮冻结会话、标识、版本和选区；仓库在互斥锁内提交一次，从已持久状态取回回执。界面与历史分别显示原勾选和实际结果，失败不清选择。接线检查 `python3 tools/check_dialogue_architecture.py` 通过；合成 SQLite 重开及六个第 04 项行为测试通过。离线 `:core:test :app:compileDebugKotlin` 复跑成功：349 项，原 343 项逐名仍在。未连接手机；下一步核验独立目录批准及重开时的学习权限边界。
- 收紧续办：保留原批影响签名，全部冲突只存尝试回执；纯关联不重写同集标签，更不会把人工移除、拒绝或归档当作新节点。对预览确有方法观察的合成题，复核和再读资料都不能新增尝试。曾发现过期编辑在 SQLite 解码校验时就被拒，测试改为分别验证读取拒绝和提交命令零写入。离线运行本项、01/02/03、`IntakeFlowTest` 和 `:app:compileDebugKotlin` 通过；随后加入归档/修订身份负例，全量亦通过。最终以收尾的强制复跑结果为准。
- 最终验收：`tools/build.sh --offline :core:test --rerun :app:compileDebugKotlin` 成功。按 XML 逐名核对，46 套、354 项全部通过（原 343 项 + 本项 11 项，零失败、错误或跳过）。合成 12 项一次确认，SQLite 重开可读 10 项正文与片段、1 条知识边；被人工移除的方法仍未写入，回执为 11 项写入、1 项未执行。五项架构检查及源码隐私检查通过。详见 `docs/iteration12/04-links.md`；未做真机、ART/Room 或真实模型验收，未打包或推送。第 04 项止于本地提交，由宿主验收同步。
