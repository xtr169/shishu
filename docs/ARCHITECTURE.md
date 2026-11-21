# 架构与存储边界（0.7.0）

`app`：Compose UI、应用作用域、Room/媒体/Keystore、WorkManager/前台通知。`core`：类型化领域模型、中文检索、知识/证据聚合、任务状态机、协议/Agent、备份与逻辑迁移。核心可在无设备环境测试。

## 收录回执与导航

`StudyNavState` 的根/栈/一次性导入标识/待消费通知由 StudyApp 保存；只读路由不打开 CaptureSession。首页、题库、详情、核对、进度共享按回执和稳定目标聚合的 `LibraryProjector`。正文、目录、学习判断相互独立。`IntakeReceipt` 记录提交输入版本/摘要、有效媒体、任务及本次正文处置；`Item.currentIntakeId` 只指当前收录。`IntakeBodies` 在仓储锁中重读快照和核对版本，批存正文、来源、回执及历史后一次提交。按已存目标补关系可在本地继续；不因子题创建、恢复或浏览创建新的整理任务。详见 [流程](ITERATION_11_FLOW.md)。下文标有轮次的段落为演进历史，若入口有冲突以本节及第十一轮文档为准。

## 独立领域数据

- Item：原文、过程、教师批注、collection 与 reason、输入版本；一级类别仅错题/笔记/收藏，独立于 QUESTION/NOTE。课堂重点与一般笔记同用 NOTE；CLASSROOM 仅作 JSON 读取别名，保存不会产生第四类。
- KnowledgePoint：稳定UUID、规范名、精确别名、章节/父级、概念/条件/方法/易错点、来源与核验状态。新安装没有预设节点；角色不限定名称和领域。
- ItemKnowledgeLink：多对多，INVOLVED 表示涉及；EVALUATED 由有效事件导出，附来源、置信和用户修订状态。不能用识别标签代替表现证据。
- ItemAnalysis：当前题的知识、提取过程/批注、错因候选和逐字引用、输入版本、任务ID、确认/修订状态。
- LearningEvent：实际表现、选定知识ID、来源类型、提示依赖、分析来源与输入版本。TopicAssessment 是从有效事件实时重算的可解释视图，不存会复活旧证据的缓存画像。
- StudyTask：稳定ID、类型、输入版本/摘要、上下文epoch、阶段、状态、尝试预算、错误、产物、响应ID、租约和手动重试代次。旧 ImportJob 保留用于兼容历史。

规范化仅做NFKC及现有库的精确名称/显式别名；没有固定词表归并。未知实际标签可保存为根概念/候选，不自动补教材路径。归档/替代身份不被标签sync复活。

## Room 与迁移

Room schema7 保留 `records(type,id,owner,payload)` 表、复合主键、type/owner索引；1→2、2→3、3→4、4→5、5→6及6→7物理迁移均不删表。`RecordCodec` 严格解析payload，旧库没有逻辑版本行时按schema1加载。`Migrations.upgrade` 迁移分类/知识及图片关联，在一次Room事务内写入schema7版本标识。提供商ID、原始媒体文件路径、历史事件/来源不改变，KeyVault别名/偏好文件也不改变。

每次仓储更新在互斥锁中完成：变换快照 → 有效知识关联重算 → 目录版本/任务及提案校对 → Validation → Room事务提交 → StateFlow发布。原图/文字即时本地保存，收录会话及待处理图片统一门控联网。只有明确结束且全部范围确认后才提交最终版本任务。UI保存和Worker写入共享同一仓储，不允许旧租约、旧输入、未完成会话或已取消任务回写。无 `fallbackToDestructiveMigration`。

SQLite宿主重开测试使用相同RecordCodec验证真实数据库保留；它不代替Android Room运行时/Keystore升级验收。大记录按最多24000个UTF-16字符分块为 `chunk:<type>` 行，避免单行大于Android CursorWindow；旧普通行仍可读。`RecordCodec.Encoder`复用未变化对象的序列化结果，Room事务只删除失效行/写变化行，不再清表重写。仍持有个人规模内存快照，海量库/手机峰值内存未验证。

