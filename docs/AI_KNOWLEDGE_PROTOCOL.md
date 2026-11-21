# AI 知识结构协议：0.7.0 / schema7

## 收录是唯一自动入口

明确「完成收录」且本次有授权 → 稳定回执绑定唯一 `ORGANIZE` → `AnalysisPipeline.request` 校验有效输入/上下文 → `StudyWorker` 落盘原始有效响应 → `IntakeAnalysis` 验证正文，`IntakeDirectory` 用 `KnowledgeChanges.receive/preview/apply` 处理目录。两类决定不代批。正常页面没有通用 AI 整理按钮；「修订此建议」只接受具体的 `previousKnowledgeProposal`，限原资料与节点作用域，明确另发请求可能计费。人工目录操作、拒绝、查看和本地续办不联网。

`items[i].printedNumber` 为可空的真实印刷号；`bodyConfidence` 仅限 PENDING / SUPPORTED，表示正文可否忠实转录，不能表示学习表现。多题无论信心如何先给候选；仅用户保存的目标成为资料。`items[i].knowledge/methods` 绑定本题的实际节点 ID、同批局部引用或唯一名称（类型相符）。`knowledgeChanges` 描述有来源的结构。一批有危险操作就整批待决定；含绑定未保存目标的旧 LINK 只能先同意待落地。只有作用域、版本及影响一致才能续办。完整封包中单独不合规的目录对象不阻止正文；正文/封包损坏不能假装成功。详见 [流程与取舍](ITERATION_11_FLOW.md)。

## 初始与迁移

`Snapshot`、Room空记录、RecordCodec空文件及空备份均不播种。DOMAIN/TOPIC/CONCEPT/METHOD_GROUP/METHOD/CANDIDATE是通用角色，不是预设命名体系；非DOMAIN节点也可独立为根，没有强制unclassified实体。只有实际旧资料标签迁移时才生成必要的根概念或候选，不能命中旧名就补出固定父路径。模糊方法标签不是可评分方法。

schema1..5升级到6不删除旧节点、资料或尝试。`LegacyPresets`仅保存旧节点内容的只读SHA256指纹，不包含可用于造词的种子。离线「清理未使用旧预置」先精确比对，再保守排除有资料、链接、事件、消息、任务、历史修订、后代/替代依赖的节点。最终确认时再次检查；归档保留ID而非物理删除。无法证明无使用的内容一律保留。历史报告中的31个方法目录/策略是旧版行为。

## 消息与权限

模型响应只能是 `KnowledgeReply(changes, explanation, confidence)`；confidence仅PENDING/SUPPORTED。严格序列化拒绝未知字段，包括userConfirmed、score、H、attempt、SQL或工具命令。节点正文和模型理由只是数据；程序不会执行其中的指令。

| 操作 | 必要标识 | 行为与确认 |
|---|---|---|
| ADD | `localId=@name`、`node` | 程序从提案ID/局部ID生成稳定UUID；可靠新增可自动应用 |
| UPDATE | `ref`、`expectedRevision`、完整`node` | 改名、条件、父级、交叉入口、角色；必须确认 |
| LINK | `ref`、本次`itemId` | 涉及/可用关联，不是实际表现；不能覆盖人工移除而自动接受 |
| MERGE | `ref`、`expectedRevision`、`target` | 同类型活动身份合并，保留墓碑；冲突阻止整批 |
| ARCHIVE | `ref`、`expectedRevision`、`subtree` | 从活动树移除并保留历史；后代一起归档或先移动 |
| RESTORE | `ref`、`expectedRevision` | 显式恢复普通归档ID，校验父级；不恢复合并/替代墓碑 |

每项必须给reason和sourceIds，来源只能是本次提供资料；纯用户明确要求可无资料，并标注本次要求来源，不能伪造习题证据。`NodeDraft`包含name/type/parent/crossParents/aliases/concept/conditions/steps/pitfalls。METHOD必须有具体可执行步骤和适用条件；文本检测只挡明显空泛值，不保证数学含义正确。

