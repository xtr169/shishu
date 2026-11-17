# 第四轮交付报告：0.3.0 / versionCode 4

日期：2026-11-17。分支：`feat/scroll-performance-capture`。基线第三轮最终提交4868aea与第四轮规格76148f2。按用户顺序先性能、后收录/裁剪，全程沿用现有tools/build.sh；没有操作手机、真实模型调用、安装、发布、push或递归启动Codex。全部测试资料为合成数据/本地Mock，未读取真实题库。

## 提交与实现顺序

1. `18a3867 fix: virtualize study lists and project indexed library state off the UI thread`：P1性能结构、合成大库与优化构建定义。提交时114项领域测试和Android编译/debug包检查已通过，正在执行的optimized/Lint随后成功，时间线保留在PROGRESS。
2. `9b4fa04 feat: persist capture sessions and submit complete crop-scoped image inputs`：P2/P3完整会话、混合角色、有效裁剪图、schema3、HTTP/像素/迁移回归，154项测试及Android编译通过后提交。
3. 本报告所在交付阶段：0.3.0/code4、旧人工标题迁移及备份外部URI保护、双构建包检查/签名、安装和设计文档。最终提交号可由 `git log -1 --oneline` 核对；构建产物与日志不入Git。

## 用户可见行为与边界

| 要求 | 已实现 | 验证与限制 |
|---|---|---|
| 滚动掉帧成本点 | 题卡读取索引；主线程外中文检索/排序/画像；动态数据逐项Lazy并有稳定key/contentType；消息delta不重建题库索引 | 合成5000题回归；结构已改，未测手机帧率 |
| 公式/缩略图 | 保留原HTML tag去重，纯文本走Compose；WebView复用/测高清理，2400字符分页及原文入口；Coil按显示尺寸异步加载，题卡优先有效裁剪图 | 编译、资源/静态检查；未测WebView设备复用、GC/内存峰值 |
| 原生动效 | 页面淡入/轻滑与展开动画保留，减少动态设置继续生效 | 没有靠关闭全部动画宣称解决掉帧 |
| 收录草稿 | 原图/文字本地保存，OPEN→FINISHING→CLOSED持久业务状态；明确返回/完成才结算，最后异步图与未确认范围阻止提前提交 | 业务事件/恢复/重复结束测试；相机/相册、旋转、锁屏、进程恢复不调用finish，尚无Android生命周期测试 |
| 所有调度入口门控 | enqueue/claim/owns/retry/reconcile、调度器、手动整理、旧ImportJob和工具取资料共同限制未完成草稿 | 不能仅绕过某个按钮而联网；无授权仅保存、无配置/网络安全等待 |
| 默认自动及混合角色 | 一图多片段、角色/作者/题号/归属依据/来源/置信；同题多图顺序联合一次请求；人工更正优先 | Mock可表达混合角色，不等于真实识别准确率已验证；笔色不证明作者 |
| 学习证据 | 只有明确学生WORK分段与逐字引用能成为图片错因候选，仍需预览确认；教师/未知作者不当学生错；多题只给明确归属子题分配错误 | 纯题干不虚构错因、不展示答案，程序校验不是数学正确性保证 |
| 追加完整重分析 | 文字、当前全部图片、人工角色/片段、过程与批注共同输入；不把旧AI填充当原资料；实际修改才升版本 | 旧任务/迟到租约拒绝，旧AI证据退出当前画像；人工历史保留；重试可能仍计费 |
| 正常查看与幂等 | 查看旧题不建会话/不排队；相同保存/相同参数像素重裁/重复完成不增版本 | 未改动编辑结束恢复原任务，长请求中断仍等待手动重试 |
| 拍照/相册裁剪 | 逐张自由矩形、拖角/边、框内移动、缩放平移、旋转、重置、预览、明确整图；取消保留待处理草稿，可从原图重裁 | 真实像素/旋转映射测试，未验实际触控、相机/SAF、多窗口/大字号及高分辨率设备行为 |
| 上传范围 | 独立方向规范化PNG；所有发送图片的识别、辅导、重试共用有效图入口，校验来源/选区/哈希 | 实际本地HTTP请求中验证裁剪像素、没有原图数据；缺派生图明确失败不回退 |
| 文件与备份 | .part→fsync→rename→DB引用，原图不改；引用闭包包含待处理图与历史分析；schema3保存全部新关系 | 失败原子性/备份/宿主SQLite重开通过；Android Room与设备杀进程边界待验 |

旧分析过期会在详情说明，历史原始回应可从任务页查看。草稿中途退出但仍有图待确认时保持待完成状态，重新进入会撤回先前结束意图，需再次完成。空白且没有资料的全新会话结束会移除空条目。

## 兼容、预算与取舍

