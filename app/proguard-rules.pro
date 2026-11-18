# Conservative 0.4.1 startup-compatibility candidate. Tree shaking and resource
# shrinking remain enabled. Disable code rewriting and renaming until Android
# execution can establish which transformation caused the reported startup crash.
# This is containment, NOT a confirmed root-cause fix. See ITERATION_06_REPORT.md.
-dontoptimize
-dontobfuscate
# Retain serialization models/companions explicitly.
# Keep names used by Room and WorkManager reflection and by the package verifier.
-keep class cn.shishu.core.** { *; }
-keep class cn.shishu.study.data.StudyDatabase_Impl { *; }
-keep class cn.shishu.study.data.StudyDatabase { *; }
-keep class cn.shishu.study.data.StoredRecord { *; }
-keep class cn.shishu.study.background.StudyWorker { *; }
-keep class cn.shishu.study.background.CancelTaskReceiver { *; }
-keep class androidx.work.impl.WorkManagerImpl { *; }
