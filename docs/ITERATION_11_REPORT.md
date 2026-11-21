# 拾数 0.7.0 普通包验收记录

**交付：普通 debug APK，versionCode 10。** 已在 ARM 宿主实际完成构建、核心测试、Lint、APK 检查和签名延续核验；没有把 0.6.1 产物计入本版。安装见 [INSTALL](INSTALL.md)，典型操作见[学生使用路径](ITERATION_11_FLOW.md)。

| 可核对的交付信息 | 结果 |
|---|---|
| 文件、精确大小 | `dist/0.7.0/MathStudyApp-0.7.0-debug.apk`，**18,919,101 字节** |
| APK SHA-256 | `b661c9fde1f17a1a3628e71fa78375b476e41a2207bf6efb72fa0f435a6488b6` |
| 源码基线、分支 | `556ede8a290831a1db0750639bcfab7a6e10d449` → 本地 `refactor/study-flow` |
| **实际构建源码提交** | `9a17accbd6ee79332aadda3da336aebf5b860869`；构建前、打包和最终源码审计时工作区均干净 |
| 构建源码 SHA-256 | `eccf47ff2188cbed057ea5d311d941b3b91b3c2bae3288dd5656380248c18d10`；从该提交导出的 204 个已跟踪构建输入按 `record_build_info.py` 口径独立复算，与 `build-info.json` 一致 |
| 平台和工具链 | JDK `17.0.20.1`，Gradle 8.10.2，AGP 8.7.3；官方 SDK Platform 34，`android.jar` SHA-256 `6cea1df3efb77103ac3e2beb9bf4718964b0e0869ab16d39d29d5cbae1c147ad`。ARM 本地 build-tools 兼容组合见 [BUILD](BUILD.md)，不是整套官方 ARM 工具 |
| manifest、签名与对齐 | `cn.shishu.study`，`0.7.0 / 10`，min26 / target34，debug；`apksigner verify --verbose --print-certs` 通过，v2、1 个签名者。证书 SHA-256 `d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae`；`zipalign -c 4` 通过 |
| 旧交付 | 16 份已有 APK 的签名和原摘要核对通过；宿主 `preserved-dist.sha256` **189/189** 项复验通过，未动旧分支和旧交付 |

本报告是**构建后的独立文档提交**，不是重新构建的源码版本。可用 `git log -1 --format=%H -- docs/ITERATION_11_REPORT.md` 查报告提交；APK 的归属请以上表源码提交及 `dist/0.7.0/build-info.json` 为准。