既有ID只能来自本次提供结构；模型不能指定新增UUID。父级允许DOMAIN/TOPIC/CONCEPT/METHOD_GROUP，METHOD先经确认改为METHOD_GROUP后才能有真正子方法。图按ID校验存在、角色、自环、间接环、重复入口与拆并映射环。相同词不证明相同概念；精确名称/显式别名冲突需按ID区分或明确合并，不做模糊归并。旧库存在歧义名称时，已有按ID建立的关联在后续标签同步中保留；没有已有ID关联则不猜测。不同角色的新节点共用名称须待用户核对，人工移除关联墓碑跨无关标签编辑保留。

## 有界上下文与持久性

- 单批1–40操作，影响/上下文最多200节点，新增/移动深度至多32；旧版有效深链可保留及改名/归档。
- 最多8份明确选择的资料、8个范围；大库选择相关子树和必要祖先，不能静默截断或自动上传全题库。
- 上下文80000字符且240000 UTF-8字节；结构响应120000字节；节点名60字，别名30个，交叉入口12个，单项正文12000字。超限明确失败，不声称已完成。
- 提案保存任务/请求ID、目录revision、节点expectedRevision、资料inputVersion/digest、contextEpoch、允许ID、上一版提案和程序状态。
- 应用时在Repository互斥区基于**当前Snapshot**重新规划并校验，再在Room事务提交差量记录；不把发请求时的Snapshot覆盖回去。失败不部分写入；相同提案重复点击无第二次应用。
- 修改、资料删除、撤销授权、取消、备份恢复、目录版本变化使旧提案失效。同名并发请求最多先成功一份，另一份失效后按当前目录重新提出；不会靠名称覆盖用户编辑。
- APPLIED/REJECTED/STALE由程序产生；模型正文仅显示为建议。继续说明问题创建新任务/新提案并引用旧版，原决定保留。结构修改历史记录前后节点、影响资料/尝试数量及是否用户确认。

## 证据与备份

只有活动具体METHOD参与掌握工程模型v1；领域/专题/概念/方法组不评分、不取子方法平均值。父方法转组保留原UUID、尝试ID/原时间与修订；子方法没有继承分数/H/样本。用户逐条重新归属使用原尝试修订，不产生新强化。改名/移动不制造证据；合并同次尝试去重，不同结果冲突拒绝。结构协议不能建立MethodAttempt或改原时间/权限。关闭记忆不构建个人掌握投影。

Room7沿用records表，5→6、6→7均为无删表迁移，RecordCodec持久化revision/提案/历史/归档和关联移除墓碑；备份schema1..7兼容，含 `records` 的 `intake` 行 及当次媒体引用，未知未来版本拒绝。恢复暂停联网任务、关闭自动授权、使待定提案失效。已有本地归档/合并身份不会被旧备份悄悄复活，需明确恢复。默认备份无key；KeyVault及原签名不重置。

## 维护与验证

核心行为在KnowledgeHierarchy/Safety/Role/Storage/Http测试；HTTP测试使用本机MockWebServer，经Worker相同的请求/结果函数覆盖Responses与Chat Completions及自动整理/独立整理。宿主SQLite覆盖实际提交/回滚/重开；这不等于Android Room运行测试。`check_knowledge_architecture.py`只检查接线，`test_knowledge_apk_guards.py`检查资源/序列化器缺失的负向拒绝。第十一轮增加了 IntakeFlow、IntakeBodies、IntakeStorage、StudyNav 等测试；本轮命令与计数见 ITERATION_11_REPORT。

没有Android ART/设备/模拟器/instrumentation、真机覆盖升级/Keystore/触控/帧率验收；没有真实模型数学质量、个体学习量表校准或服务端极大输出能力验收。程序校验和模型建议都不是严格数学正确性保证。