## 调度与生命周期

StudyApplication持有SupervisorJob、仓储、初始化Deferred、TaskScheduler和UI提交适配器AiController。ViewModel不拥有学习网络操作；UI订阅任务/消息，页面销毁不调用取消。模型列表与能力测试由编辑页协程管理，离开取消；端点/密钥变化和配置变化分别使请求代次失效，不把旧结果展示为当前配置成功。

TaskScheduler把任务ID/代次/阶段放进WorkManager Data，不放密钥/题图/正文。唯一工作KEEP防重，联网约束、指数退避；应用互斥确保网络阶段单并发。Worker原子领取租约并捕获执行快照，预算与请求使用同一配置，运行中的设置切换不缩短已有阶段；取得租约后才执行，阶段结果事务提交为下一阶段的排队状态，再由协调器安排下一唯一Worker。

- 自动分析：REQUEST（一次识别+候选诊断）→ APPLY（本地规范化/证据校验/归档/评估）；低置信/图中学生过程/多题先停在NEEDS_CONFIRMATION。
- 辅导/检索/总结：REQUEST → APPLY；请求内仍有受限Agent工具/数学规则修订。流式快照按体积约0.7秒/3秒节流，短输出约1.5秒、长输出15秒写入Message，结束/失败立即刷新，不标记完成；最终结构化结果先保存，再应用到消息。
- 变式：REQUEST → CHECK（独立模型复核）→ APPLY；已生成变式复核失败后可重试CHECK，避免再次生成。保存练习按任务ID幂等，答案折叠、人工核验前不进入可靠复习池。
- 记忆候选：REQUEST → APPLY → 用户确认，来源有效性在确认时再次检查。

长网络阶段使用 `setForeground`，dataSync类型和权限，通知返回任务页/通过非导出Receiver显式取消。用户取消先写持久状态，再取消带task标签的Work；迟到结果即使仍到达也被租约/状态拒绝。前台启动限制异常保存失败原因，允许用户重试，不靠空服务保活。

系统停止保留已完成阶段，恢复重新领取租约。单次HTTP预算10–6000秒，总等待和read使用相同值，建连20秒/写入30秒独立。Agent预算为最多4次请求、必要时一次修订，加30秒本地余量；Worker按实际REQUEST/CHECK覆盖provider计算，加60秒本地余量。排队不计时，协调器只派队首，旧并发Worker取锁失败立即退避。长配置（>300秒或>32768 token）及任何超时不自动重发；本次收录请求一旦持久标记可能已发送便不自动重发；其他允许重试的网络/429/5xx最多3次、30秒起指数退避。强停/省电/配额不能保证自动唤醒，重开核查任务；显式暂停/取消不会恢复。无token级续传；未完成阶段可能重复付费。

## 隐私、失效与备份

删除/排除/修订证据推进epoch，相关记忆与历史总结失效；输入版本变更使旧分析事件不可用于画像、单题推荐、模型上下文与总结。全局总结关联有效事件摘要，已完成旧总结也标记失效。关闭记忆不计算/发送跨题画像；关闭自动处理取消自动任务，不主动取消用户显式辅导。

Agent只用白名单类型化工具，无SQL/shell/任意文件。资料/提示注入都是数据，模型不直接写数据库。小量相关知识评估只在记忆开启时进入辅导上下文，自动分析只发送当前题。

备份采用逻辑快照和媒体引用闭包（当前原图/派生图、待裁剪原图、历史分析来源），不拷贝未checkpoint的WAL。检查版本、大小、路径、哈希、引用后才允许确认恢复；新随机附件名+事务保证失败不覆盖原资料。恢复schema1/2/3/4/5/6，拒绝未来版本。恢复提供商换新ID、须重配密钥；关闭自动联网并暂停任务。正常APK覆盖更新保持原ID和Keystore，不经过上述备份恢复流程。

## 第三轮输出与上下文边界