## 实跑命令与结果

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
tools/build.sh :core:test --rerun :app:assembleDebug :app:lintDebug
tools/package_debug.sh --existing
sha256sum --quiet -c .orchestration/i11/preserved-dist.sha256
(cd dist/0.7.0 && sha256sum -c MathStudyApp-0.7.0-debug.apk.sha256)
```

- Gradle：**BUILD SUCCESSFUL，4 分 11 秒**；52 个 actionable tasks（执行 22，30 个 up-to-date）。JUnit XML：**42 个测试类、302 项，失败 0、错误 0、跳过 0**。逐名比对基线源码中的 282 个 `@Test`，全部出现在最终 XML。
- Android Lint：**0 错误，10 警告**。其中 9 条为依赖版本提示，未为消除提示而更换锁定工具链；1 条 `MutableCollectionMutableState` 对应回执多选列表，其增删均替换整个列表引用而非原地修改。Lint 成功不是设备视觉验收。
- APK 内：27,707 个 DEX 类定义，普通包无 R8 平台桩；验证 Room、Worker、收录/导航等序列化器、13 个提示词及离线公式资源。14 个实际启动 DEX 入口签名、25 个启动负例、22 个知识/收录资源、序列化器与测试夹具负例通过。这里检查字节与接线，没有执行 Android 启动。
- 收录、后台、逐项核对、方法掌握、知识结构 5 项生产架构守卫及源码/APK 隐私扫描通过。合成用例和预览可审阅，不写入用户题库；测试服务与 JVM 测试类未打入普通包。签名私钥、开发凭证、真实学习数据、SDK 和 APK 不入 Git。最终包与 Gradle debug 输出字节哈希一致。
- 日志和复算输出（本地忽略目录）：`.orchestration/i11/impl-07-release.log`、`impl-07-package.log`、`impl-07-audit.json`；产物目录含 `signature.txt`、`upgrade-signature.txt`、`debug-startup-audit.json`、同名 `.sha256` 与中文安装说明。

## 合成流程复验

测试中的题目、图、提供商和尝试全为合成。HTTP 计数来自环回 MockWebServer；走 `AnalysisPipeline.request`、请求阶段标记、有效响应检查点、重读、`TaskResults.finish` 和收录投影，**没有启动手机上的 WorkManager**。界面读写用这些生产动作，不用独立演示库替代。

| 验收点 | 实际断言与边界 |
|---|---|
| 空库 → 知识 → 找回来源 | 第一次合成资料建立「函数 → 单调性」并填入正文；第二份手写笔记复用同一节点，文字不被覆盖。两份合计 **2 次请求、2 个节点**；两侧链接一致；有效学习事件及方法尝试为 0。查看投影没有追加请求。不是实时识图的命中率。 |
| 5／6／7 部分保存 | 整页 **1 次请求**。回执先有 3 个稳定目标而本地只有原页；存 5、6 后按各自 ID 打开第 6 题，查到对应正文与来源。剩余 7 分别走保存或跳过，原页加子题分别为 **4** 或 **3** 条资料，整理任务均结束；未知归属的作答、批注未复制。重复保存不产生第二份历史。 |
| 目录与正文无先后审批 | 混合新增、移动及目标关联的危险批，在正文优先、目录优先、拒绝、人工改目录四种分支中均各 **1 次请求**。不同意不先建一半；条件不足的同意还不是应用；旧影响签名不能代替当前确认。另测安全但等待子题的关联，正文保存后自动落边，不要求点批准。目录子对象不合法时清楚正文仍保留；整包截断不能应用。 |
| 本地笔记与费用 | 无授权只建本地回执，以后开授权不补发；已授权但未配好、离线均 **0 次**。从未发出的等待项恢复配置和网络后 **1 次**。模拟「可能已发」后进程中断，失败原因不被只读/未改编辑覆盖，旧租约回调失效，只有显式重试才向假服务再发。不能据此承诺服务商的计费结果。 |
| 原子性与恢复 | 宿主 SQLite 在写下第一道子题后注入失败并回滚，重开仍是原快照；两个并发保存命令串行提交，结果只有两道选中子题和一条应用历史。重裁产生新回执，旧目标不能写新图；旧媒体可找回。实际 ZIP 写入/校验/解包保留部分回执和附件摘要，恢复关闭授权、暂停未完成任务，不复活人工移除关联、排除事件或失效提案。 |
| 返回与待办 | 直接测 Compose 使用的 `StudyNavState`：根之间不压访问史，先关抽屉，详情按原栈返回；搜索、分类、学习状态、时间筛选和滚动索引/偏移序列化重建，迟到滚动回调不覆盖新筛选。裁剪期间的通知延期并去重，已删目标可返回；系统导入对应原会话且重复回调不重复导入。只读导航不调用开始编辑。 |

本轮五个新增测试套件：`IntakeReceiptTest` 2、`IntakeBodiesTest` 2、`IntakeFlowTest` 7、`IntakeStorageTest` 5、`StudyNavTest` 4，共 **20 项**。另外 282 项既有核心用例一起运行；其中原本依赖「只碰非正文字段就暗中建子题」的用例现在显式先存题，保留后续错因/证据断言。权限、超时、输出上限、高中数学提示规则、备份负例和旧版兼容没有以删测试替代。

### 两道不同题与实际断连

打包后从相同业务源码另跑 [DeliveryIntakeTest](verification/README.md) **2 项**（另一个 Test 任务，**不计入**上面的 302 项）。`tools/build.sh --offline -I docs/verification/intake.init.gradle :core:intakeVerification` 成功，1 分 5 秒；`core/build/test-results/intakeVerification/` 记录 2 项，0 失败/错误/跳过。

- 第一份是真正走图片输入的合成题。生成 24×12 原图，确认 12×12 范围，检查 HTTP 包含派生 PNG 的字节编码、不含原图编码。第二份是不同的 QUESTION，不是第一份重复请求。服务计数从 **1 → 2**；复用了「函数 → 单调性」，节点侧见两份资料，两道题都能按 ID 反查该节点；打开知识、保存/恢复导航、返回仍为 **2**。学习事件和方法尝试仍为 0。
- 将任务预算设为 301 秒，让本机服务**收到请求后主动断开**。此时服务实际收到 **1** 个请求；任务失败、恢复快照、试图自动领取后仍为 **1**；显式「重试」成功后为 **2**。这是环回断连试验，不是让服务真实运行 301 秒或核对服务商账单。
- 日志 `.orchestration/i11/impl-07-loopback.log`。补充脚本/测试仅在 `docs/verification/`，未修改 APK 或任何已核验的构建输入。首次自动正文与安全目录的实际快照提交边界、失败后本地重放的条件见[流程取舍](ITERATION_11_FLOW.md)，未模拟手机物理断电。

## 使用与未实测项

- [四条学生实际路径与设计取舍](ITERATION_11_FLOW.md)：拍题、分次存子题、找已存结果、看目录建议。回执不充当另一层审批。清晰单题预计 3 次 App 操作；5/6/7 示例的 10 次包括打开第 6 题并返回。不是设备录制数据。
- 在 Android 源中编译了 3 个合成 Compose 预览：首页 360dp 浅色、首页 360dp/1.5 倍字体深色少动效、360dp/1.5 倍字体深色的已存子题回执链接。没有可运行的宿主布局渲染器或现成设备测试设施；**未渲染截图、未运行 UI instrumentation、未测 TalkBack、手势、相册回调、真机冷启动或帧率**。通过状态机/编译不能证明实际小屏无任何遮挡。
- 没有连接用户设备、读取私人题图/学习库、真实联网发题、验证云端识图/数学质量，或做 ART、Room/Keystore 覆盖升级实测。程序规则和模型复核不是数学正确性保证。仅交付普通 debug；没有构建或推荐本版小包，也不声称定位了旧 optimized 的设备启动故障。
- 仅本地 Git，无推送。宿主方案原件 SHA256 `1495232812b799970f4716bd55b5e4f83c2e419c7d935617fc2768d9a7c4bc1b`；[入库的交接全文](design/STUDY_FLOW_0_7.md)只在文件末尾补了换行。不能交叉证明身份的旧记录以旧资料/核对记录保留，不虚构旧子题数、不自动补传。
