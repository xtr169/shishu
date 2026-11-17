# 第五轮交付报告：0.4.0 / versionCode 5

日期：2026-11-17。分支：feat/analysis-clarification。第四轮交付基线0992af4、第五轮需求2d70099；没有等待历史队列描述，没有递归启动Codex、使用真实题库/高成本模型或操作手机。宿主命令8aad8d07被用户误停后，按明确指令从原会话/分支及全部未提交改动继续；原日志未覆盖，续跑使用独立resume1日志。

普通debug为默认交付。用户报告0.3.0 optimized-local启动即崩溃，debug正常；根因未明，本轮没有修复该故障或进行设备复测。0.4.0 optimized仅保留后续诊断，暂停推荐使用，构建/DEX通过不代表故障已修复。本轮不实现排队的分层方法/数值掌握/记忆曲线，完成后停止，等待用户另行授权。

## 分阶段实现

- `48fa84d`：来源绑定的持久核对、类型化提议、原子局部应用、版本/排除失效、schema4、共享Worker请求及核心/HTTP/存储回归。
- `cdeb48b`：原生多轮核对UI、原候选歧义/未涉及事件保护、0.4.0版本与打包检查、恢复续跑和debug默认/optimized仅诊断的发布约束。
- 最终交付文档与核验记录在本报告所属的 `build: deliver verified 0.4.0 debug and diagnostic optimized artifacts` 提交中；该提交只补齐文档，最终业务源码为 `cdeb48b`。

## 已实现的闭环与边界

| 范围 | 实际行为 | 验证依据 |
|---|---|---|
| 待确认/已归档分析 | 从对应分析进入持久会话；携带输入/来源/候选版本，普通辅导历史不冒充核对 | 核心来源校验、UI接线、编译 |
| 自由多轮反馈 | 不要求先填字段；模型请求带当前候选、完整本会话历史、已确认/否定项、当前完整资料及有效裁剪 | 双协议Mock HTTP实际请求 |
| 分项决定 | 题干、作答、批注、知识、片段、错因独立状态；已确认项保护，冲突须解锁 | 局部文本、单条否定、锁保护、幂等测试 |
| 受限提议 | 模型只有before/after与理由权限；来源、ID、版本、范围、前值、重复项、未知字段、枚举严格校验 | 非法补丁矩阵；非法JSON/断流不能保存可应用补丁 |
| 真正回写 | 选择具体项目并二次确认，仓储原子更新资料/人工片段/分析；撤销无效AI证据并重算知识/检索索引/复习 | 持久任务→HTTP→保存提议→应用→评估和复习变化 |
| 来源与样本 | 教师/未知作者不作学生错误；同题核对不新增失误/独立样本，事件ID/原时间保持，人工历史保留 | 教师批注、重复多轮、人工修订/排除/删除测试 |
| 多题 | 仅应用到明确子题，片段引用不能跨题；只创建涉及的子题，原页/未决候选保留；改归属协调旧/新目标 | 局部子题、错因移动、跨题引用、父来源失效测试 |
| 失效与草稿 | 新图/重裁/真实改题继续遵守草稿门控；旧租约/补丁拒绝。应用当前修订时协调版本，不立即过期或再次自动分析 | 输入竞争、草稿、排除/关闭记忆/恢复epoch、重复应用测试 |
| 删除/隐私 | 删除子题使旧会话只读，不能重建；被排除/人工改写的事件不复活。备份恢复使旧提议失效，明确重新载入清除待应用提议 | 删除子题、整次驳回墓碑、旧回应、备份与重开测试 |
| 后台与预算 | REVIEW有独立provider override；每次发送最多一次HTTP，失败手动重试；等待用户不占Worker | 共享ReviewRequest、Worker静态守卫、HTTP请求计数 |
| 原生UI | Lazy分项/对话/历史；中文手动编辑；有效裁剪对照；独立发送与应用、输入草稿；分页公式与减少动态效果沿用 | 编译/Lint与结构检查；没有真机截图或交互验证 |

请求不发送整库或跨题画像。当前核对输入总限80000字符，超限明确停止，不静默压缩历史；用户可继续手动核对。沿用8张/16MiB完整有效裁剪政策，单图12MiB，缺失停止且不回退原图。保留max原样发送、524288 token、单请求6000秒、4MiB可见正文、32MiB事件、64MiB传输、26MiB阶段artifact、24000字符物理分块与2400字符阅读分页。

确认不会自动改变数学真伪；用户原文/作者说明标为用户提供，AI规范要求解释数学分歧且默认不泄露完整答案。没有“自述看懂→独立正确/整章掌握”的奖励事件。程序校验、合成对话和模型复核都不是数学正确性保证。

## 迁移与兼容

Room4仍使用原records表，增加无删表的3→4迁移；RecordCodec/Migrations兼容schema1/2/3，新增dialogue/review_turn、任务会话绑定和分析稳定事件/来源信息。schema4备份保存对话/草稿/待应用/应用历史与历史图片引用。正常APK覆盖保持原provider ID、Keystore别名、包名与签名；备份恢复仍重配密钥、关闭自动联网、暂停任务。无清库或破坏性回退。详见[核对与schema4](DIALOGUE_AND_SCHEMA.md)。

## 实际验证

领域阶段i05-phase1-ready.log的188项与Android编译成功（2m21s）。恢复后i05-resume1-final.log用`:core:test --rerun`实际重新执行 **189 tests / 0 failures / 0 errors / 0 skipped**。旧156全部保留，新增33项：ReviewDialogueTest21、ReviewValidationTest9、ReviewHttpTest3；HTTP用例内部循环覆盖两协议/多轮/中断情况。

