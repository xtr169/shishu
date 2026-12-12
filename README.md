# 拾数 / MathStudyApp

面向中国高中数学学习的本地优先原生 Android 应用。中文 UI，Compose + Room，图片保存在本机；在线 AI 由用户配置提供商与密钥。

当前源码版本 **0.8.1（versionCode 12，待宿主验收发布）**。首页以拍题为主，题库、知识、复习、整理进度和设置在左菜单。一次收录一份本地回执：从原始页可以直接找到刚存的子题，不必经过任务历史。

题干、笔记、作答与讨论在原页面连续显示。正常行内公式随文，独立式上下留白，只有超宽公式需要在式内横滑。离线原生排版支持常用高中 LaTeX 子集，不支持或验墨失败的公式保留原串，不影响继续阅读。浏览不会请求模型、修改资料或自动揭示参考答案。详见[本轮说明与证据边界](docs/iteration13/inline-reader.md)。

## 使用

1. **拍题：** 首页「拍题收录」→ 拍照并框出有效范围 →「使用此范围」→「完成收录」。相册与手输是同页的次要入口。返回保留有内容的草稿，只有明确完成才允许调度。没配模型、没网、没授权也能在本机保存和查看；不默认展开答案。
2. **看结果：** 已授权时完成收录，直接打开回执中的各题，或在题库按印刷题号搜索。不需要勾选或批准。发现错行才从原页或题内点「修订」：改原文、作者、题目归属或题号。未辨明的段落留在原页；旧的「保存已选」仅供手动整理未明范围。默认采用不等于数学正确或独立做对。
3. **看知识：** 已授权的收录用同一份整理响应建立或复用知识关联，不需要再启动一次 AI。点资料的节点可看关联资料。遇到移动、合并、归档等目录建议，可单独看影响再决定；拒绝或稍后再看不会撤销已存正文。仍可人工新建或编辑目录。
4. **模型是可选的：** 左菜单 →「设置」，填写自己的 HTTPS 提供商、协议、模型 ID、Key、思考强度并明确开启自动整理。已有任务覆盖按真实配置发送；`max` 不静默降档。Key 由 Android Keystore 保护，不进备份。后来开启授权不会扫描旧笔记补传。
5. **记笔记和复习：** 错题、笔记、收藏可区分检索；课堂例题不会自动成为薄弱点。复习按当前时间预算选题。辅导、折叠的答案、人工修订、学习记录和带来源的记忆保留；浏览、转录、目录调整都不是独立做对或真实方法尝试。
6. **看实际方法：** 在题目的「学习记录」查看「本次实际使用」。开启记忆和方法观察后，一次整理即可从可核验的学生步骤留下观察，无须逐题打卡。可以看引文、纠正或否定；提示情况不明不计分。设置中可单独关闭，不影响原文和题库。

默认采用和修订的步骤与限制见[第 05 项说明](docs/iteration12/05-defaults.md)；已发布 0.7.0 的操作见[当时的四条路径](docs/ITERATION_11_FLOW.md)。

## 后台执行边界

WorkManager 唯一任务、网络约束、单并发、阶段检查点，超过300秒或32768 token的配置属于长请求，失败后等待手动重试；任何超时也不自动重发。本次收录请求从标记可能已发送起不自动重发；其他类型任务的可重试网络错误每阶段最多3次；核对每次发送仅一次请求，任何失败均需手动重试。长网络任务使用 dataSync 前台执行和处理通知；通知有回到应用和取消入口，通知权限在后台任务页说明后由用户请求。

退到桌面/离开页面不会主动取消任务。划掉最近任务一般不等于强行停止，但厂商可能另有限制。系统内存回收后由调度器/重开应用恢复；**强行停止、省电策略和系统配额不能保证继续运行**。重开核查未完成任务，显式取消不复活。API不支持逐 token 续传，未完成阶段可能重发并再次计费，已保存阶段复用。

获取模型列表/提供商能力测试使用编辑页协程，离开编辑页取消，不属于学习队列。端点改变会取消旧请求并阻断过期回调。能力测试仅主动点击后发起，128 token / 30秒，绑定精确配置；接口接受参数不证明中转内部执行强度。