`OutputPolicy`按UTF-8字节控制正文4 MiB、SSE事件32 MiB、网络响应64 MiB、序列化阶段artifact26 MiB。token是独立服务端生成预算，不能换算成字符。非SSE使用有深度/节点上限的增量JSON读取器，只把协议可见文本路径送入快照；SSE错误/非SSE半截正文/到限都保存已解析前缀，最终完成标志须通过协议校验。结构化任务也保留原始回应，但不进入辅导历史。

消息和复核全文经分块表保存；完成的普通回答清空重复artifact。长文UI每页2400字符，公式页面最大600dp可内部滚动，原文模式可读跨页公式；不逐token重排全文。备份data.json通过临时文件流式写、流式解码，64 MiB上限，清单8 MiB/总量256 MiB不变；恢复先完整校验再事务替换。

输入总预算仍80000字符，工具参数/知识/记忆/结构化题目上限独立保留。长辅导不适合完整自动修订时保留原文及审查标签，不再次生成。CHECK输入超预算会停在已保存阶段，用户可看原始产物，重试不会回到生成阶段。

## 第四轮投影与收录

`LibraryProjector`在Default线程维护单代索引，关联题卡、图片、知识、有效事件、分析及中文检索；按这些输入失效。消息delta/任务产物不进入索引键，任务徽标和草稿状态独立投影。动态列表逐项惰性组合、稳定key/contentType，无不实Stable标记或全局无限缓存。纯文本不用WebView，公式复用保留原HTML身份去重并清理测高回调；不改变网络隔离、HTML转义与trust=false。

`CaptureSession` OPEN→FINISHING→CLOSED是持久业务状态；FIFO保存命令属于应用作用域。结束时flush当前文字，等待PendingImage复制/确认，幂等结算后才允许队列执行。Activity/Composable生命周期不调用finish。进入编辑撤销旧租约，未改动则结束后恢复旧阶段；实际修改推进版本，旧AI证据退出画像，人工修订/原资料保留。

`ItemMedia`保留原图ID、有效图ID、选择类型、选区/旋转/版本、顺序与人工分段；`ItemAnalysis.imageSources`保留历史实际输入。`ImageInputs`统一选择、`ImagePayloads`校验派生来源与哈希，Worker全部图片路径复用；无原图回退。Android裁剪分区解码/采样、EXIF方向与核心像素映射、原子派生写入均在后台完成。更细的模型/迁移/备份约束见 `CAPTURE_AND_SCHEMA.md`，设备未验项见第四轮报告。

## 第五轮核对对话

ReviewDialogue/ReviewTurn是独立持久记录，不混入普通辅导历史。会话保存稳定分项、当前/已应用判定、人工保护、来源、待应用变更及应用历史；任务绑定会话代次。ReviewReply只有受限before/after及理由，无确认权限。Worker复用共享裁剪入口与一次HTTP请求，结构校验后保存提议，不改学习资料。

Dialogues.apply作为单次仓储事务更新指定项目及相关来源证据，稳定事件ID/时间避免重复计数；人工历史、排除墓碑与未决项保留。版本协调使本次修订后的分析仍有效，其他旧任务失效；自动整理不重复排队。多题按明确目标局部创建子题并保留原始页，父来源变化使相关子题证据失效；删除子题后原会话只读，不能靠旧补丁重建。

UI对核对项、消息、应用变化逐条Lazy组合，投影在Default线程；消息delta和输入草稿不进入题库索引键。完整输入超80000字符明确停止，没有默默遗失历史的压缩。技术细节与schema4迁移见 [DIALOGUE_AND_SCHEMA](DIALOGUE_AND_SCHEMA.md)。


## 第六轮构建兼容边界

应用启动仍按AndroidX Startup/WorkManager → StudyApplication → Room仓储初始化 → Activity/ViewModel → Compose执行。第六轮未改schema4；第七轮显式升级到5。provider ID、KeyVault别名和初始化错误边界保持。

