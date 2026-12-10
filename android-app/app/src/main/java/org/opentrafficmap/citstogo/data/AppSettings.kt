package org.opentrafficmap.citstogo.data

import android.content.Context
import android.content.SharedPreferences
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.roundToLong
import org.opentrafficmap.citstogo.ui.IntersectionSortMode
import org.opentrafficmap.citstogo.ui.theme.ThemeMode
import org.opentrafficmap.citstogo.pcap.AutoRecording
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.cam.CamInterval
import org.opentrafficmap.citstogo.cam.CamIdentity
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.livemap.MapHistoryDays
import org.opentrafficmap.citstogo.livemap.MapStationTimeout
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.station.StationTableState

data class MqttSettingsEdit(
    val brokerUri: String,
    val nodeId: String,
    val queueLength: String,
    val queueAgeSeconds: String,
)

data class ReconnectSettingsEdit(
    val retryIntervalSeconds: String = "",
    val giveUpSeconds: String = "",
)

data class SettingsEdit(
    val mqtt: MqttSettingsEdit,
    val vehicleProfile: SremProfile,
    val vehicleDimensions: VehicleDimensions?,
    val mapStationTimeoutSeconds: String,
    val mapHistoryDays: String,
    val reconnect: ReconnectSettingsEdit = ReconnectSettingsEdit(),
)

/** How the receiver link is retried after it is lost. [giveUpSeconds] of 0 means never give up. */
internal data class ReconnectSettings(
    val retryIntervalSeconds: Int = DEFAULT_RETRY_INTERVAL_S,
    val giveUpSeconds: Int = DEFAULT_GIVE_UP_S,
) {
    val retryIntervalMs: Long get() = retryIntervalSeconds * 1_000L
    /** Null: never give up. */
    val giveUpMs: Long? get() = if (giveUpSeconds == 0) null else giveUpSeconds * 1_000L

    companion object {
        const val DEFAULT_RETRY_INTERVAL_S = 1
        const val DEFAULT_GIVE_UP_S = 30
        /** Shorter periods can expire before a freshly plugged USB receiver has booted and been opened. */
        const val MIN_GIVE_UP_S = 5

        fun normalizeRetryInterval(seconds: Int): Int = seconds.coerceAtLeast(1)
        fun normalizeGiveUp(seconds: Int): Int = if (seconds <= 0) 0 else seconds.coerceAtLeast(MIN_GIVE_UP_S)

        /** Empty or non-numeric input keeps [current]. */
        fun parseRetryInterval(text: String, current: Int): Int =
            text.trim().toIntOrNull()?.let(::normalizeRetryInterval) ?: current

        fun parseGiveUp(text: String, current: Int): Int =
            text.trim().toIntOrNull()?.let(::normalizeGiveUp) ?: current
    }
}

internal data class MqttSettings(
    val brokerUri: String = DEFAULT_URI,
    val nodeId: String = "",
    val queueLength: Int = DEFAULT_QUEUE_LENGTH,
    val queueAgeMs: Long = DEFAULT_QUEUE_AGE_MS,
    val enabled: Boolean = true,
) {
    val queueAgeSeconds: String
        get() = if (queueAgeMs % 1_000L == 0L) (queueAgeMs / 1_000L).toString()
        else String.format(Locale.US, "%.3f", queueAgeMs / 1_000.0).trimEnd('0').trimEnd('.')

    companion object {
        const val DEFAULT_URI = "mqtts://cits1.opentrafficmap.org"
        const val DEFAULT_QUEUE_LENGTH = 100
        const val DEFAULT_QUEUE_AGE_MS = 200L

        fun normalizeQueueLength(length: Int): Int = length.coerceAtLeast(1)
        fun normalizeQueueAge(ageMs: Long): Long = ageMs.coerceAtLeast(0L)

        fun parseQueueLength(text: String): Int =
            text.trim().toIntOrNull()?.let(::normalizeQueueLength) ?: DEFAULT_QUEUE_LENGTH

        fun parseQueueAge(text: String): Long = text.trim().toDoubleOrNull()
            ?.takeIf { it.isFinite() }
            ?.let { normalizeQueueAge((it * 1_000.0).roundToLong()) }
            ?: DEFAULT_QUEUE_AGE_MS
    }
}

