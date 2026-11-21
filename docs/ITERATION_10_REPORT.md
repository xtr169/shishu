# 拾数 0.6.1（versionCode 9）交付记录

## 用户可见变化

1. 首页选类、手输、拍照/相册草稿和题库统一为**错题 / 笔记 / 收藏**。课堂与一般笔记都写入 `NOTE`，不是给两种记录起相同的名字。普通笔记默认来源“补充”、原因“笔记”；可改为来源“课堂”、原因“课堂重点”，并单独搜索或组合筛选。笔记的例题、公式正文、我的过程、教师批注、原图与裁剪仍分别保留。整理与逐题核对不会因例题产生错因候选或掌握事件。
2. 设置 → **按任务覆盖**直接显示请求使用的完整 `Provider.model`。“跟随默认 · 模型 ID”随默认配置改变；明确覆盖绑定所选配置的完整内部 ID。配置序号与名称帮助区分重名同模型，长 ID 可换行，不显示内部 ID 或端点。删除覆盖目标回到动态跟随，删除最后一个配置显示未配置。未更改请求协议、能力或预算，也未更改多题核对、重试或计费规则。

## APK 与来源

输出目录：`dist/0.6.1/`。Android 8.0/API26 起，`cn.shishu.study`，target 34。请优先使用普通版；安装前自行核对同目录 `.sha256`，已有资料先备份，不卸载或清数据。详见 `INSTALL.md`。

| APK | 字节 | SHA256 |
| --- | ---: | --- |
| `MathStudyApp-0.6.1-debug.apk`（普通版） | 18,822,249 | `8cad847b5dfbc28a471d9ea62345b4da2c207daf99dcd25223025ddde7141ea8` |
| `MathStudyApp-0.6.1-optimized-local.apk`（可选保守小包） | 3,614,950 | `18fd6121617325811a6e00f87f8c736529d9b4efd574e4f3ffa8b4e52cae8fc9` |

- 两包均从本地 `fix/notes-model-ids` 的干净源码提交 `abf6fbd861c32fa54019a9468e73f8af241e2918` 构建。193 个版本化业务/构建输入聚合 SHA256：`6d44453e454ea67338eb609f0494863b90bd42683d56ee4b58e02e9fd52f2e9a`。文档交付提交另记在新目录 `delivery-commit.txt`。
- JDK17、项目 Gradle 8.10.2 / AGP 8.7.3、官方 SDK34 android.jar（SHA256 `6cea1df3efb77103ac3e2beb9bf4718964b0e0869ab16d39d29d5cbae1c147ad`）；ARM 构建辅助工具仍沿用项目兼容配置。两包原本地证书 SHA256 均为 `d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae`，不是商店发行签名。

## 实际验证

| 执行项 | 结果 |
| --- | --- |
| `tools/build.sh --offline :core:test --rerun :app:assembleDebug :app:lintDebug` | 成功。37 个 JVM 测试类、282 项，0 失败 / 错误 / 跳过；275 个原有测试名均在 JUnit XML 中，新增 7 项。普通版 Lint 0 错误、0 警告。 |
| 笔记回归 | 当前三个可写类别、解码别名、可选默认值、切换草稿、核心/题库索引与标记筛选、编辑公式与裁剪图片的备份往返、笔记单题/多题忽略编造的错因。 |
| 任务绑定回归 | 同名同模型、内部 ID 前四位相同仍能分别选取与持久化。7 次环回 MockWebServer 请求逐次核验端点、凭证、实际 `model`、协议字段和预算；另验编辑、跟随/覆盖、删除默认/覆盖与无配置。 |
| `tools/build.sh --offline :app:assembleOptimized :app:lintOptimized` | 同一源码成功，R8 与资源裁剪实际执行。Lint 0 错误、1 条 `UnusedAttribute`：profileable shell 从 API29 起生效。 |
| 两个 `tools/package_*.sh --existing` 及产物复核 | zipalign、apksigner、APK/DEX、14 个启动入口、25 个启动与 9 个知识资源负向用例、五项架构及隐私守卫通过。两包与各自 assemble 输出逐字节相同；13 份提示词和离线数学资源与源码一致。 |
| 保守小包 | 保留 `-dontoptimize` / `-dontobfuscate`，允许代码及资源裁剪。35 个桩/DEX 负向用例通过；R8 DEX marker 与归档 mapping ID `1f23548` 匹配，五份压缩裁剪报告与本次构建输出一致。 |
| 保全 | 旧交付清单 `preserved-dist.sha256` 共 163 份，打包前后均通过。含 `dist/0.6.0-optimized-candidate1/`、旧 APK 及旧 mapping；未用旧产物冒充新包。 |

详细日志仅在 `.orchestration/i10/`：`debug-build.log`、`debug-package.log`、`optimized-build.log`、`optimized-package.log`、`test-inventory.json` 和两份 `*-artifact.json`。

## 边界

未执行 Android ART、真机、模拟器、安装/升级、Room/Keystore 设备验证、实拍/个人图库或真实提供商请求。界面编译与合成测试不能代替设备上的排版、交互和冷启动验收；可选小包不代表历史优化版启动问题已修复。本轮没有专门的旧安装迁移或兼容承诺，未清库、未安装、未发布或推送。
