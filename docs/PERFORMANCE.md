# 第四轮滚动性能验证

当前发布说明：0.3.0 optimized已被用户报告启动即崩溃，根因未明。0.4.0默认debug，optimized暂停推荐使用；本文优化包安装/对照步骤仅保留为后续另行授权后的方法，当前不要执行。第五轮未进行故障修复或设备复测。


结构改动：题卡不再扫描整个 Snapshot；后台线程建立关联、搜索文本和有效证据索引，单代缓存按题目/图片/知识/事件/分析/记忆开关及排除集失效。消息正文、任务 artifact 和进度不进入索引键；任务状态单独投影。中文检索、知识筛选/章节排序、模型搜索和复习选择在 Default dispatcher 执行。首页、详情图片/学习事件、知识关联/证据、任务、记忆及复习条目逐项惰性组合，有稳定 key/contentType；小型设置/编辑分组保留 Column。

公式原有 HTML tag 去重保留。无公式的分页直接使用 Compose 文本；有公式才创建隔离 WebView，允许 Lazy 布局复用，重置/释放清空测高回调，过期回调校验文档身份。每页仍2400字符，保留全文分页与原文入口。缩略图继续由 Coil 按布局尺寸异步采样，未改成原图主线程解码。页面渐变与展开动画保留，遵守减少动态效果。

## 宿主可重复测试

`tools/build.sh :core:test --tests cn.shishu.core.LibraryProjectionTest`

合成5000题、5000媒体、5000事件、60知识；输出宿主构建索引时间；100次消息变化必须复用同一索引，且验证查询与旧筛选语义一致，编辑/删除/知识改名/排除/输入版本/记忆开关失效。时间仅诊断，无脆弱的毫秒阈值，不是Android帧时间。数据不来自用户题库。

## 原生验证方法（尚未执行）

在独立测试设备或专用Android用户中使用合成备份，避免覆盖真实学习库。`tools/build.sh :core:performanceFixture` 会生成 `core/build/performance/synthetic-only.zip`，内有清楚标注的5000题、图片、公式及长讨论，无密钥、提供商或联网授权；不自动导入。

后续明确授权并解决启动故障后，才可考虑安装同签名 debug 或 optimized 包，以同一资料量、主题、字号、屏幕刷新率及温度比较。optimized 不可调试、R8优化/资源缩减、可由shell采样，使用本地测试签名，不是正式发行。debug 保留诊断能力；不能将两种构建的差值全算作本轮优化收益。

profileable shell属性在API29及以上生效，API26–28会忽略；Lint保留这条兼容提示。新版两包都为0.3.0/code4，不能并存；构建与检查命令见BUILD.md。Layout Inspector实时重组计数使用debug诊断包；optimized主要用系统跟踪/gfxinfo对照，FrameTimeline可用性取决于设备系统版本。

1. 冷启动一次，往返首页/题库/知识/设置/任务，再连续上下滚动30秒；分别覆盖纯文字、公式、多图、长讨论分页和筛选输入。测试中保留默认动画。
2. 通过Android Studio System Trace或设备开发者选项系统跟踪录制Perfetto，观察FrameTimeline、UI/RenderThread长帧、Compose组合/布局、Bitmap解码与GC。打开Layout Inspector重组计数，检查滚动只组合可见条目、消息delta不触发全题库扫描。
3. 用户可手动执行 `adb shell dumpsys gfxinfo cn.shishu.study reset`，操作同样场景后执行 `adb shell dumpsys gfxinfo cn.shishu.study framestats`，保存刷新率、构建类型、数据量及90/95/99分位/超时帧比例。不要仅凭平均帧率作结论。
4. 核对删除/修改题目、知识改名、排除事件及关闭记忆后页面及时更新；旋转/主题切换、反复滑出公式后再返回，检查内容、测高和原文入口。

当前环境没有设备/模拟器。本轮的主机测试、构建与Lint不能证明60/120fps、WebView手势或手机峰值内存；需要以上原生测试补证。
