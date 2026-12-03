package org.opentrafficmap.citstogo.mqtt

/** MQTT forwarding needs both the user setting and a broker URL. */
fun mqttForwardingEnabled(enabledByUser: Boolean, brokerUri: String?): Boolean =
    enabledByUser && !brokerUri.isNullOrBlank()
