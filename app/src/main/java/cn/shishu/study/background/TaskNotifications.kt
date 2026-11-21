package cn.shishu.study.background

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import cn.shishu.core.StudyTask
import cn.shishu.core.displayName
import cn.shishu.study.MainActivity
import cn.shishu.study.R

object TaskNotifications {
    const val CHANNEL = "study_processing_v2"
    fun foreground(context: Context, task: StudyTask): ForegroundInfo {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "学习任务处理", NotificationManager.IMPORTANCE_LOW).apply {
            description = "仅在已发起的整理或辅导任务执行期间显示"; setShowBadge(false)
        })
        val notificationId = task.id.hashCode().and(0x7fffffff)
        val open = PendingIntent.getActivity(context, notificationId,
            Intent(context, MainActivity::class.java).putExtra("localTaskId", task.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getBroadcast(context, notificationId,
            Intent(context, CancelTaskReceiver::class.java).setAction(CancelTaskReceiver.ACTION).putExtra("taskId", task.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_task)
            .setContentTitle("拾数 · 正在处理学习任务").setContentText("阶段 ${task.stage.displayName()} · 点击查看进度")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "取消任务", cancel).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(notificationId, notification)
    }
}
