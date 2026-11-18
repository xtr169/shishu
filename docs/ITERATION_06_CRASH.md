# 优先修复：0.3.0优化包反复停止运行，普通包正常

> 最新授权更新：用户已明确要求两个独立Codex进程串行执行，第一进程修优化包，结束后第二进程开发分层方法/掌握曲线。第五轮已完成。本文下方“等待授权/第五轮运行”是历史；正式当前任务以docs/ITERATION_06.md为准。不得并发，也不得让第一进程执行第二阶段。

## 用户实测与处置
- 用户报告：“优化包总是停止运行 普通包就没事”。这是用户设备运行失败，优先级高于之前构建/静态检查通过；不能再把该优化包作为可正常使用的体验包推荐。
- 已建议先使用普通debug包，同版本同签名覆盖即可，不卸载/清数据。普通包同样包含列表虚拟化/主线程外索引等结构性能优化，只没有R8/资源缩减。
- 用户已补充：**点击打开后立刻崩溃**。应先查Application/ContentProvider与AndroidX Startup、WorkManager初始化、Activity/ViewModel、Room/序列化等启动链以及R8/资源缩减/非debuggable差异，不把排查重点放在拍照裁剪、AI请求或后台等待。
- 用户要求：“你需要做适配所有类Android的做法”。没有提供特定机型/版本，不再以拿到某一机型为前提；要求通用Android兼容而非特定品牌补丁。
- 尚无异常堆栈或确切系统版本；原因未确定。不能直接认定是R8误删某类、数据库损坏或用户手机问题。无需让用户为获取信息反复安装故障包。

## 通用兼容要求（用户追加）
- 保持Android API26+支持，使用标准Android/AndroidX接口，按SDK版本与实际能力检测分支，不靠品牌白名单或针对某一个ROM写死。覆盖AOSP与支持APK的Android兼容ROM；无GMS也不应影响本地题库/启动/自定义接口。
- 明确本项目APK的范围：能运行Android APK的系统；不支持APK的纯鸿蒙NEXT等需要独立原生适配，不能声称此APK覆盖一切操作系统。不要擅自扩展为开发另一平台。
- 启动主路径不得无保护直接引用仅高API可用类/方法；按API26、28/29、31、33、34及较新版本的关键差异审查，重点类验证、反射/构造函数、WorkManager/初始化器、Java/反序列化兼容和资源主题。
- 使用合成数据对首次安装、同签名升级、已有任务恢复三种启动状态验证；debug正常是对照，不是优化构建可运行的证明。已有数据和密钥不能通过清库或重装规避。
- 尽可能在不同API设备/模拟器做真实冷启动、进入首页、保存和重开测试；当前宿主没有可用设备，若无法执行必须分项标“未验”，不把编译成功/DEX结构断言写成全Android适配通过。
- 没有可靠优化构建运行证据时，保留普通包为交付默认；可做明确标识的非debuggable不压缩对照定位，不能换文件名冒充R8问题已修好。
- 原诊断顺序第1步的崩溃时机已经由用户明确；设备型号不是继续工作的前提，后续如果有可选堆栈再据证据收敛。
- 用户随后确认现有置信门槛正确：普通明确整理可自动应用，但图片作答错因/低置信/多题或归属不明仍需确认。保持这一行为，不借修复崩溃放宽证据审核。

## 当前任务与发布门槛
- 第五轮host8aad8d07仍在开发对话核对（feat/analysis-clarification）；不并发写此仓库、不破坏其未提交工作，不由助手直接写代码修复。
- **用户最新执行指令：“等到当前codex完成了以后告诉我，先不要开始”。本修复暂停待授权。** 当前第五轮继续正常运行；结束后助手只核验并告知结果，不自动启动、恢复或追加任何Codex开发/优化包修复阶段。必须等用户明确说开始，才执行本文件的修复计划。
- 第五轮即使生成新的optimized APK，也不能仅靠构建成功就说这个用户报告已解决；当前故障包仍暂停推荐。本文后续“建议诊断顺序”只是保留的规格，不是自动执行授权。
- 可以先交付经过检查的debug包；优化构建暂停推荐，直到有明确根因/修复证据，并清楚标明是否真机复测。若缺堆栈无法确认，应老实保留“待验证”而非换个版本号就标已修。
- 所有改动仍由Codex实现、Git提交、后台机制执行，保留旧APK和mapping作为故障样本；不push，不安装/操作用户手机，不读取真实题库。

