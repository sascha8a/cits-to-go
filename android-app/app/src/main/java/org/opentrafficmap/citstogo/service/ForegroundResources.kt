package org.opentrafficmap.citstogo.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context.NOTIFICATION_SERVICE
import android.content.Context.POWER_SERVICE
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.PowerManager
import org.opentrafficmap.citstogo.MainActivity
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.service.CitsBridgeService.Companion.ACTION_RETRY_CONNECTION
import org.opentrafficmap.citstogo.transport.LinkFailure
import org.opentrafficmap.citstogo.util.labelRes
import org.opentrafficmap.citstogo.service.CitsBridgeService.Companion.ACTION_STOP
import org.opentrafficmap.citstogo.data.BrokerPhase
import org.opentrafficmap.citstogo.data.RecordingState
import org.opentrafficmap.citstogo.data.SourceState
import org.opentrafficmap.citstogo.util.brokerLabel
import org.opentrafficmap.citstogo.util.recordingLabel
import org.opentrafficmap.citstogo.util.sourceLabel
import org.opentrafficmap.citstogo.engine.ForegroundWork
import org.opentrafficmap.citstogo.engine.HostPolicy

/** Applies coordinator decisions using the platform service, notification manager and wake lock. */
internal class ForegroundResources(private val host: Service) {
    var work = ForegroundWork.None
        private set
    private var wakeLock: PowerManager.WakeLock? = null
    private var nextStationNotificationId = STATION_NOTIFICATION_ID_BASE
    private val stationNotificationIds = mutableListOf<Int>()

    fun summary(
        source: SourceState, broker: BrokerPhase, recording: RecordingState, camEnabled: Boolean,
        positionRecording: Boolean,
    ): String =
        listOfNotNull(
            host.getString(R.string.notification_position_recording).takeIf { positionRecording },
            host.sourceLabel(source), host.brokerLabel(broker), host.recordingLabel(recording),
            "CAM active".takeIf { camEnabled },
        ).joinToString(" | ")

    fun stop(startId: Int) { host.stopSelfResult(startId) }
    fun stopAfterInitializationFailure() { host.stopSelf() }

    fun apply(policy: HostPolicy, summary: () -> String) {
        if (policy.work != work) {
            if (policy.work == ForegroundWork.None) clear() else {
                val notification = buildNotification(summary())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val type = when (policy.work) {
                        ForegroundWork.Replay -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        ForegroundWork.Location -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                        ForegroundWork.LocationAndDevice -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                        ForegroundWork.ConnectedDevice -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                        ForegroundWork.None -> error("No foreground work")
                    }
                    host.startForeground(NOTIFICATION_ID, notification, type)
                } else host.startForeground(NOTIFICATION_ID, notification)
                work = policy.work
            }
        }
        if (policy.awake) acquireWakeLock() else releaseWakeLock()
    }

    fun updateNotification(summary: () -> String) {
        if (work == ForegroundWork.None) return
        val manager = host.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(summary()))
    }

    private var connectionFailedShown = false

    fun deviceDetachedMessage(): String = host.getString(R.string.link_device_detached)

    fun failureMessage(cause: LinkFailure): String =
        host.getString(R.string.link_failed, host.getString(cause.labelRes()))

    /** A link gave up: alert the user even if the app is in the background. */
    fun connectionFailed(message: String) {
        val manager = host.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        connectionFailedShown = true
        manager.notify(CONNECTION_FAILED_NOTIFICATION_ID, buildConnectionFailedNotification(message))
    }

    fun clearConnectionFailed() {
        if (!connectionFailedShown) return
        connectionFailedShown = false
        val manager = host.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.cancel(CONNECTION_FAILED_NOTIFICATION_ID) }
    }

    private fun buildConnectionFailedNotification(message: String): Notification {
        val openPi = PendingIntent.getActivity(
            host,
            3,
            Intent(host, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(host, CONNECTION_FAILED_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(host.getString(R.string.link_failed_title))
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setCategory(Notification.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setContentIntent(openPi)
        // Only a foreground service is sure to still be there when the action is tapped.
        if (work != ForegroundWork.None) {
            val retryPi = PendingIntent.getService(
                host,
                4,
                Intent(host, CitsBridgeService::class.java).setAction(ACTION_RETRY_CONNECTION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(host, android.R.drawable.ic_popup_sync),
                    host.getString(R.string.link_retry_now),
                    retryPi,
                ).build(),
            )
        }
        return builder.build()
    }

    fun stationDiscovered(macAddress: String) {
        val manager = host.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val id = nextStationNotificationId++
        stationNotificationIds += id
        manager.notify(id, buildStationDiscoveryNotification(macAddress))
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = Intent(host, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            host,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(host, CitsBridgeService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(
            host,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(host, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("C-ITS to go")
            .setContentText(content)
            .setStyle(Notification.BigTextStyle().bigText(content))
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(host, android.R.drawable.ic_menu_close_clear_cancel),
                    "Stop",
                    stopPi,
                ).build(),
            )
            .build()
    }

    private fun buildStationDiscoveryNotification(macAddress: String): Notification {
        val openIntent = Intent(host, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            host,
            2,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val content = "C-ITS station discovered: $macAddress"
        return Notification.Builder(host, STATION_DISCOVERY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("New C-ITS station")
            .setContentText(content)
            .setStyle(Notification.BigTextStyle().bigText(content))
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .build()
    }

    fun createChannels() {
        val manager = host.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "C-ITS bridge",
            NotificationManager.IMPORTANCE_LOW,
        )
        channel.description = "Keeps USB serial capture and MQTT forwarding active while the phone is locked."
        manager.createNotificationChannel(channel)
        manager.deleteNotificationChannel(LEGACY_DEVICE_DISCOVERY_CHANNEL_ID)
        val stationDiscoveryChannel = NotificationChannel(
            STATION_DISCOVERY_CHANNEL_ID,
            "C-ITS station discovery",
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        stationDiscoveryChannel.description = "Alerts when a new C-ITS station is discovered."
        manager.createNotificationChannel(stationDiscoveryChannel)
        val failedChannel = NotificationChannel(
            CONNECTION_FAILED_CHANNEL_ID,
            host.getString(R.string.link_failed_channel),
            NotificationManager.IMPORTANCE_HIGH,
        )
        failedChannel.description = host.getString(R.string.link_failed_channel_description)
        manager.createNotificationChannel(failedChannel)
    }

    /** Removes the foreground notification and station alerts explicitly instead of relying on the framework. */
    fun clear() {
        if (work != ForegroundWork.None) runCatching { host.stopForeground(Service.STOP_FOREGROUND_REMOVE) }
        work = ForegroundWork.None
        val manager = host.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.cancel(NOTIFICATION_ID) }
        // Cancel only the ids we posted; a range would also hit the app update notification.
        stationNotificationIds.forEach { runCatching { manager.cancel(it) } }
        stationNotificationIds.clear()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = host.getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "citstogo:bridge").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private companion object {
        private const val CHANNEL_ID = "cits_bridge"
        private const val STATION_DISCOVERY_CHANNEL_ID = "cits_station_discovery"
        private const val LEGACY_DEVICE_DISCOVERY_CHANNEL_ID = "cits_device_discovery"
        private const val NOTIFICATION_ID = 2301
        private const val CONNECTION_FAILED_CHANNEL_ID = "cits_connection_failed"
        private const val CONNECTION_FAILED_NOTIFICATION_ID = 2302
        private const val STATION_NOTIFICATION_ID_BASE = 2400
    }
}
