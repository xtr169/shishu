# 09 · 同一提交的 Debug 与 Release

交付目标是两个可独立核验的 Android 安装包，不是两种下载文件名。`debug` 可调试；`release` 不可调试，不带 Debug 专用的 `ui-tooling`，不启用 R8 压缩、混淆或资源裁剪，无对应 mapping。两者都使用 `cn.shishu.study`、0.8.0/code11、min26/target34/compile34。没有重做 01–08 或改变迁移、数学和模型策略。学生操作及覆盖注意事项见[安装说明](../INSTALL.md)。

## 从构建到字节的证明链

1. `tools/build.sh` 不创建归档目录或签名文件。AGP 使用非默认 `projectLocal` 配置；`validateSigning` / `package` 的无缓存前置任务只从原位置检查预设别名的证书，对齐安装说明中的固定指纹。身份不可用即停，不能用新生成的 CI debug 身份发布。
2. 两个变体分别解析实际 RuntimeClasspath：完整 Compose tooling 只允许在 Debug，共用的 tooling-preview 不是冒牌 Debug；JUnit、MockWebServer 等测试依赖不得进入。两个 assemble 各消费 AGP 的 `SingleArtifact.APK`，不是另调 zip 或签名程序制作成品。
3. 检查 Git 工作区与索引干净，包括源集内被忽略的未跟踪输入。按原 `git ls-files` 顺序读取 `app core tools gradle gradlew gradlew.bat gradle.properties build.gradle.kts settings.gradle.kts`，逐项 SHA-256 更新 `name + NUL + 文件字节 + NUL`。完整 HEAD 与此摘要、实际 variant/applicationId/版号均为生成 asset 的任务输入。`assets/shishu-build.json` **在 AGP 签名前**进入 APK；只改文档虽不一定改变源码摘要，也会改变 HEAD。构建不在源码中回填提交号。
4. 签名输出完成后，回执任务从 `app/build/outputs/apk/{debug,release}/output-metadata.json` 读取唯一且同目录的 APK，再核内嵌标记；`app/build/outputs/shishu/{debug,release}.json` 记录原始 metadata 与 APK 各自的 SHA-256。`--existing` 不生成标记、不补回执、不重建。它重算当前源码和两份证据，要求变体、包名、版本、原文件、签名者、对齐、实包 manifest 调试位及启动入口全部吻合。元数据缺失、路径越界/软链、调换 APK、旧提交或签名不符均拒绝。
5. 各自审计最终 DEX 的生命周期方法、Worker、Room 实现及建表 SQL、导出的 1–7 物理 schema、序列化器、Keystore/请求策略及测试夹具排除。合成旧库的逻辑迁移/重开另由核心 JVM 验证。检查最终 manifest 禁明文、禁备份及云/设备转移排除，逐文件核对内置 reader.js/css、KaTeX、字体和提示词与源码。源码架构和 APK 隐私检查不访问私人图库、学习库或真实服务。
6. 两入口用同一版本锁，先核对**整组**已有目标（含另一变体与共享说明）；私有目录暂存并重算摘要，再用同文件系统的 `renameat2(RENAME_NOREPLACE)` 逐件补齐。相同文件不动，冲突不覆盖、不借改旁件掩盖。两份 build-info 各只列本包完整文件名及其摘要，另含同一源码提交/摘要、各自的 metadata 摘要和证书。历史 197 件按路径与字节作只读树摘要比对，并检查旧 APK 旁件、签名及原固定清单。

回执同时固定实际 SDK 平台 JAR 的摘要；归档时再比对。私有回执还用 `stat` 的设备号、inode、大小及修改/状态时间摘要辨别签名前置任务核验过的**本地文件实例**；不读私钥、不散列签名文件内容，不进入 APK 或任何公开附件。即使复制了两个原产物，签名文件丢失或更换也拒绝归档。该检查不能替代签名认证：仍须实际核验 APK 的唯一签名者及其证书指纹。Release 还须核对 AGP 自带的 VCS revision。除 SQL 外，两包检查 D8 的 `StudyDatabase_Impl.createOpenHelper` 传给 Room delegate 的版本实参，与导出 schema 7 比对；这不执行 Android 数据库。

## 离线复跑

使用本项目既有 JDK 17、Gradle 8.10.2、AGP 8.7.3、SDK34 平台及 ARM 兼容工具。不要执行 `clean` 或删除旧归档来通过检查。先在干净提交运行：

```sh
tools/build.sh --offline :core:test --rerun :app:testDebugUnitTest --rerun :app:testReleaseUnitTest --rerun :app:assembleDebug :app:assembleRelease :app:lintDebug :app:lintRelease
tools/build.sh --offline -I docs/verification/intake.init.gradle :core:intakeVerification --rerun
python3 tools/test_dual_release.py
```

