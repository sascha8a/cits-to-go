package org.opentrafficmap.citstogo.mqtt

import android.content.Context
import java.io.File

/**
 * Deletes the MQTT retry spool of versions before 2.69.0. Publishing carries real-time traffic only
 * now, so a leftover spool file is up to 32 MiB of packets that will never be published.
 */
internal fun discardLegacyMqttSpool(context: Context) {
    File(context.filesDir, "mqtt-packet-spool.bin").delete()
    File(context.filesDir, "mqtt-packet-spool.bin.tmp").delete()
    context.getSharedPreferences("mqtt_spool", Context.MODE_PRIVATE).edit().clear().apply()
}
