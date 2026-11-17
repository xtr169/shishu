# 第三轮交付报告：0.2.1 / versionCode 3

日期：2026-11-17。分支：`fix/provider-settings-long-reasoning`。本轮只修正模型配置交互、长请求和大输出可靠性；没有操作手机、安装、发布、push、递归启动Codex或发送真实模型请求。只使用本地MockWebServer、合成资料和虚拟时间。

## 已实现的行为

| 项目 | 本轮实现 | 验证边界 |
|---|---|---|
| 模型选择 | 设置页仅模型ID及获取/选择操作；独立Dialog固定标题、搜索、结果数，限定列表高度、LazyColumn内部滚动；详情可复制完整ID；选中回填并关闭，保存仍需明确操作 | 编译通过；81/501/1001/1500候选搜索、1200候选真实本地HTTP测试；未做Compose设备交互/大字号截图 |
| 候选规则 | 大小写无关substring、去重、稳定排序、精确ID；不根据别名猜官方能力；最多10000个有效候选，省略数量显式提示；列表HTTP上限8 MiB，超限明确失败，可手输 | 排序、末尾匹配、无匹配、越限和自定义ID测试 |
| 端点变更 | 获取使用编辑中的URL/协议/key；空key使用原provider已有key；变更取消旧请求、清列表、递增代次；返回编辑页时取消短请求 | RequestGuard过期/取消测试及代码审查；没有真实端点调用 |
| 思考档位 | 删除支持列表输入与membership硬校验；不指定/none/minimal/low/medium/high/xhigh/max仅选一次；两协议原样发送，未指定不传；旧字段兼容读取 | 请求序列化、旧配置缺省和未知枚举拒绝测试 |
| 接口测试 | 主动点击后128 token / 30秒，使用当前编辑值；接受/参数拒绝/其他失败未确认；精确URL+协议+模型+effort+图片工具声明绑定，配置/密钥变更失效；保存时才持久化 | 配置匹配测试及HTTP错误测试；真实接口接受不证明中转执行强度，小预算失败也不能判定不支持 |
| 数值 | 128..524288 token、10..6000秒统一策略；524288进入两协议真实Mock请求；没有旧上限clamp | 下界/上界/越界/Int极值、Long预算、客户端超时对象测试 |
| 大输出 | 移除80k正文/partial/checkArtifact静默剪裁；HTTP/SSE保存可见前缀，截断/断流不冒充完整；阶段→消息→备份不丢失正文 | 超过旧80k字符及2 MB合成正文贯穿双协议、双传输、SQLite重开及备份往返 |
| 长文存储/阅读 | 24000字符物理分块行、旧行兼容、事务增量写入、缓存未变记录；长文每页2400字符、跳页/原文；复核全文保存 | 宿主SQLite重开、记录复用/缩短、缺块、Unicode分块分页测试；未验Android CursorWindow及手机内存峰值 |

## 默认值、兼容与签名

`Provider`反序列化缺省保持2048 token / 90秒，原有已保存配置不在升级时被覆盖。只有UI新建工厂赋值524288 token，超时仍90秒。一键长思考回填524288 / 6000，明确保存后才生效。已有`effort=max`即使旧`supportedEfforts`为空或只写high也能使用，未知枚举仍拒绝。旧自由文本capabilityReport保留读取，但不当作当前配置测试证据。

包名`cn.shishu.study`、原`.toolchain/debug.keystore`、provider ID、KeyVault别名不变。Room schema2的records表不变，保持1→2迁移，不清库；读旧普通行和新分块行。备份仍读schema1/2，新增字段均有缺省。不能把新版内部数据库交给旧版降级读取。备份恢复沿用原来的替换确认/重配key/暂停任务规则；正常APK覆盖不经过恢复重映射。

## 时间与重试语义