ARM构建平台改为同一官方SDK34的公开框架与Java桩，禁止混用android-all运行时实现和SDK29 Java桩。build.sh检查完整方法契约，Gradle preBuild也拒绝已知旧模型。0.4.1 optimized保留R8代码/资源裁剪，停用优化重写与名称混淆；这是未确认设备根因时的保守规避。DEX方法签名/桩检查、JVM合成回归均不等于Android实例化、Room/Keystore升级或设备冷启动通过。细节见[第六轮报告](ITERATION_06_REPORT.md)。

## 第七轮：层级与方法回放

KnowledgePoint增加显式DOMAIN/TOPIC/CONCEPT/METHOD/CANDIDATE、crossParents和supersededBy；目录类型决定评分资格，路径不决定。旧概念正文/ID/事件原样保留，第七轮曾新增20个策略摘要与11个目录；第八轮彻底移除运行时播种，已有个人知识保留。方法标签经规范ID/精确别名匹配，未知变候选；不把旧知识失败机械映射成分数。

ItemMethodLink只保存涉及/可用及人工移除；MethodAttempt是独立实际尝试，保存输入版本、原时间、样本摘要、作答引用、提示/来源、确认状态和修订前值。方法表现不从普通LearningEvent档位自动转换。Mastery v1确定性回放出锚点/H/整数/证据列表，score和H不作为可由模型写入的事实保存。详情与复习只对METHOD使用数值；原粗事件仍可历史查阅。

MasteryProjector将目录/尝试/来源/记忆权限作为索引键，消息delta和任务产物不重建。Default线程投影，前台分钟刷新，零定时数据库写入。Canvas最多61个常规采样及60次事件边界，区分历史推算与未来虚线。

Room5沿用records；新增method_attempt、method_link、mastery_version逻辑行，沿用缓存编码、分块和事务。所有schema1..4经Migrations升级到5；备份保存原事件/修订/目录与算法版本，恢复重新回放。未知算法版本拒绝，避免静默重解释。无Android迁移instrumentation，宿主SQLite结果单独报告。

ReviewKind增加METHODS和METHOD_ATTEMPT。补丁只指向已有字段，尝试ID/revision/原时间/来源权限程序所有；AI不许直接写score/H，受限修改仍需解锁/逐项决定/显式应用。尝试集合新增、修订、排除、关闭记忆、资料变化及恢复epoch使旧会话无效；新尝试不能遗漏在旧候选中。详细参数、迁移和边界见[METHOD_MASTERY](METHOD_MASTERY.md)。


## 第八轮：空库与受控结构管理

KnowledgeChanges是两个入口共用的纯规划器。KnowledgeRequests专门JSON任务提供有界结构与明确选择资料；AnalysisPipeline自动收录附同一协议。普通辅导Agent工具权限不变。提案快照含任务/来源版本/目录revision/epoch，Repository互斥内重新检验当前库并在Room事务提交；批内@ID由程序解析，重复应用幂等。详情见[结构协议](AI_KNOWLEDGE_PROTOCOL.md)。

METHOD_GROUP组织真正子方法；改父级/含义/合并/归档/恢复、用户已编辑内容和带证据方法细分必须确认。父组不评分，新子无证据；结构API不能创建尝试/写分数。角色转换按稳定ID迁移可用关联及人工移除墓碑。合并逐条保留尝试ID/时间/前值，冲突阻止整批。

KnowledgeTreeProjector/Index在Default线程构建邻接表和每页100项投影；消息delta不重建。Compose提供空态、真实树导航、资料/子树选择、提案预览/确认/拒绝/继续修订、归档查看与本地清理预览。TaskKind.KNOWLEDGE走现有Worker/前台通知/租约恢复，退出页面不取消。

Room6与逻辑schema6同步；备份带catalog_revision/knowledge_proposal/knowledge_history。KnowledgeRestoration暂停恢复任务、关闭自动授权、失效旧提案；保留本机归档/合并身份及必要依赖，旧备份不悄悄复活。无引用旧预置清理使用只读指纹、前后两次保守依赖检查和用户确认。没有Android运行时迁移验收。
