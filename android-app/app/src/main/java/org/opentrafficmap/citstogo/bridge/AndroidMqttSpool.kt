package org.opentrafficmap.citstogo.bridge

import android.content.Context
import java.io.File
import java.io.IOException

/** Keep the existing on-disk format and preferences while the spool itself stays JVM-only. */
internal fun openAndroidMqttSpool(context: Context): MqttSpool {
    val preferences = context.getSharedPreferences("mqtt_spool", Context.MODE_PRIVATE)
    return MqttSpool(File(context.filesDir, "mqtt-packet-spool.bin"), object : SpoolOffsets {
        override fun load() = preferences.getLong("read_offset", 0L)
        override fun save(readOffset: Long) {
            preferences.edit().putLong("read_offset", readOffset).apply()
        }
        override fun resetBeforeCompaction() {
            if (!preferences.edit().putLong("read_offset", 0).commit()) {
                throw IOException("Could not reset MQTT spool cursor")
            }
        }
    })
}