- `timeoutSeconds`是**每一次模型HTTP请求的总等待上限**，包括首字节等待、流式空闲与正文接收；call/read都使用该值，连接20秒、写入30秒独立。
- Agent最多4轮请求、6次工具调用，数学规范修订最多一次；本地工具仍2秒。Agent保护预算为provider单次预算×（4轮＋适用任务1次修订）＋30秒本地余量。
- Worker REQUEST根据任务种类选一次请求或Agent预算，再加60秒；CHECK使用CHECK覆盖provider的实际预算＋60秒。APPLY为60秒本地操作。已移除300秒/330秒硬截止；多请求整任务不是只允许100分钟。Worker领取任务时原子捕获配置与输入快照，外层预算和实际请求读取同一份配置；编辑在下一阶段/新任务生效。
- 调度只派队首；旧已调度的竞争Worker取锁失败立即退避，不在未升前台时长期等待互斥锁。开始实际阶段后才计预算。仍用WorkManager2.9.1、dataSync前台服务、显式通知取消，页面关闭不取消学习任务。
- 配置超过300秒或32768 token，网络失败、超时及进程恢复都等待手动重试；任何短配置超时也不自动重发。其他短请求临时网络/429/5xx最多3次，参数400/422不重试、不降档。无token续传，重试可能再次计费。
- 已等待时间在UI本地更新，数据库只保存开始时间/真实阶段；不显示虚假百分比或隐藏推理链。

客户端预算不绕过服务端网关、Android作业/前台限制或厂商省电。目标SDK仍34；未来target35+的Android15 dataSync累计限制和Android16长Worker配额需要设备验收。多轮理论预算甚至可能超过系统允许时长。本轮没有等待100分钟，也没有证明锁屏100分钟存活。

## 输出、输入和内存预算

| 边界 | 上限/策略 |
|---|---|
| 单次可见正文、Message、checkArtifact、复核报告 | 4 MiB UTF-8（4,194,304字节） |
| 单个SSE事件/行 | 32 MiB；超过上限报错，保留之前已解析可见内容 |
| 单次响应传输 | 64 MiB；包含事件封装和隐藏/重复字段，不能拿它换算token |
| 序列化阶段artifact | 26 MiB，给正文JSON转义留空间 |
| JSON备份data.json | 64 MiB；清单仍8 MiB，媒体单个25 MiB，总压缩/解压256 MiB |
| 下一次请求文字输入 | 80000字符；工具参数8k、工具输出单次12k/合计24k、知识/事件/结构化题目限制不跟着扩大 |
| 可见快照/数据库 | 小正文约0.7秒快照/1.5秒落盘；长正文3秒快照/15秒落盘；成功、失败或取消收尾立即刷新已发布部分 |
| UI | 2400字符/页，Unicode边界不切坏；原文可复制、页码跳转；跨页公式可能需要原文核对 |

token最大预算不保证输出量，也不是上下文或effort；部分接口计入隐藏推理，模型/中转可拒绝或自行限制。因此**不保证接收完整524288个可见token**。超过正文上限保留合规前缀并报“不完整”；网络框架/无完整事件之前未解析的字节不作为可见正文保存。SSE停止原因length/content_filter、Responses incomplete、半截JSON都不能标记完成。

非SSE增量JSON读取设置深度48、节点100000上限，只提取协议可见文本路径；SSE也限制结构深度与节点。分块行防止单条payload过大，事务只写变化行，不每800ms清表重写。备份通过受限临时文件流式编码/解码，完成或失败后删除临时文件；仍持有个人规模快照，手机峰值内存和大量长回答积累未测。突然杀进程可能丢失最近未落盘片段，不承诺零丢失。

超长辅导不适合完整自动修订时保留全文、规则检查结论和“待人工核验”，不重发生成请求。工具后续上下文或CHECK全文超过输入预算会明确停止，已收内容/生成阶段保留。结构化整理、变式、记忆仍限制领域字段长度，过大/格式不符保存原始回应供任务页查看；这些原始回应不混入辅导历史。程序规则与模型复核都不是严格数学正确性保证。

## 实际执行记录