新建配置默认524288 token / 90秒，已有配置和旧备份缺省不变。一键长思考回填524288 / 6000后需保存。单次请求总等待最多6000秒，建连20秒、写入30秒；多轮任务可以累计更久，仍受Android及网关限制。

可见正文4 MiB UTF-8、单SSE事件32 MiB、传输64 MiB；到限保留已解析部分并标记不完整。长文随页面竖滑读到末行。token不是字数、上下文或effort；服务端可能计入隐藏推理，也可能拒绝高额度。输入上下文仍限80000字符，超长自动修订保留全文待人工核验，不重新生成。

## 下载

在 [xtr169/shishu → Releases](https://github.com/xtr169/shishu/releases) 下载正式版的 **Release APK**。`v0.8.0` 也只提供 `MathStudyApp-0.8.0-release.apk`。本次 `v0.8.1` 须待独立验收，公开后在「拾数 0.8.1」下载唯一附件 `MathStudyApp-0.8.1-release.apk`，与发布正文中的 SHA-256、versionCode 12 核对。

Release 不可调试，无 Debug 专用 Compose 工具，不是历史 optimized。公开页不提供 Debug、校验旁件、构建信息或安装文档附件。更新前先导出不含 Key 的备份，按[安装说明](docs/INSTALL.md)核对文件和证书。

| 版本 | 说明 |
|---|---|
| [v0.7.0](https://github.com/xtr169/shishu/releases/tag/v0.7.0) | 历史正式版，学习流程重构 |
| [v0.6.1](https://github.com/xtr169/shishu/releases/tag/v0.6.1) | 笔记显示真实模型 ID |
| [v0.6.0](https://github.com/xtr169/shishu/releases/tag/v0.6.0) | AI 知识层级 |
| [v0.5.0](https://github.com/xtr169/shishu/releases/tag/v0.5.0) | 方法掌握程度曲线 |
| [v0.4.1](https://github.com/xtr169/shishu/releases/tag/v0.4.1) | optimized 启动兼容诊断 |
| [v0.4.0](https://github.com/xtr169/shishu/releases/tag/v0.4.0) | 分析澄清流程 |
| [v0.3.0](https://github.com/xtr169/shishu/releases/tag/v0.3.0) | 滚动性能与拍题收录 |
| [v0.2.1](https://github.com/xtr169/shishu/releases/tag/v0.2.1) | 提供商设置与长思考 |
| [v0.2.0](https://github.com/xtr169/shishu/releases/tag/v0.2.0) | 学习画像 v2 |
| [v0.1.0](https://github.com/xtr169/shishu/releases/tag/v0.1.0) | 首个可安装版本 |

标了 Pre-release 的两个不要默认下载：[v0.6.0-opt-cand1](https://github.com/xtr169/shishu/releases/tag/v0.6.0-opt-cand1) 是优化包候选，历史 optimized 包有过启动即崩、根因未定位的问题；[v0.8.0-wip](https://github.com/xtr169/shishu/releases/tag/v0.8.0-wip) 只有源码，没有安装包。

包名 `cn.shishu.study`，Android 8.0 / API 26 起。证书不符或系统拒绝更新就停止；**不卸载、不清数据、不强制降级**。

## 构建与交付

标准环境：JDK17、Android SDK platform34 / build-tools34.0.0。此 ARM/proot 宿主使用项目局部兼容工具链，详见 [构建说明](docs/BUILD.md)。

```bash
tools/build.sh --offline --no-build-cache --rerun-tasks :core:test :app:testDebugUnitTest :app:testReleaseUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug :app:lintRelease
python3 tools/verify_inline_reader.py
python3 tools/test_dual_release.py
tools/package_debug.sh --existing --rehearsal i13local
tools/package_release.sh --existing --rehearsal i13local
```

仅宿主验收后在 `dist/0.8.1/` 本地归档七件，两包来自同一干净提交。无原项目签名身份不能发包。见[复跑与发布门槛](docs/BUILD.md)。未做设备冷启动或覆盖升级，不据此宣称旧 optimized 闪退已解决。

本项目不自动安装。APK 不推进 Git 历史，而是作为 Release 资产发布。SDK、缓存、密钥和私有资料不入 Git。第一版31项历史测试只证明当时手动整理/单题记忆等核心行为，不能证明第二轮自动化或视觉体验，历史记录在 [第一版报告](docs/TEST_REPORT.md)。

## 数据与隐私

Room/schema1→2→3→4→5→6→7 显式迁移，旧题图、来源、关联、事件、提供商ID、偏好及 Keystore 文件保持。旧版图片需先裁剪或明确整图，才能再次上传。备份读取 schema1–7；新备份包括收录回执、当次有效范围和已存子题身份，保留核对会话、待应用提议与修订历史，并完整保存目录/交叉入口/方法尝试/算法版本及结构提案/revision/归档历史，包含原图、派生图、人工片段及待完成草稿，拒绝未来版本、危险路径、损坏附件或无效引用，详见[收录与schema3](docs/CAPTURE_AND_SCHEMA.md)。

旧安装不会清空；仅精确识别且无引用的旧预置可离线预览后确认归档。已编辑、已使用或来源不明的节点保留，旧ID/证据不变，旧备份不能悄悄复活本机已归档身份。

备份默认不含 Key；恢复会替换当前题库，需明确确认，失败保留原资料。恢复的提供商需重新配置密钥，自动联网关闭、未完成任务暂停，不悄悄重发备份中的付费请求。直接 APK 覆盖更新保留原提供商ID和加密密钥，与备份恢复是不同路径。

图片每次导入最多12张、原图最多25MiB；网络最多8张、有效图单张12MiB/合计16MiB，超限明确停止，不省略图片。原图留在本机，网络使用确认后的独立PNG，缺失时不回退原图；整图也需明确选择。裁剪预览≤1600边长/150万像素、输出≤4096/800万像素，异步分区采样；需在手机核对数学文字清晰度。

备份压缩/解压总量最多256MiB，data.json最多64MiB。大输出分块落库，事务只写变化行；短输出约1.5秒、长输出15秒检查点，结束立即刷新。当前仍使用个人规模内存快照，5000题合成索引测试不是手机内存或帧率验收。数学规则检测、证据引用校验、模型复核都不等于严格正确性保证。

## 文档

- [0.7.0 交接设计](docs/design/STUDY_FLOW_0_7.md) · [使用路径与实际取舍](docs/ITERATION_11_FLOW.md) · [验收结果](docs/ITERATION_11_REPORT.md)
- [第十轮历史交付](docs/ITERATION_10_REPORT.md)

- [第八轮范围](docs/ITERATION_08.md) · [交付报告](docs/ITERATION_08_REPORT.md) · [AI结构协议](docs/AI_KNOWLEDGE_PROTOCOL.md)

- [第七轮任务](docs/ITERATION_07.md) · [交付报告](docs/ITERATION_07_REPORT.md) · [方法估计算法](docs/METHOD_MASTERY.md)
- [第六轮兼容报告及未解限制](docs/ITERATION_06_REPORT.md)

- [第五轮任务](docs/ITERATION_05.md) · [交付报告](docs/ITERATION_05_REPORT.md) · [核对、失效与schema4](docs/DIALOGUE_AND_SCHEMA.md)

- [第四轮任务](docs/ITERATION_04.md) · [交付报告](docs/ITERATION_04_REPORT.md) · [性能](docs/PERFORMANCE.md) · [收录与schema](docs/CAPTURE_AND_SCHEMA.md)
- [第三轮任务](docs/ITERATION_03.md) · [第三轮交付报告](docs/ITERATION_03_REPORT.md) · [安装说明](docs/INSTALL.md)
- [第二轮任务与验收](docs/ITERATION_02.md) · [交付报告](docs/ITERATION_02_REPORT.md)
- [视觉与模型设计](docs/ITERATION_02_DESIGN.md) · [静态页面设计示意（非截图）](docs/design/iteration02-layout.svg)
- [架构](docs/ARCHITECTURE.md) · [提示词与记忆](docs/PROMPTS_AND_MEMORY.md)
- [开发进度](docs/PROGRESS.md) · [升级与后台验收](docs/UPGRADE_AND_BACKGROUND.md)
- [产品基线](docs/PRODUCT_REQUIREMENTS.md) · [第三方资源](docs/THIRD_PARTY.md)