- 包名cn.shishu.study，code4；原.toolchain/debug.keystore、provider ID、KeyVault别名、已有token/effort/timeout设置保持。Room1→2→3迁移保留records物理表，不清库、不破坏性回退。
- 旧图没有新范围确认，迁移为UNCONFIRMED；再次上传前须裁剪或明确整图。旧标题没有完整来源标记，保守保留，不仅因存在AI分析就授权覆盖。旧结果保留，旧未完成任务遇摘要变化会失效，避免悄悄重发。
- 每批导入1–12张、原图≤25MiB/1亿像素；单次网络≤8张、有效图单张≤12MiB、总量≤16MiB。超限明确停止，没有取前8张或只发新图。当前完整文字输入总预算80000字符，超限不静默截断。
- 预览≤1600边长/150万像素；输出≤4096/800万像素，按2的幂采样，可能比上限更小。Android使用BitmapRegionDecoder、ExifInterface与核心EXIF1–8/旋转映射，异步处理；整数像素映射不逐像素分配对象。PNG去除不必要元数据。需实机核对小字清晰度与峰值内存。
- 同原图不同选区或冲突人工片段的合并明确拒绝，不选择一份而丢弃另一份。旧选区的人工片段保留，但需明确再次核对才用于新范围。
- 备份兼容schema1/2/3，默认不含Key；原图、有效派生图、历史来源和草稿均保存。恢复清空所有外部URI，已有本地原图可继续裁剪，尚未复制的图片需重选；备份不能授权打开外部content/file来源。恢复保留覆盖确认/重配密钥/关闭自动分析/暂停任务；普通APK覆盖不改provider ID。
- 第三轮模型搜索、max原样发送、524288/6000、Agent/Worker推导预算、长阶段手动重试、4MiB正文/32MiB事件/64MiB传输、24000字符存储分块和2400字符阅读分页保持。大输出与取消/证据安全回归继续通过，不承诺524288可见token或锁屏100分钟存活。

## 实际验证记录

| 运行日志（均在未跟踪.orchestration） | 命令/结果 |
|---|---|
| i04-performance-compile.log | core:test + compileDebugKotlin，108项通过，1m47s |
| i04-performance-check.log | 114项及合成fixture通过；Compose produceState Lint报错，8m18s；随后改为明确remember状态/LaunchedEffect更新 |
| i04-performance-final.log | core:test + assembleDebug + assembleOptimized + lintDebug成功，114项，7m31s |
| i04-capture-integration.log / i04-capture-ui.log | 开发中schema/来源契约断言、UI枚举与测试字符串编译错误；已修复，保留失败记录 |
| i04-capture-regression.log | 148项测试/Android编译成功，55s |
| i04-capture-check.log | 150项测试/assembleDebug/lintDebug成功，3m59s |
| i04-capture-final-compile.log | 150项/Android编译成功，1m56s |
| i04-migration-tests.log | 新增SQLite/混合角色/选区冲突/人工历史迁移回归；154项成功，53s |
| i04-capture-ready.log | 整数像素映射/题卡有效图/历史入口/逐图UI状态修正后，154项及Android编译成功，1m56s |
| i04-delivery.log | 首轮0.3.0：core:test、performanceFixture、双assemble、双Lint成功，154项，9m26s |
| i04-final.log | 旧标题来源保护后相同全量命令成功，155项，9m54s；随后补充外部URI恢复防护，最终包以最后完整运行产物为准 |
| i04-release-final.log | 全部最终源码：相同全量命令成功，156 tests / 0 failures / 0 errors / 0 skipped，9m26s |
| i04-package-debug.log / i04-package-optimized.log | 两个打包脚本均成功：签名、zipalign、版本/包内容/凭证扫描及升级比对；优化包另通过15项负向DEX守卫检查 |

核心回归最终156项由原108 + 性能6 + 收录/裁剪42组成：CaptureTest13、CropPixelsTest8、ImageRolesTest8、CropPayloadBackupTest7、CaptureMigrationTest6。旧108项没有删除安全/取消/证据断言；4处必要调整为BackupTest未来schema3→4、KnowledgeMigrationTest当前2→3/未来3→4、AnalysisAssessmentTest图片证据补充真实来源及学生分段（仍保留待确认/确认后断言）。新增恢复防护用例确认：即使备份记录已有本地原图引用，也不能沿用外部URI权限。

像素测试实际编码/读取PNG，验证选区外颜色不进入结果、原图不变、8种EXIF×4旋转、向内取整/最小区域、失败原子性和重裁。HTTP用MockWebServer接收两协议实际载荷并解码图片，覆盖完整输入、辅导/重试及缺图不回退。宿主SQLite关闭重开和逻辑迁移/备份往返使用合成数据。它们没有执行Android的ExifInterface读取、BitmapRegionDecoder、Room升级或触控生命周期。

