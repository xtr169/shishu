# 第八轮报告：0.6.0 / versionCode8

本轮基线171d6e00e85f9ebbde01363cb14a040ab887d0f5，分支feat/ai-knowledge-hierarchy。任务是空知识库和AI结构管理，不是恢复第七轮功能或继续optimized设备崩溃调查。只有单一开发进程，没有子代理/递归Codex、真实模型调用、私人数据、手机安装、远程push。

## 已实现的真实路径

- 新Snapshot/Room空记录/RecordCodec/空备份/旧schema空迁移均无预设节点；移除两套seeds、固定词表回退、命中旧名扩展整条路径和强制unclassified实体。仅实际旧标签可迁移必要根概念/候选，不把大类变评分方法。
- 完成收录且已授权自动分析后，清晰单题可建立相关根/主题/概念/具体方法及真实关联；使用同一KnowledgeChanges规划器。低置信、多题、未知来源/作者/题号及不确定父级保留审核门；结构确认不确认错因、不新增学习表现。
- 知识页和单题页有中文“让AI整理知识结构”，可明确选择资料/子树、发持久任务、逐项看前后/路径/来源/影响、确认/拒绝、看历史或继续纠正。WorkManager/Worker/前台通知/取消/恢复已接入；离开页面不取消，任务页可使用当前资料重新提出要求。
- ADD/UPDATE/LINK/MERGE/ARCHIVE/RESTORE覆盖新增、改名/补条件/移动/交叉入口、合并、归档/恢复。稳定ID、批内@引用、角色/循环/深度/限量/来源/权限校验，按当前库原子提交，不使用请求时整库覆盖。普通辅导Agent没有目录写工具。
- METHOD_GROUP有真正子METHOD；父方法转组经预览确认后不评分，旧ID/尝试时间/修订保留。子方法没有复制分数/H/样本；用户逐条改归属使用原尝试修订。合并按原尝试去重，冲突拒绝；归档保留历史，恢复按原时间回放。算法v1不改，关闭记忆不画像。
- schema/Room6、RecordCodec/备份持久保存提案/revision/历史/归档/链接墓碑；恢复关闭自动联网、暂停任务、失效提案，本地归档/合并身份不被旧备份悄悄复活。正常覆盖保留provider/KeyVault和原签名。

独立整理发送只提出方案；既有人工内容、任何既有更新、移动/变类型、合并/归档/恢复、带证据方法细分以及不确定新增均须用户确认整批影响。模型没有userConfirmed/SQL/shell/任意文件或网络/尝试/分数写权限。超限明确停止，不静默截断全库；结构响应120000字节、上下文80000字符/240000字节、40操作、200节点、8份资料/8个范围、新增移动最多32层。详见AI_KNOWLEDGE_PROTOCOL.md。

## 新安装与升级区别

新安装零节点。旧安装不清空任何题目、知识、链接、尝试、修订或图片。旧节点只读SHA256指纹用于离线“预览清理未使用旧预置”；完全匹配且无内容/事件/链接/后代/历史引用才可用户确认归档，确认前重检新引用。改过、用过、无法可靠判断的全部保留，父路径保留，稳定ID和证据不丢。没有物理级联删除、默认重置或恢复时重新播种。

## 原线程恢复与中间结果

宿主bb04cea0中断exit143后，用户明确“恢复”，继续原线程01a1f94e-6ace-7bc1-b86d-5404e259f693。HEAD55181e6与19修改/8未跟踪文件保留；只读核对后无残留Gradle/Java/Kotlin，没有用备份覆盖工作树。原日志保留，新日志使用.orchestration/i08/resume1-*。

中断前integration-2为233项通过；hierarchy-regression-2为260项通过。之后源码改变，regression-3出现KnowledgeLinks括号错误，修复后的regression-4在编译测试阶段中断，无最终结果，不能当最终验收。恢复后regression-1真实266项全通过并编译Android Kotlin；regression-2新增至272项但1项HTTP合成夹具未声明LINK，被新守卫拒绝，补上真实关联操作，没有删断言或放宽安全门。

原225项测试名称保留，suite不删除、不skip。旧断言变化仅是schema6/未来7、测试显式引入合成旧目录、声明别名、允许根方法、未知候选需确认及明确确认合成错因；原隐私/裁剪/后台/核对/掌握关键断言保留。新自动标签必须经同批图和LINK验证，不能绕过结构引擎隐式造节点。

## 原测试调整明细

