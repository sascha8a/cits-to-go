package org.opentrafficmap.citstogo.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.BuildConfig
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.data.AppSettings

/** Runs at most one update lookup at a time and never holds an Activity. */
internal class AppUpdateNotifier(
    private val context: Context,
    private val settings: AppSettings,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private var lookup: Job? = null

    @Synchronized
    fun check() {
        if (lookup?.isActive == true || !canNotify()) return
        lookup = scope.launch {
            runCatching { checkAndNotify() }.onFailure {
                Logger.getLogger(javaClass.name).log(Level.FINE, "Could not check for app updates", it)
            }
        }
    }

    private fun canNotify(): Boolean = settings.notifyAppUpdate &&
        notifications.areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun checkAndNotify() {
        val update = CodebergAppUpdateChecker().findUpdate(BuildConfig.VERSION_NAME) ?: return
        if (!canNotify() || settings.lastNotifiedUpdateTag == update.tag) return
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.app_update_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val pendingIntent = PendingIntent.getActivity(
            context, 0, Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.app_update_title, update.version))
            .setContentText(context.getString(R.string.app_update_body))
            .setStyle(Notification.BigTextStyle().bigText(context.getString(R.string.app_update_details, update.version)))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        notifications.notify(NOTIFICATION_ID, notification)
        settings.lastNotifiedUpdateTag = update.tag
    }

    private companion object {
        const val CHANNEL_ID = "app_updates"
        const val NOTIFICATION_ID = 4102
    }
}
