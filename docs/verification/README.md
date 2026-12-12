# 收录环回验收：原有两项及多题默认采用

这组试验独立于常规 `:core:test` 计数，也不参与 Android 打包。需要项目 JDK17、已缓存的 Gradle 依赖和项目 SDK。用已有测试工具运行：

```bash
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64 tools/build.sh --offline \
  -I docs/verification/intake.init.gradle :core:intakeVerification --rerun
```

初始化脚本仅在本次 Gradle 调用中把本目录加到 JVM **测试**源码集，使用独立 Test 任务，保留普通构建的 JUnit XML。结果在 `core/build/test-results/intakeVerification/`。试验不读取模型配置或真实 Key，只联系 `127.0.0.1` 的临时假服务。

- `twoDifferentQuestionsUseOnlyTheCropAndHitTheSameNode`：生成 24×12 原图和 12×12 有效范围，经过 Capture、ImagePayloads 和一次真实环回 HTTP 写回题干/知识。另一道不同的题引用同一节点。检查实际请求内容、请求数、关联资料与导航恢复。
- `serverReceivesLongRequestOnceThenOnlyExplicitRetryAddsARequest`：服务端收到具有 301 秒预算的实际请求后断开（不是睡眠 301 秒），检查失败后重开不重发，只有显式重试才出现第二次请求。
- `onePageReopensAsThreeResultsWithoutSavingASelection`：一次环回收录的三题，从持久记录编码重开后均有正文与图片引用；不调用手动保存，也没有人工审批历史。