| 既有suite | 本轮调整及保留断言 |
|---|---|
| BackupTest | 未来版本拒绝从6更新到7；损坏、重复ID、引用拒绝不变 |
| CaptureMigrationTest / CropPayloadBackupTest / ReviewValidationTest | 当前schema预期5→6；provider/资料/裁剪/会话保留断言不变 |
| StartupCompatibilityTest | schema6，增加首次打开0节点断言；旧provider/中断恢复场景保留 |
| KnowledgeMigrationTest | 别名在合成库显式声明，改名测试使用真实单标签资料；schema6/未来7，稳定ID/歧义/SQLite保留 |
| AnalysisAssessmentTest | 显式声明“零点”别名；需要既有错因事件的场景明确确认合成分析；纯收录无事件断言不变 |
| AutomaticWorkflowTest / CaptureTest | 既有事件备份/追加失效场景明确确认合成错因；去重、恢复、人工优先不变 |
| MethodMasteryTest / MethodBoundaryTest / MethodNavigationTest / MethodStorageDialogueTest | 明确加载仅test目录的LegacyMethodFixture，不依赖运行时播种；算法数值/回放/ID/冲突断言不变 |
| MethodBoundaryTest | 根方法现合法，替换原“必须有父级”断言；非法父级/环/别名/概念不能记录方法尝试仍拒绝 |
| MethodStorageDialogueTest | 未知候选现在须确认，新增NEEDS_CONFIRMATION断言后显式接受；关联不造尝试/分数仍断言 |
| ReviewDialogueTest | 已有历史证据的夹具显式确认；低置信/图像/多题仍走原未确认链，逐项锁/来源/失效断言保留 |

LegacyFixtures仅在测试目录，APK负向守卫拒绝误打包；运行时代码只保留清理识别用SHA256指纹。新suite是KnowledgeHierarchy、Http、Safety、Role、Storage、Transaction，覆盖空库/迁移、真实本地HTTP、权限、身份/证据、备份/SQLite/性能与事务时序。

## 验收覆盖与实际边界

| 用户验收范围 | 自动验证路径 | 本机不能代替的验收 |
|---|---|---|
| A 空库 | 首次RecordCodec、各schema空迁移、两次重开、空备份；真实旧名只建必要根 | Android安装/Room首次打开 |
| B 旧版保护 | schema1..5合成升级、43个旧节点清理、修改/资料/事件/后代/历史/自由文本保护 | 私人旧库与设备覆盖升级 |
| C 图协议 | 批内前向父引用、真子方法、交叉入口、环/深度/数量/ID拒绝、归档/恢复/合并 | 触控展开与大字排版 |
| D 权限 | 授权清晰新增自动提交，危险/不确定先确认，额外字段/伪来源拒绝 | 真实模型对条件与方法含义的判断 |
| E 时序 | revision/inputVersion/epoch/删除/取消/撤销授权/迟到/重复及事务回滚；歧义名称下ID关联不丢失 | 系统强停/厂商后台策略 |
| F 评分 | 父组不评分，新子无score/H/次数，改归属原ID/时间，合并去重/冲突拒绝，记忆关闭 | 学习量表校准 |
| G 请求 | Responses/Chat localhost真实HTTP，经Worker相同函数覆盖自动与独立任务、多轮修订/持久结果 | 外部模型质量与6000秒/524288能力 |
| H 持久化/性能 | RecordCodec/完整备份/宿主SQLite提交回滚重开、Room6导出/编译、5001节点投影 | Android Room/Keystore及手机帧率 |
| I 回归/产物 | 原225保留、完整core、裁剪/后台/对话/掌握、APK资源/DEX/负向/隐私/签名/81旧产物 | Android ART运行 |

## 最终实际验证

最终源码提交 **b7a11f7189ee081c0bfeb06cbb1842316502d130**。`.orchestration/i08/resume1-final-build-5.log` 记录以下命令 **BUILD SUCCESSFUL in 5m2s**：

```bash
tools/build.sh :core:test --rerun :core:performanceFixture :core:startupProbeJar :app:assembleDebug :app:lintDebug
```

**35个suite、275 tests / 0 failures / 0 errors / 0 skipped**。基线225项全部仍执行，缺失0，新增50项（Hierarchy8、Http6、Safety13、Role6、Storage8、Transaction9）。原裁剪/草稿/后台/对话/隐私/数学规则/方法掌握回归均保留。`resume1-final-test-source-audit.json`核对执行名称、源码提交及实际构建文件摘要；Android Kotlin/DEX/debug构建成功，Room6 schema已导出/编译。Lint **0错误/9条GradleDependency提示**，没有屏蔽原警告。未改变的任务由Gradle标为UP-TO-DATE，不伪称重新生成不同结果。

最终合成性能仅为宿主JVM：5001节点树构建72ms，100次消息变化0ms/0重建，分页/搜索20ms；5000题/500方法/10000尝试索引及回放22ms，100次消息变化1ms/0重建，时间投影9ms；原5000题/5000媒体/5000事件/60知识索引110ms，100次消息变化0重建。performanceFixture实际生成并检验5000条合成备份，没有导入手机。这些不是手机帧率或学习效果校准。

其他实际执行：

```bash
python3 tools/check_android_sdk.py
python3 tools/check_background_architecture.py
python3 tools/check_capture_architecture.py
python3 tools/check_dialogue_architecture.py
python3 tools/check_mastery_architecture.py
python3 tools/check_knowledge_architecture.py
python3 tools/check_privacy.py
tools/package_debug.sh --existing
python3 tools/test_startup_guards.py dist/0.6.0/MathStudyApp-0.6.0-debug.apk
python3 tools/test_knowledge_apk_guards.py dist/0.6.0/MathStudyApp-0.6.0-debug.apk
python3 tools/record_build_info.py --variant debug
sha256sum -c .orchestration/i08/preserved-artifacts.sha256
```

