package com.pfapp.portfolio.feature.aidiagnosis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.pfapp.portfolio.MainActivity
import com.pfapp.portfolio.R
import com.pfapp.portfolio.core.app.AppVisibility
import com.pfapp.portfolio.data.repository.AiDiagnosisRunner
import com.pfapp.portfolio.data.repository.AiGeneration
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 生成 AI 诊断时把进程顶成**前台服务**。
 *
 * 为什么需要它：AI 要等大模型 20~120 秒。用户把 App 放到后台（没杀进程）后，系统会把进程
 * 降级为 cached 并可能冻结它，或按「后台网络限制 / 省流量」掐掉连接，长连接直接断在 Socket 上，
 * 界面就报「网络不可用」。前台服务让进程保持 foreground 状态，请求能正常跑完；
 * 同时给用户一条常驻通知，说明生成还在继续。
 *
 * 真正的请求不在这里跑：任务在 [AiDiagnosisRunner] 的应用级作用域里，本服务只负责
 * 「撑住进程 + 展示通知 + 结束时收尾」，所以页面切走、进程被回收重来都不影响这条链路。
 */
@AndroidEntryPoint
class AiDiagnosisService : Service() {

    @Inject
    lateinit var runner: AiDiagnosisRunner

    @Inject
    lateinit var visibility: AppVisibility

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watchJob: Job? = null
    private var guardJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        startAsForeground(
            buildNotification(
                title = "正在生成 AI 诊断",
                text = "生成会在后台继续，可以切到其他应用",
                ongoing = true,
                autoCancel = false,
            ),
        )
        watch()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watchJob?.cancel()
        guardJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    /**
     * 订阅生成状态。注意 [AiDiagnosisRunner] 里可能还留着上一次的 Done/Failed
     * （那是旧结果，不是本次任务），所以只有先看到 Running 之后的结束才算本次结束。
     */
    private fun watch() {
        if (watchJob?.isActive == true) return
        var sawRunning = false
        watchJob = scope.launch {
            runner.generation.collect { g ->
                when (g) {
                    is AiGeneration.Running -> sawRunning = true
                    is AiGeneration.Done -> if (sawRunning) finish(success = true, message = null)
                    is AiGeneration.Failed -> if (sawRunning) finish(success = false, message = g.message)
                    AiGeneration.Idle -> Unit
                }
            }
        }
        // 兜底：万一任务没起来（比如范围内没持仓直接报错、或界面已先取消），别把前台服务挂死
        guardJob = scope.launch {
            delay(START_GUARD_MS)
            if (!sawRunning) {
                ServiceCompat.stopForeground(this@AiDiagnosisService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun finish(success: Boolean, message: String?) {
        if (!visibility.foreground) {
            val n = if (success) {
                buildNotification("AI 诊断已生成", "点开查看新的诊断报告", ongoing = false, autoCancel = true)
            } else {
                buildNotification("AI 诊断生成失败", message ?: "回到应用可以重试", ongoing = false, autoCancel = true)
            }
            runCatching { NotificationManagerCompat.from(this).notify(RESULT_NOTIFICATION_ID, n) }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startAsForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, FOREGROUND_NOTIFICATION_ID, notification, type)
    }

    private fun buildNotification(
        title: String,
        text: String,
        ongoing: Boolean,
        autoCancel: Boolean,
    ): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ai)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(ongoing)
            .setAutoCancel(autoCancel)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "AI 诊断", NotificationManager.IMPORTANCE_LOW).apply {
            description = "生成 AI 诊断时显示进度"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "ai_diagnosis"
        private const val FOREGROUND_NOTIFICATION_ID = 1001
        private const val RESULT_NOTIFICATION_ID = 1002
        private const val START_GUARD_MS = 10_000L

        /** 在用户点「生成」时调用：先把进程顶成前台服务，再交给 Runner 干活 */
        fun start(context: Context) {
            val intent = Intent(context, AiDiagnosisService::class.java)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }
    }
}