- 第一阶段：`tools/build.sh :core:test :app:compileDebugKotlin`，首次新增测试括号遗漏导致编译失败；修复后成功，89项，41秒，`.orchestration/i03-settings-fix.log`。
- 第二阶段：同命令，103项全部通过、Android编译成功，1分47秒，`.orchestration/i03-long-regression.log`。原79项保留；只把“未手填支持档位必须失败”改成“未声明仍能发max，未知枚举仍拒绝”，符合本轮新要求。
- 首次全量交付：`tools/build.sh :core:test :app:assembleDebug :app:lintDebug`，106项通过，3分55秒，`.orchestration/i03-delivery.log`。
- Unicode回归版本全量验证：107项通过，4分15秒，`.orchestration/i03-final.log`；Worker领取配置快照修正后assembleDebug/lintDebug再次通过（2分58秒，`.orchestration/i03-snapshot-final.log`）。
- 最终补充SSE原始字节预算（包括CRLF、注释与封装）回归，执行`:core:test :app:assembleDebug :app:lintDebug`成功，108项，3分42秒，`.orchestration/i03-wire-final.log`。

新增测试覆盖：两协议524288真实本地HTTP字段；6000秒call/read与建连/写入独立；虚拟350秒超过旧截止、四轮各5999秒、修订各5999秒、CHECK覆盖、6000秒到限及主动取消；超过2 MB双协议HTTP/SSE→partial→阶段→SQLite关闭重开→最终Message→备份；4 MiB限额前缀保留；9 MiB备份；400/422/504、延迟首块、流式间歇、断流/半截JSON；Unicode分页/分块/跨delta；CRLF与非ASCII原始响应字节上限；结束帧缺delta的length错误；非法Header与跨delta凭证回显脱敏；旧字段兼容、过期回调guard和证据配置匹配。

上述是JVM领域/真实本地HTTP/宿主SQLite测试。模型弹窗取消、键盘/大字号可操作性、后台锁与FGS是代码审查/编译/静态约束验证，不伪称做过Compose instrumentation或Android生命周期测试。

## 最终产物与验收状态

- `:core:test :app:assembleDebug :app:lintDebug`最终版本：108 tests / 0 failures / 0 errors / 0 skipped，成功（3分42秒，`.orchestration/i03-wire-final.log`）。
- Worker捕获配置快照后，`:app:assembleDebug :app:lintDebug`成功（2分58秒，`.orchestration/i03-snapshot-final.log`）。该修正也包含在上面的最终全量构建中，静态检查预算/请求使用同一快照。
- Lint：0 errors / 9 warnings，全部为GradleDependency升级提示；本轮保留已验证的SDK34兼容依赖，没有隐藏警告。报告：`app/build/reports/lint-results-debug.txt`。
- `tools/package_debug.sh --existing`成功，日志`.orchestration/i03-package-final.log`：apksigner、zipalign、包名/版本/min26/target34、11个提示词与离线公式资源、26585个DEX定义检查通过；无SDK基础类或LiveSmoke测试代码混入。
- APK：`dist/0.2.1/MathStudyApp-0.2.1-debug.apk`，18,423,790 bytes。
- SHA256：`07ab082dde9e67afb298f2cde781cc25d8434c8c555703354de51defc890623f`。
- 0.1.0、0.2.0保存的APK SHA256均与原记录一致；三版签名证书相同。证据位于`dist/0.2.1/upgrade-signature.txt`与`signature.txt`。
- 源码/新增文件/APK凭证与禁止产物扫描通过（`tools/check_privacy.py`），未打印任何凭证值；Git diff空白检查通过。安装说明见`docs/INSTALL.md`及dist同名副本。

已分阶段提交：`35de366`（模型设置/单一档位/请求参数），`7064620`（长任务预算与大输出闭环）。后续交付提交包含最终回归、版本、打包脚本和本文档；不push，APK/密钥/缓存/日志不入Git。

仍需用户自行真机验收：同签名覆盖与Keystore、模型弹窗键盘/暗色/大字号、长文公式/分页/峰值内存、锁屏/后台/通知取消/强停重开、真实提供商对524288和max的接受情况、100分钟等待与模型数学质量。没有设备截图或真实长请求记录，不虚构这些效果。