internal data class CamSettings(
    val intervalMs: Int = CamInterval.DEFAULT_MS,
    val randomize: Boolean = true,
    val randomizationIntervalMs: Int = DEFAULT_RANDOMIZATION_MS,
    val dimensions: VehicleDimensions = VehicleDimensions.UNAVAILABLE,
) {
    companion object {
        const val DEFAULT_RANDOMIZATION_MS = 60_000
        private const val MIN_RANDOMIZATION_MS = 1_000
        private const val MAX_RANDOMIZATION_MS = 600_000

        fun clampRandomizationInterval(intervalMs: Int): Int =
            intervalMs.coerceIn(MIN_RANDOMIZATION_MS, MAX_RANDOMIZATION_MS)

        fun parseRandomizationSeconds(text: String): Int = text.toLongOrNull()
            ?.coerceIn(MIN_RANDOMIZATION_MS / 1_000L, MAX_RANDOMIZATION_MS / 1_000L)
            ?.let { (it * 1_000L).toInt() } ?: DEFAULT_RANDOMIZATION_MS
    }
}

/** The app's existing preference schema. Shared by UI and runtime via CitsApplication. */
internal class AppSettings(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE))

    var connectionMode: ConnectionMode
        get() = ConnectionMode.fromWireValue(prefs.getString("connectionMode", null))
        set(value) { prefs.edit().putString("connectionMode", value.wireValue).apply() }

    /** Whether the home page has PCAP replay picked as its source, instead of [connectionMode]. */
    var replaySourceSelected: Boolean
        get() = prefs.getBoolean("home_source_pcap", false)
        set(value) { prefs.edit().putBoolean("home_source_pcap", value).apply() }

    var themeMode: ThemeMode
        get() = ThemeMode.fromPreference(prefs.getString("theme_mode", null))
        set(value) { prefs.edit().putString("theme_mode", value.name).apply() }

    var displayAlwaysOn: Boolean
        get() = prefs.getBoolean("display_always_on", false)
        set(value) { prefs.edit().putBoolean("display_always_on", value).apply() }

    /** Whether the GNSS node filters fixes, or passes them through as the providers report them. */
    var smoothPosition: Boolean
        get() = prefs.getBoolean("smooth_position", true)
        set(value) { prefs.edit().putBoolean("smooth_position", value).apply() }

    /** Debug switches of the PoTi node, in [org.opentrafficmap.citstogo.gnss.PotiDebugOptions] encoding. */
    var potiDebugOptions: String
        get() = prefs.getString("poti_debug_options", null).orEmpty()
        set(value) { prefs.edit().putString("poti_debug_options", value).apply() }

    /** The answer to how the phone travels, in [PhonePlacement.encode] form. */
    var phonePlacement: String?
        get() = prefs.getString("phone_placement", null)
        set(value) { prefs.edit().putString("phone_placement", value).apply() }

    var intersectionSort: IntersectionSortMode
        get() = IntersectionSortMode.fromPreference(prefs.getString("intersection_sort_mode", null))
        set(value) { prefs.edit().putString("intersection_sort_mode", value.name).apply() }

    var stationTable: StationTableState
        get() = StationTableState.decode(prefs.getString("station_table_state", null))
        set(value) { prefs.edit().putString("station_table_state", value.encode()).apply() }

    val mapStationTimeoutSeconds: Int
        get() = MapStationTimeout.clamp(prefs.getInt(MAP_STATION_TIMEOUT, MapStationTimeout.DEFAULT_SECONDS))
    val mapHistoryDays: Int
        get() = MapHistoryDays.clamp(prefs.getInt(MAP_HISTORY_DAYS, MapHistoryDays.DEFAULT))

    var autoConnectOnPlugin: Boolean
        get() = prefs.getBoolean("auto_connect_on_plugin", false)
        set(value) { prefs.edit().putBoolean("auto_connect_on_plugin", value).apply() }
    var autoRecordOnPlugin: Boolean
        get() = prefs.getBoolean("auto_record_on_plugin", false)
        set(value) { prefs.edit().putBoolean("auto_record_on_plugin", value).apply() }
    var autoRecordFolder: String?
        get() = prefs.getString("auto_record_folder_tree_uri", null)?.takeIf(AutoRecording::isTreeUri)
        set(value) { prefs.edit().putString("auto_record_folder_tree_uri", value).apply() }

    var notifyStationDiscovery: Boolean
        get() = prefs.getBoolean("notify_station_discovery", true)
        set(value) { prefs.edit().putBoolean("notify_station_discovery", value).apply() }
    var notifyAppUpdate: Boolean
        get() = prefs.getBoolean("notify_app_update", true)
        set(value) { prefs.edit().putBoolean("notify_app_update", value).apply() }
    var lastNotifiedUpdateTag: String?
        get() = prefs.getString("last_notified_app_update_tag", null)
        set(value) { prefs.edit().putString("last_notified_app_update_tag", value).apply() }

    var txApproved: Boolean
        get() = prefs.getBoolean("tx_approved", false)
        set(value) { prefs.edit().putBoolean("tx_approved", value).apply() }
    var debugMenuEnabled: Boolean
        get() = prefs.getBoolean(DEBUG_MENU, false)
        set(value) { prefs.edit().putBoolean(DEBUG_MENU, value).apply() }

    var mqttEnabled: Boolean
        get() = prefs.getBoolean(MQTT_ENABLED, true)
        set(value) { prefs.edit().putBoolean(MQTT_ENABLED, value).apply() }

    fun observeMqttEnabled(onChanged: () -> Unit): () -> Unit = observe(MQTT_ENABLED, onChanged)

    @Synchronized
    fun mqtt(): MqttSettings = MqttSettings(
        brokerUri = prefs.getString(MQTT_URI, MqttSettings.DEFAULT_URI).orEmpty().trim(),
        nodeId = readNodeId() ?: generateNodeId().also { prefs.edit().putString(NODE_ID, it).apply() },
        queueLength = MqttSettings.normalizeQueueLength(prefs.getInt(MQTT_QUEUE_LENGTH, MqttSettings.DEFAULT_QUEUE_LENGTH)),
        queueAgeMs = MqttSettings.normalizeQueueAge(prefs.getLong(MQTT_QUEUE_AGE, MqttSettings.DEFAULT_QUEUE_AGE_MS)),
        enabled = mqttEnabled,
    )

    fun reconnect(): ReconnectSettings = ReconnectSettings(
        retryIntervalSeconds = ReconnectSettings.normalizeRetryInterval(
            prefs.getInt(RECONNECT_RETRY_INTERVAL, ReconnectSettings.DEFAULT_RETRY_INTERVAL_S),
        ),
        giveUpSeconds = ReconnectSettings.normalizeGiveUp(prefs.getInt(RECONNECT_GIVE_UP, ReconnectSettings.DEFAULT_GIVE_UP_S)),
    )

    private fun readNodeId(): String? = prefs.getString(NODE_ID, null)?.trim()?.takeIf { it.isNotEmpty() }

    private fun generateNodeId(): String {
        val bytes = ByteArray(6)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    var vehicleProfile: SremProfile
        get() {
            val key = when {
                prefs.contains(VEHICLE_TYPE) -> VEHICLE_TYPE
                prefs.contains("srem_profile") -> "srem_profile"
                else -> "cam_station_type"
            }
            return SremProfile.fromPreferenceCode(prefs.getInt(key, SremProfile.PEDESTRIAN.preferenceCode))
        }
        set(value) { prefs.edit().putInt(VEHICLE_TYPE, value.preferenceCode).apply() }

    fun vehicleDimensions(profile: SremProfile): VehicleDimensions {
        val code = profile.preferenceCode
        if (!prefs.contains("vehicle_length_dm_$code")) return VehicleDimensions.defaults(profile)
        return readDimensions("vehicle_length_dm_$code", "vehicle_width_dm_$code", "vehicle_trailer_$code")
    }

    @Synchronized
    fun save(edit: SettingsEdit) {
        val editor = prefs.edit()
            .putString(MQTT_URI, edit.mqtt.brokerUri.trim())
            .putString(NODE_ID, edit.mqtt.nodeId.trim().ifEmpty { readNodeId() ?: generateNodeId() })
            .putInt(MQTT_QUEUE_LENGTH, MqttSettings.parseQueueLength(edit.mqtt.queueLength))
            .putLong(MQTT_QUEUE_AGE, MqttSettings.parseQueueAge(edit.mqtt.queueAgeSeconds))
            .putInt(VEHICLE_TYPE, edit.vehicleProfile.preferenceCode)
            .putInt(MAP_STATION_TIMEOUT, MapStationTimeout.parse(edit.mapStationTimeoutSeconds))
            .putInt(MAP_HISTORY_DAYS, MapHistoryDays.parse(edit.mapHistoryDays))
        val current = reconnect()
        editor
            .putInt(RECONNECT_RETRY_INTERVAL, ReconnectSettings.parseRetryInterval(edit.reconnect.retryIntervalSeconds, current.retryIntervalSeconds))
            .putInt(RECONNECT_GIVE_UP, ReconnectSettings.parseGiveUp(edit.reconnect.giveUpSeconds, current.giveUpSeconds))
        edit.vehicleDimensions?.let { dimensions ->
            val code = edit.vehicleProfile.preferenceCode
            editor.putDimensions(dimensions, "vehicle_length_dm_$code", "vehicle_width_dm_$code", "vehicle_trailer_$code")
        }
        editor.apply()
    }

    fun cam(): CamSettings = CamSettings(
        intervalMs = CamInterval.clamp(prefs.getInt(CAM_INTERVAL, CamInterval.DEFAULT_MS), debugMenuEnabled),
        randomize = prefs.getBoolean("cam_randomize_mac", true),
        randomizationIntervalMs = CamSettings.clampRandomizationInterval(
            prefs.getInt("cam_randomization_interval_ms", CamSettings.DEFAULT_RANDOMIZATION_MS),
        ),
        dimensions = readDimensions("cam_vehicle_length_dm", "cam_vehicle_width_dm", "cam_trailer"),
    )

    fun saveCam(settings: CamSettings) {
        prefs.edit()
            .putInt(CAM_INTERVAL, settings.intervalMs)
            .putBoolean("cam_randomize_mac", settings.randomize)
            .putInt("cam_randomization_interval_ms", settings.randomizationIntervalMs)
            .putDimensions(settings.dimensions, "cam_vehicle_length_dm", "cam_vehicle_width_dm", "cam_trailer")
            .apply()
    }

    fun saveCamInterval(intervalMs: Int) { prefs.edit().putInt(CAM_INTERVAL, intervalMs).apply() }

    // Kept for storage compatibility; a session never restores enabled transmission.
    fun saveCamEnabled(enabled: Boolean) { prefs.edit().putBoolean("cam_enabled", enabled).apply() }

    fun observeDebugMenuDisabled(onDisabled: () -> Unit): () -> Unit = observe(DEBUG_MENU) {
        if (!debugMenuEnabled) onDisabled()
    }

    private fun observe(key: String, onChanged: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (key == changed) onChanged()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun camIdentity(create: () -> CamIdentity): CamIdentity {
        val id = prefs.getLong("cam_station_id", -1)
        val parts = prefs.getString("cam_mac", null)?.split(":")
        if (id in 0..0xffff_ffffL && parts?.size == 6) {
            val mac = runCatching { ByteArray(6) { parts[it].toInt(16).toByte() } }.getOrNull()
            if (mac != null) return CamIdentity(id, mac)
        }
        return create().also {
            prefs.edit().putLong("cam_station_id", it.stationId)
                .putString("cam_mac", it.macAddress.joinToString(":") { byte -> "%02x".format(byte) })
                .apply()
        }
    }

    private fun readDimensions(length: String, width: String, trailer: String) = VehicleDimensions(
        lengthDm = prefs.getInt(length, 0).takeIf { it > 0 },
        widthDm = prefs.getInt(width, 0).takeIf { it > 0 },
        trailer = VehicleDimensions.Trailer.fromCode(prefs.getInt(trailer, 0)),
    )

    private fun SharedPreferences.Editor.putDimensions(
        dimensions: VehicleDimensions, length: String, width: String, trailer: String,
    ): SharedPreferences.Editor = putInt(length, dimensions.lengthDm ?: 0)
        .putInt(width, dimensions.widthDm ?: 0)
        .putInt(trailer, dimensions.trailer.code)

    companion object {
        const val FILE_NAME = "cits_to_go"
        private const val DEBUG_MENU = "debug_menu_enabled"
        private const val NODE_ID = "node_id"
        private const val MQTT_ENABLED = "mqtt_enabled"
        private const val MQTT_URI = "mqtt_uri"
        private const val MQTT_QUEUE_LENGTH = "mqtt_max_queue_length"
        private const val MQTT_QUEUE_AGE = "mqtt_max_queue_age_ms"
        private const val VEHICLE_TYPE = "vehicle_type"
        private const val MAP_STATION_TIMEOUT = "map_station_timeout_s"
        private const val MAP_HISTORY_DAYS = "map_history_days"
        private const val CAM_INTERVAL = "cam_interval_ms"
        private const val RECONNECT_RETRY_INTERVAL = "reconnect_retry_interval_s"
        private const val RECONNECT_GIVE_UP = "reconnect_give_up_s"
    }
}
