# 开发进度

## 当前状态
- 产品需求、数学规范、提示词与记忆原则、UI 动效、模型设置和验收基线已整理。
- 新项目位于 `/workspace/MathStudyApp`，独立于用户其他项目。
- Git 已初始化，将在开发分支按阶段本地提交，不推送远程。
- 尚未实现应用业务代码，尚无 APK、自动测试或真机通过记录。

## 已完成环境检查
- Ubuntu 24.04 / aarch64 / proot。
- Codex CLI 0.166.0、Git 2.43.0 可用。
- JDK 17、21；原生 ARM aapt2、apksigner、zipalign 可用。
- 尚无完整 Gradle/Android SDK，需建立可复现构建链。
- 开发中转接口的模型列表请求成功，列有 `gpt-6-astra`；不代表 App 图片/工具/思考参数能力均已验证。
- API key 仅存在于运行环境，未写入项目；App 需要用户在设置自行配置。

## 执行计划（2026-11-17 开始）
1. P0：建立 Kotlin/Compose/Room 与独立 JVM 核心模块、Gradle wrapper；先构建最小 APK，记录 ARM 工具链。
2. P1：实现离线资料、持久图片、来源关系、搜索/编辑/拆并和原生导航；验证核心逻辑。
3. P2：实现提供商与安全密钥、两种协议/流式/取消、整理任务和结构验证；模拟 HTTP 测试。
4. P3：实现版本化提示词、受控工具、题目/全局辅导、可追溯事件和可排除记忆。
5. P4：实现灵活题池、证据总结、变式与安全备份恢复；测试恶意/损坏备份。
6. P5：全链路检查、测试和 APK 构建/签名校验，补齐 README、设计文档和逐项验收报告。

每个阶段在本地分支 `feat/android-v1` 提交；不推送。未完成步骤会继续推进，不把阶段计划当作交付。

## 执行记录
- 已完整读取 AGENTS.md、产品需求、验收、当前任务与原进度。
- `git status --short --branch`：工作区干净，分支 `feat/android-v1`；基线提交 `208c0d1`。
- `uname -m`、`java -version`、`df -h /workspace`：aarch64，JDK 21（亦有 17），可用约 22 GB；原生 aapt2/apksigner/zipalign 可用，无 Gradle/adb。
- 下一步：最小构建与依赖下载验证。所有构建日志放入忽略目录，不提交。

### P0/P1 进行中
- 建立 Kotlin 2.0.21、Compose、Room、纯 JVM core、Gradle 8.10.2 wrapper；限制 heap/workers。实现本地记录仓储、中文组合搜索、保存原来源的拆并、相机/多图入口和基础原生导航。
- 官方 Gradle/GitHub 与 Google SDK 下载超时，改用华为 Gradle/SDK 辅助包镜像与 Maven Central 的 API34 编译框架；下载 SHA256 固定在 `tools/bootstrap_arm.py`。本机 ARM aapt2 可读取该资源表。
- 首次依赖解析漏配 `com.google.testing.platform`，已取消过窄过滤；AGP 默认 SDK 查询与 platform-tools 缺失触发不可达网络请求，已固定 build-tools 并补齐项目内 platform-tools 包。未运行其 x86 adb，不安装设备。
- `tools/build.sh wrapper :core:test :app:assembleDebug` 已生成 wrapper 并进入 core 编译，日志 `.orchestration/p0-build.log`；尚未宣称测试或 APK 通过。
- OpenAI Docs 官方页面（developers.openai.com 与 platform.openai.com）均返回 HTTP 403。实现将依据两种协议的明确字段及模拟服务回归测试；真实模型行为另列未验证，不把提供商自定义 max 能力当作官方保证。
- 首批 `LibraryTest` 3 项已实际通过（中文组合检索、收录不推断薄弱、拆并保留来源/图片）。报告在 `core/build/test-results/test/`。
- Android 编译遇到 Kotlin FIR 内部错误（Room databaseBuilder 的 Class 类型解析）；定位后备 android-all 不含 java.lang.Object/Class 等 SDK 核心桩。正补齐公开 SDK 29 的基础类桩与 core-for-system-modules；尚无 APK，日志同上。

## 核验约束
未实际运行的测试不得写通过；构建失败不得宣称存在 APK；无真机记录不得声称 UI/设备兼容性已验证。