最终统一验证命令：

```bash
tools/build.sh :core:test --rerun :core:performanceFixture \
  :app:assembleDebug :app:assembleOptimized :app:lintDebug :app:lintOptimized
```

**BUILD SUCCESSFUL in 8m 3s**。debug Lint为0错误、9条GradleDependency提示；optimized为0错误、1条UnusedAttribute提示（profileable shell仅API29+生效，API26–28忽略）。未隐藏警告。

合成大库包含5000题、5000媒体、5000事件、60知识；最终宿主JVM索引构建119ms，100次消息变化0次索引重建，数据见 `core/build/test-results/test/TEST-cn.shishu.core.LibraryProjectionTest.xml`。合成备份夹具生成并通过检查；没有导入手机。该时间不是手机帧率或内存验收。

旧断言仅因schema升级修改5处，分布4文件：BackupTest未来4→5；KnowledgeMigrationTest当前3→4及未来4→5；CaptureMigrationTest与CropPayloadBackupTest期望3→4。未删除安全断言。最初版本预期失败和Companion导入编译错误均有日志，已修复；见PROGRESS。

运行日志均保留在未跟踪的.orchestration：

| 日志 | 实际结果 |
|---|---|
| i05-domain-tests.log / i05-dialogue-ui.log | 183项通过；后者含Android编译，2m7s |
| i05-scope-regression.log / i05-phase1-ready.log | 187及188项通过，Android编译成功 |
| i05-delivery.log | 中间188项、性能夹具、双构建/双Lint成功，10m18s；不是最终包 |
| i05-release-final.log | 189项及性能夹具成功，Android构建中用户误停宿主命令；无完整构建成功标志 |
| i05-resume1-final.log | 原会话恢复后的最终统一验证：189项、性能夹具、双构建/双Lint成功，8m3s |
| i05-resume1-package-debug.log | 最终debug打包、包内容/zipalign/签名/隐私检查通过，六份旧包哈希与证书核验通过 |
| i05-resume1-package-optimized.log | 最终optimized打包、包内容/zipalign/签名/隐私检查通过，15项负向DEX守卫通过；仅诊断保留 |

最终运行 `tools/package_debug.sh --existing` 和 `tools/package_optimized.sh --existing`，均成功。三个静态检查器 `check_background_architecture.py`、`check_capture_architecture.py`、`check_dialogue_architecture.py` 通过；源码和两个最终APK的凭证/隐私扫描通过，未打印凭证。文档本地链接、打包脚本语法和 `git diff --check` 检查通过。

## 产物

两包均为 `cn.shishu.study / 0.4.0 / code5 / min26 / target34`，使用原本地debug测试签名。

| 最终APK路径 | 字节数 | 用途 |
|---|---:|---|
| `dist/0.4.0/MathStudyApp-0.4.0-debug.apk` | 19,028,791 | **默认交付** |
| `dist/0.4.0/MathStudyApp-0.4.0-optimized-local.apk` | 2,312,999 | **仅供后续诊断，暂停推荐使用** |

SHA256：

```text
c78e0be854177f4b1b9ad5a3f8b62dcdc4b321e78a7487d1ca4e91f8b6ea7d7b  MathStudyApp-0.4.0-debug.apk
83d976a40f90d6eb3ac7a1650a431c5c801a851e10b7f59b75bf2078e013a4bf  MathStudyApp-0.4.0-optimized-local.apk
```

两包与旧包证书一致，证书SHA256：

```text
d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae
```

包检查确认12个提示词、离线数学资源、Room/Worker/核心序列化类及签名/zipalign；debug含27113个DEX定义，optimized含4148个DEX定义及3个精确验证的R8兼容桩。15项负向DEX守卫通过且未改变APK字节。这些静态结果不能证明optimized已解决启动故障。

目录同时保存 `.sha256`、`signature.txt`、`signature-optimized.txt`、`upgrade-signature.txt`、`optimized-mapping.txt.gz`、`optimized-comparison.txt`、`OPTIMIZED-DO-NOT-RECOMMEND.txt` 和安装说明。0.1.0、0.2.0、0.2.1、0.3.0双包及旧 `dist/MathStudyApp-debug.apk` 共六份APK均保留，`sha256sum -c .orchestration/i05-old-apk-sha256.txt` 全部通过。APK、日志、mapping、密钥、SDK/缓存不入Git；未安装、发布或push。

## 未验事项

没有设备/模拟器或Android instrumentation。真机核对UI/键盘/大字暗色、退出重开/系统回收/锁屏取消、0.3.0覆盖升级/Room/KeyVault、optimized的R8运行、真实内存及帧率未验；宿主SQLite重开不等于Android Room迁移。未调用真实模型，真实题图识别、多轮数学纠错质量、100分钟请求存活或最大输出额度未验，不宣称准确率。

用户可自行覆盖安装默认debug包后，用合成资料核对：低置信→单字修订、老师批注、只否定一条错因、冲突解锁、多题归属、未应用离开重开、请求中追加/重裁、记忆关闭/排除/删除、取消/失败恢复、备份恢复旧提议失效。真实数学与识图仍需人工复核。安装步骤见[INSTALL.md](INSTALL.md)；旧验收报告保持原样。第五轮交付完成后停止，未开始优化包崩溃修复或后续数值掌握功能。