最后一轮合成5000题/5000媒体/5000事件/60知识的宿主JVM索引构建332ms，100次消息变化0次索引重建；此前运行有96/134/179ms等不同结果，受宿主负载影响，没有设置脆弱的时间阈值。这不是手机帧时间，也不是稳定60/120fps证据。合成备份已通过自检，不自动导入真实库。

APK检查同时验证Room_Impl、Worker/反射入口、core序列化器、11个提示词和离线KaTeX资源。optimized保守保留core及关键反射类，R8优化UI/库和资源，非debuggable且profileable。仅允许3个结构严格匹配的R8合成API兼容桩；15项负向内存DEX检查确保去synthetic/加字段/替换代码/伪造类/缺mapping会失败，不改APK。首轮检查器曾因aapt2完整命名空间/true格式及Parcelable接口匹配失败；已按实际产物精确校验，没有关闭SDK类检查。

最终Lint：debug为0 errors / 9 GradleDependency warnings；optimized为0 errors / 1 UnusedAttribute warning（profileable shell在API29+生效，API26–28忽略）。两份报告位于app/build/reports/lint-results-debug与lint-results-optimized的txt/html/xml文件，没有屏蔽提示。静态后台/收录架构检查、打包脚本语法、文档链接和Git空白检查通过。

## 最终产物

| 文件（dist/0.3.0） | 字节数 | SHA256 |
|---|---:|---|
| MathStudyApp-0.3.0-debug.apk | 18,665,753 | 248ea96edfcee7106e33da7b4b635a0f29c868ad76a339c3d90d49d203775c0a |
| MathStudyApp-0.3.0-optimized-local.apk | 2,248,156 | e560493beafc621af5413d2f04cd922bdd8608c92d4e03a98efa1d141243e013 |

两包均cn.shishu.study / versionCode4 / versionName0.3.0 / minSdk26 / targetSdk34，使用同一本地debug证书。证书SHA256：`d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae`。与保留的0.1.0、0.2.0、0.2.1一致；旧三版原APK哈希未变，0.2.1仍为用户核对过的 `07ab082dde9e67afb298f2cde781cc25d8434c8c555703354de51defc890623f`。

debug检查26,882个DEX定义，optimized检查4,060个；均保留Room/Worker/核心序列化器，SDK/Java构建依赖、sqlite-jdbc、LiveSmoke及PerformanceFixture测试程序不混入（optimized的三个严格验证兼容桩另列）。包大小差异主要含R8移除未用UI/依赖代码，不作为手机帧率数据。

dist同目录包含各APK.sha256、signature.txt、signature-optimized.txt、upgrade-signature.txt、optimized-comparison.txt、optimized-mapping.txt.gz和INSTALL.md。两包可由用户自行覆盖比较、不能并存；optimized-local为本地测试签名，不冒充正式发行。未进行真机安装或升级，签名/包名/code证明覆盖前提，不能替代设备数据库/KeyVault验收。APK、日志、mapping、SDK/缓存和私钥均未提交Git。

## 尚未设备或模型验证

没有设备/模拟器/Android instrumentation或运行截图。本轮证明结构与领域契约、主机像素/HTTP/存储及可构建产物；没有手机帧时序、稳定60/120fps、真实识别准确率、数学严格正确性或后台永久保活的证据。

用户以后自行补验：

1. 从0.2.1覆盖两种包，核对旧资料、Room和KeyVault、模型设置；不卸载/清库。optimized下做一次离线保存/重开/备份和Mock任务验证序列化/Worker实际运行。
2. 多次拍照/选图/追加、确认顺序反转、最后一图保存中返回；离开前网络请求为0，最终只处理一次完整最新版本。检查相册/权限/旋转/锁屏/进程回收仍是草稿。
3. 各方向/镜像照片及大图拖角/边、缩放、旋转、重置、取消、重裁；核对预览和实际派生图，检查小字、数学图形、内存及后台处理时滚动。
4. 已有分析追加/重裁时迟到结果不写入；旧证据过期、人工历史保留；重新打开旧题不重复分析，关闭自动模式不联网。
5. 用明确标注的合成大库进行Perfetto/gfxinfo同条件对照，分别记录debug与optimized、主题/字号/刷新率及90/95/99分位。方法见PERFORMANCE.md；不替换真实题库、不自动安装或修改省电设置。
6. 真实图片的角色/作者/多题归属和高中数学正确性另需人工核对；本轮没有发真实高成本请求。

开发/存储细节见ARCHITECTURE、CAPTURE_AND_SCHEMA、PROMPTS_AND_MEMORY；安装和预算见INSTALL。0.1.0/0.2.0/0.2.1历史验收报告未删除或改写。
