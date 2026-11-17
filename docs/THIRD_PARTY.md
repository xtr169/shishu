# 第三方资源与构建来源

- Kotlin / Coroutines / Serialization：JetBrains，Apache-2.0，Maven Central。
- Compose / Activity / Lifecycle / Room / AndroidX Core：Android Open Source Project，Apache-2.0，Google Maven（此宿主使用阿里云公开镜像）。
- OkHttp / Okio：Square，Apache-2.0；Coil：Apache-2.0；JUnit：EPL-1.0。仅测试使用 MockWebServer。
- 离线公式资源：KaTeX 0.16.11，MIT；许可证随资源保存在 `app/src/main/assets/math/LICENSE`。只包含运行所需 JS/CSS/woff2 字体，共约 563 KB。来源 `https://registry.npmjs.org/katex/-/katex-0.16.11.tgz`，归档 SHA256 `8c5494c5f7d8e8bf73ff3fe64d4bd09a340e4878b7eec9bbd9ef8d8f3e24193f`。没有 CDN 运行依赖。
- Gradle wrapper：Gradle 8.10.2 官方生成，Apache-2.0；发行 ZIP 经 SHA256 校验。
- ARM 编译后备：Robolectric Android 14 框架（AOSP 与其关联许可证）、公开 SDK29 Java 核心桩、SDK build-tools29/platform-tools29 辅助文件。本机原生 aapt2/zipalign/apksigner。全部仅在忽略的工具链目录，不进入 APK，不提交 Git。固定来源和 SHA256 见 `tools/bootstrap_arm.py`。

应用图标为本项目的简单矢量设计；没有引入旧项目业务资料、模型或密钥。


第二轮新增 AndroidX WorkManager 2.9.1（Apache-2.0，随APK）；Xerial sqlite-jdbc 3.46.1.0（Apache-2.0/BSD相关许可，测试专用，不进入APK）。未引入远程数学渲染CDN或生产样例学习数据。

第四轮显式使用 AndroidX ExifInterface 1.3.7（Apache-2.0，Google Maven）读取图片方向。裁剪界面和核心坐标/像素变换由本项目实现，没有引入云端图片处理或外部裁剪服务。
