package com.pfapp.portfolio.data.backup

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.pfapp.portfolio.MainActivity
import com.pfapp.portfolio.R
import com.pfapp.portfolio.data.local.portfolio.MaturityCalc
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 固收 / 定存到期提醒（本地通知）：由 [DailyGuardWorker] 每天跑一次时触发，
 * 只推「7 天内到期 / 已到期未处理」的条目，点通知进 App。
 */
object MaturityNotifier {

    private const val CHANNEL_ID = "maturity_reminder"
    private const val NOTIFICATION_ID = 0x1A21

    fun notify(context: Context, due: List<MaturityCalc.Due>) {
        if (due.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)

        val title = if (due.size == 1) "有 1 笔固收到期" else "有 ${due.size} 笔固收到期"
        val lines = due.take(4).joinToString("\n") { d ->
            "${d.name} · ${d.label}" + (
                if (d.amount.signum() > 0) " · ${symbolOf(d.currency)}${plain(d.amount)}" else ""
                )
        }
        val text = if (due.size > 4) "$lines\n…还有 ${due.size - 4} 笔" else lines

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(due.first().let { "${it.name} · ${it.label}" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "固收到期提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "定期存单 / 债券到期前 7 天提醒"
        }
        manager.createNotificationChannel(channel)
    }

    private fun symbolOf(currency: String): String = when (currency.uppercase()) {
        "USD" -> "$"
        "HKD" -> "HK$"
        else -> "¥"
    }

    private fun plain(value: BigDecimal): String =
        value.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}