SDK与五项架构/源码隐私检查通过（resume1-final-static-2.log及最终打包内重跑）。`resume1-package-debug.log`通过版本/min26/target34/debug、13提示词与离线数学资源、27606个DEX定义、Room/Worker/领域序列化器、14精确启动入口、zipalign、apksigner及全部旧APK证书比对和APK隐私检查。无R8的debug不含API兼容桩；本轮没有执行optimized/R8诊断，不挪用旧结果。

`resume1-startup-negative.log`的25项启动签名负向守卫、`resume1-knowledge-negative.log`的9项缺资源/序列化器/误装测试夹具负向守卫通过，仅在内存中改变检查输入，不执行/修改APK。13份固定历史APK/mapping检查及原81文件清单全部通过；`resume1-preserved-final.log`逐行81个OK。`resume1-final-artifact-audit.json`再次核对最终APK与本次assemble输出字节完全一致，13份提示词与源码一致，build-info提交/摘要与测试源码一致。

中间完整运行也保留：final-build为272项/4m42s，final-build-2为273项/4m59s，final-build-3为273项/3m57s。随后发现歧义名称会丢显式ID关联，以及人工移除墓碑的同步边界，补充两项回归并加强角色转换测试；新歧义判断少lambda闭括号，final-build-4在46s编译失败，未执行新增测试。修正后最终final-build-5的275项与debug/Lint全通过。没有隐藏失败、删除suite或把中间包当最终交付。

## Git与产物

阶段提交：fd0bc4d范围/基线；55181e6空库/结构引擎/UI/Worker；7a910d7证据/权限/持久化/请求/测试；9c0252b手工确认与原尝试历史；8f2ecd8自由文本引用清理保护；40d7a8c前后路径；6aaced6稳定ID/墓碑同步；b7a11f7修正歧义判断编译并作为最终构建源码。均为本地提交，没有push/改remote/重置/覆盖其他项目。

| 项目 | 实际产物 |
|---|---|
| APK | `dist/0.6.0/MathStudyApp-0.6.0-debug.apk` |
| 包名 / 版本 | cn.shishu.study / 0.6.0 / code8 |
| 字节数 | 20,068,525 |
| SHA256 | `c9982113e4e6291c50c88f3015f5a27d832329a783cbe64bb8a92cd532d0457d` |
| 原签名证书SHA256 | `d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae` |
| 构建源码commit | `b7a11f7189ee081c0bfeb06cbb1842316502d130` |
| 构建源码实际字节SHA256 | `3b6a241d977f394d25bd23dcbcff1ec35fea0cd2357ba84914c429803d3b1b13` |

工具链为JDK17、Gradle8.10.2、AGP8.7.3、官方公开SDK34 android.jar（SHA256 `6cea1df3efb77103ac3e2beb9bf4718964b0e0869ab16d39d29d5cbae1c147ad`），ARM build-tools仍是项目兼容组合，不能称完整官方ARM SDK。原包名、原签名、KeyVault与保守R8 flags未改。本轮没有新optimized包或mapping；既有diagnostic产物全部保留且继续DO-NOT-RECOMMEND。

新目录附APK.sha256、signature/upgrade-signature、debug-startup-audit、build-info、test-source-audit/artifact-audit、Lint报告、安装说明/协议/方法说明/本报告。最终文档提交为本报告所在的`docs: finalize verified 0.6.0 knowledge hierarchy delivery`；其精确提交号另记`dist/0.6.0/delivery-commit.txt`，与上述APK源码提交分别记录，不把文档提交冒充构建源。

用户自行备份后按INSTALL.md覆盖安装debug，或自行执行`adb install -r MathStudyApp-0.6.0-debug.apk`；不卸载、不清数据、不强制降级。开发期间没有手机操作、自动安装/发布/推送。APK、SDK/缓存、签名私钥、日志与合成数据库不入Git。

## 未验与已知限制

没有Android ART、真机、模拟器或instrumentation；手机Room迁移/Keystore覆盖升级、真实冷启动、触控/暗色/大字/键盘、WorkManager强停恢复、帧率与峰值内存未验。宿主SQLite/JVM/MockWebServer/构建/DEX检查不是手机运行通过。

没有真实模型数学/识图质量、真实学习量表校准或服务端6000秒/524288能力验收；max和预算原样序列化只证明客户端协议。程序和模型复核不等于严格数学正确性保证。大库按明确子树限量，超限要求缩小，不提供全库自动批量上传。现有个人规模内存快照不保证任意大数据库性能。

原optimized启动即崩的设备根因仍未确认，本轮没有新optimized产物或诊断，不修改保守flags；所有历史optimized继续DO-NOT-RECOMMEND。只交付debug，不自动安装、发布或push。