## 已做的只读检查
- 故障包：dist/0.3.0/MathStudyApp-0.3.0-optimized-local.apk；SHA256e560493beafc621af5413d2f04cd922bdd8608c92d4e03a98efa1d141243e013；2,248,156字节。
- 正常对照：dist/0.3.0/MathStudyApp-0.3.0-debug.apk；SHA256248ea96edfcee7106e33da7b4b635a0f29c868ad76a339c3d90d49d203775c0a；18,665,753字节。
- 同包名、同版本code4、同签名已复核。优化包initWith release，isDebuggable=false，R8/资源缩减=true，profileable shell。
- 基线源码0992af4；app/proguard-rules.pro显式保留core、Room_Impl/数据库/StoredRecord、StudyWorker、CancelTaskReceiver、WorkManagerImpl。
- 启动类StudyApplication定义在MainActivity.kt中，不存在独立StudyApplication.kt。onCreate启动异步repository.initialize/scheduler.start；MainActivity使用by viewModels反射构建StudyViewModel(Application)。
- 已交付mapping：dist/0.3.0/optimized-mapping.txt.gz。StudyViewModel→H1.A，映射里有Application构造函数；已有Lifecycle消费者keep规则保留AndroidViewModel(Application)。因此不能无证据断言构造函数被R8删了。
- 第四轮最终构建日志.orchestration/i04-release-final.log没看到R8 missing-class警告；没有警告不等于设备运行正确。
- 15项APK守卫只校验产物结构，不是设备启动测试。R8生成3个被严格允许的API兼容桩（AppComponentFactory、ServiceStartNotAllowedException、ForegroundServiceStartNotAllowedException），检查通过不证明所有系统版本兼容；同样不能仅凭出现这些正常API桩就认定它们是崩溃根因。
- 构建依赖ARM非标准SDK组合（API34编译框架+旧Java桩）也须审查R8库模型/反射兼容；debug成功不证明R8编译模型正确。宿主无adb/设备权限，不冒称收集了logcat。

## 建议诊断顺序（由Codex执行代码与测试）
1. 先确定是点击即崩、进入首页后、还是某操作/后台任务触发；询问机型/Android版本和可选的异常详情。用户没有日志也不能把全部排查负担交给用户。
2. 若获得堆栈，仅保留该App相关异常与必要设备信息，脱敏。用对应0.3.0 mapping retrace，不能用后续构建mapping误还原；不索取完整含私人资料/API key的系统日志。
3. 逐项检查启动、ViewModel、Room、WorkManager/Startup、序列化/反射、Compose/WebView、资源裁剪、ART验证以及SDK兼容。区分R8 shrinking、optimization、obfuscation、resource shrinking、非debuggable等因素。
4. 如需对照构建，有控制地一次只改一项，保留同包名/同签名/非破坏迁移；不向用户一次丢多个未经说明的包。必要时先生成非debuggable但不压缩的对照，而非简单把debug重命名叫“修复优化包”。
5. 根据证据补精确keep/代码或工具链修复并测试；不能随手keep所有依赖就宣称根因确定。若暂时只能关闭某种优化，明确这是规避方案，结构性能优化仍保留。
6. 对受影响入口增加真正执行的回归/适合的产物断言；类存在不等于可用，测试须覆盖方法/构造函数签名或确定的失败机制。不吞异常显示空白/丢库来冒充不崩溃。
7. 保持全部数据、KeyVault、截图裁剪隐私、收录门控和置信确认规则；最终记录根因证据、实际修复、每种构建/测试、仍待真机项。无运行证据就不能声称“已在用户设备修复”。