无参套件只写 `build/`，两份真实签名输出用于沙盒正反序、重复归档和 `sha256sum -c`；未签名副本、调换、旧 HEAD/摘要、伪造 metadata/回执、路径和旁件冲突必须拒绝。错证负例只替换**已验证报告中的公开证书摘要**，不生成另一套密钥。手动排练在任一入口的 `--existing` 后加 `--rehearsal NAME`；NAME 是标识而非路径，没有环境变量可将正式输出改向沙盒或反向改向。正式宿主在最终提交上另行运行 `tools/package_debug.sh --existing`、`tools/package_release.sh --existing`。

## 实施侧实测（非正式附件）

在 ARM/proot 的干净实现提交 `9753b1a` 上运行以上双变体 Gradle 命令与无参套件。提交号指此次实测，不预填最终 tag 或公开附件哈希。

| 门槛 | 实际结果 |
|---|---|
| JVM 与兼容性 | core 49 套/384 项，App Debug 5 套/14 项，原 398 个类名＋方法名逐一保留。Release 的 14 项逐名一致，单列不重复计数；均无失败、错误或跳过。包含合成旧库的重开、备份与逻辑迁移。 |
| 两次 assemble、两份 Lint | 两份 AGP metadata 及签名原包均生成。`lint-results-debug.xml`、`lint-results-release.xml` 各 **0 错误、1 警告**，均为 `IntakeScreens.kt:67` 的 `MutableCollectionMutableState`；未停用规则。 |
| APK | 两次 `apksigner verify --verbose --print-certs` 确认同一固定证书、单一签名者；两次 `zipalign -c 4` 通过。实包启动入口相同、调试位不同；同一 sourceCommit、按旧算法独立重算的源摘要相同，APK 摘要不同。每包 14 个启动方法签名、25 个启动负例、22 个资源/序列化/夹具负例均过；核对 14 份提示词、阅读资源和数据库版本。 |
| 只读归档与负例 | `python3 tools/test_dual_release.py` **11 组通过**，两个真实 `--existing --rehearsal` 入口在私有沙盒使用；正反序均恰好七件，重复归档不换 inode 或时间戳，校验行可直接 `sha256sum -c`。另用等长、只差一字节的 APK 验证两个入口的整组预检均拒绝，未新增旁件。直调 Gradle 并注入合成签名路径在 `verifyProjectSigning` 被拒绝。两入口曾在干净提交上实际拒绝前一提交的已签原包。 |
| 保全及隐私 | 原 197 文件与实施前只读树摘要相同；既有固定样本、旧 APK 签名/旁件一致。两包均跑五项架构守卫及隔离环境的源码/载荷隐私守卫，不读取开发用 API Key。 |

独立于这 398 项，`c478e4c` 已运行 `-I docs/verification/intake.init.gradle :core:intakeVerification --rerun :core:longReaderFixture --rerun`，3 个合成环回全部通过。06 在本项临时浏览器目录实测公式几何、加载 3 种内置字体；08 的 `verify_render_stability.py` 实测 28 冷/15 热、28 次 HTML GET，热回绑没有新增建页/加载/排版。之后只变更构建/归档守卫和说明，未改这两项阅读业务。

未连接设备、未做 ART 冷启动、覆盖升级、触控/IME、相机、真实识图或真实模型请求。本地核验不等于宿主最终验收或 GitHub 已发布；文档提交也会改变 HEAD，宿主必须在最终干净提交重新构建、验收、归档。

## 正式发布交接（宿主操作，尚非发布记录）

- 核实服务器 `main`、本地提交与正式 `v0.8.0` 的状态，用普通快进；不动 `v0.8.0-wip` 和历史 tag/Release，不复用旧授权。重建和验收后只给同一个已验提交打正式 tag。
- 同一新 draft 标题只用 **拾数 0.8.0**。正文建议：「versionCode 11，Android 8.0 起。日常选 Release，诊断选 Debug；学习功能、包名与本地证书相同。更新前先备份并校验，详见 INSTALL.md。未做设备升级或 ART 冷启动验收。」
- 附件仅七件：`MathStudyApp-0.8.0-debug.apk`、`MathStudyApp-0.8.0-release.apk`、分别同名追加 `.sha256`、`build-info.json`、`build-info-release.json`、`INSTALL.md`。从草稿取回逐件核对长度与 SHA，两包同源同证、不同字节，齐全才一次公开；再核对同一正式版本。冲突、同名或结果不明则停，不覆盖、不删旧发布、不盲重发。单包、空页面或草稿不是交付成功。
