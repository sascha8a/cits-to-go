package org.opentrafficmap.citstogo.engine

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
import org.opentrafficmap.citstogo.bridge.CitsBridgeService
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_STOP
import org.opentrafficmap.citstogo.data.BrokerPhase
import org.opentrafficmap.citstogo.data.RecordingState
import org.opentrafficmap.citstogo.data.SourceState
import org.opentrafficmap.citstogo.util.brokerLabel
import org.opentrafficmap.citstogo.util.recordingLabel
import org.opentrafficmap.citstogo.util.sourceLabel

/** Applies coordinator decisions using the platform service, notification manager and wake lock. */
internal class ForegroundResources(private val host: Service) {
    var work = ForegroundWork.None
        private set
    private var wakeLock: PowerManager.WakeLock? = null
    private var nextStationNotificationId = STATION_NOTIFICATION_ID_BASE
    private val stationNotificationIds = mutableListOf<Int>()

    fun summary(source: SourceState, broker: BrokerPhase, recording: RecordingState, camEnabled: Boolean): String =
        listOfNotNull(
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
    }

    /**
     * Takes the ongoing notification and the discovery alerts down explicitly.
     *
     * The service otherwise trusts the framework to remove a foreground-service notification when the
     * service dies. That is the one thing nobody notices until it fails, because what is left on screen
     * is a STOP button for a bridge that already stopped, which reads exactly like a bridge that
     * refused to.
     */
    fun clear() {
        if (work != ForegroundWork.None) runCatching { host.stopForeground(Service.STOP_FOREGROUND_REMOVE) }
        work = ForegroundWork.None
        val manager = host.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.cancel(NOTIFICATION_ID) }
        // Station alerts are dismissible by hand but nothing dismissed them for us, so they used to
        // outlive the capture that raised them. The posted ids are cancelled by name: walking a range
        // from the base would eventually reach the app update notification, which is not ours to take.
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
        private const val STATION_NOTIFICATION_ID_BASE = 2400
    }
}
