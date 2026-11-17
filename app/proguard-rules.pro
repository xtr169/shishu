# Local optimized comparison build: retain serialization models/companions explicitly.
# Keep names used by Room and WorkManager reflection and by the package verifier.
-keep class cn.shishu.core.** { *; }
-keep class cn.shishu.study.data.StudyDatabase_Impl { *; }
-keep class cn.shishu.study.data.StudyDatabase { *; }
-keep class cn.shishu.study.data.StoredRecord { *; }
-keep class cn.shishu.study.background.StudyWorker { *; }
-keep class cn.shishu.study.background.CancelTaskReceiver { *; }
-keep class androidx.work.impl.WorkManagerImpl { *; }
