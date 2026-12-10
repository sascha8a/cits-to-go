package org.opentrafficmap.citstogo.gnss

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import androidx.core.content.ContextCompat
import androidx.core.location.GnssStatusCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import java.util.concurrent.Executor
import java.util.logging.Level
import java.util.logging.Logger

/** The only code that talks to [LocationManager] and reads [Location]. Confined to the thread of [handler]. */
@SuppressLint("MissingPermission")
internal class AndroidLocationSource(private val context: Context, private val handler: Handler) : LocationSource {
    private val logger = Logger.getLogger("org.opentrafficmap.citstogo.Gnss")
    private val manager = context.getSystemService(LocationManager::class.java)
    private val executor = Executor { handler.post(it) }
    private var listener: LocationListenerCompat? = null
    private var statusCallback: GnssStatusCompat.Callback? = null

    override fun permission(): LocationPermission = when {
        granted(Manifest.permission.ACCESS_FINE_LOCATION) -> LocationPermission.Precise
        granted(Manifest.permission.ACCESS_COARSE_LOCATION) -> LocationPermission.Approximate
        else -> LocationPermission.None
    }

    override fun locationEnabled(): Boolean = LocationManagerCompat.isLocationEnabled(manager)

    /**
     * Subscribes the best precise provider and the network fallback, replacing an earlier subscription. Returns the
     * providers that accepted; the latest known fixes are delivered first, oldest first.
     */
    override fun start(intervalMs: Long, onSample: (GnssSample) -> Unit, onSatellites: (SatelliteSummary) -> Unit): List<GnssProvider> {
        // Re-registering the same listener replaces its request, so the fixes keep flowing across a change of interval.
        val current = listener
        if (current != null) return resubscribe(intervalMs, current)
        val updates = LocationListenerCompat { location -> onSample(sample(location)) }
        val request = LocationRequestCompat.Builder(intervalMs)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .build()
        val subscribed = subscribedProviders().filter { provider ->
            attempt("subscribe $provider") {
                LocationManagerCompat.requestLocationUpdates(manager, provider, request, executor, updates)
            }
        }
        if (subscribed.isEmpty()) return emptyList()
        listener = updates
        subscribed.mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .sortedBy { it.elapsedRealtimeNanos }
            .forEach { onSample(sample(it)) }
        if (permission() == LocationPermission.Precise) watchSatellites(onSatellites)
        return subscribed.map(::providerOf)
    }

    private fun resubscribe(intervalMs: Long, updates: LocationListenerCompat): List<GnssProvider> {
        val request = LocationRequestCompat.Builder(intervalMs)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .build()
        val providers = subscribedProviders()
        val accepted = providers.filter { provider ->
            attempt("resubscribe $provider") {
                LocationManagerCompat.requestLocationUpdates(manager, provider, request, executor, updates)
            }
        }
        if (accepted.isEmpty()) {
            stop()
            return emptyList()
        }
        return accepted.map(::providerOf)
    }

    private fun subscribedProviders(): List<String> {
        val available = manager.allProviders
        val fused = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && LocationManager.FUSED_PROVIDER in available
        val precise = if (fused) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER
        return listOf(precise, LocationManager.NETWORK_PROVIDER).filter { it in available }
    }

    override fun stop() {
        listener?.let { current -> attempt("unsubscribe") { LocationManagerCompat.removeUpdates(manager, current) } }
        listener = null
        statusCallback?.let { current ->
            attempt("unsubscribe satellites") { LocationManagerCompat.unregisterGnssStatusCallback(manager, current) }
        }
        statusCallback = null
    }

    private fun watchSatellites(onSatellites: (SatelliteSummary) -> Unit) {
        val callback = object : GnssStatusCompat.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatusCompat) = onSatellites(summary(status))
        }
        if (attempt("watch satellites") { LocationManagerCompat.registerGnssStatusCallback(manager, executor, callback) }) {
            statusCallback = callback
        }
    }

    private fun summary(status: GnssStatusCompat): SatelliteSummary {
        val used = (0 until status.satelliteCount).filter(status::usedInFix)
        val strongest = used.map(status::getCn0DbHz).sortedDescending().take(4)
        return SatelliteSummary(
            visible = status.satelliteCount,
            used = used.size,
            strongestCn0DbHz = strongest.takeIf { it.isNotEmpty() }?.average()?.toFloat(),
            // L5 and E5 sit near 1176 MHz, L1 and E1 near 1575 MHz.
            dualFrequency = used.any { status.hasCarrierFrequencyHz(it) && status.getCarrierFrequencyHz(it) < 1_300_000_000f },
        )
    }

    private fun sample(location: Location) = GnssSample(
        provider = providerOf(location.provider),
        latitude = location.latitude,
        longitude = location.longitude,
        altitudeM = location.takeIf { it.hasAltitude() }?.altitude,
        horizontalAccuracyM = location.takeIf { it.hasAccuracy() }?.accuracy,
        verticalAccuracyM = location.takeIf { LocationCompat.hasVerticalAccuracy(it) }
            ?.let(LocationCompat::getVerticalAccuracyMeters),
        speedMps = location.takeIf { it.hasSpeed() }?.speed,
        speedAccuracyMps = location.takeIf { LocationCompat.hasSpeedAccuracy(it) }
            ?.let(LocationCompat::getSpeedAccuracyMetersPerSecond),
        bearingDeg = location.takeIf { it.hasBearing() }?.bearing?.mod(360f),
        bearingAccuracyDeg = location.takeIf { LocationCompat.hasBearingAccuracy(it) }
            ?.let(LocationCompat::getBearingAccuracyDegrees),
        utcMs = location.time,
        elapsedNanos = location.elapsedRealtimeNanos,
        mock = LocationCompat.isMock(location),
    )

    private fun providerOf(name: String?): GnssProvider = when (name) {
        LocationManager.GPS_PROVIDER -> GnssProvider.Gnss
        LocationManager.NETWORK_PROVIDER -> GnssProvider.Network
        else -> GnssProvider.Fused
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private inline fun attempt(what: String, block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: RuntimeException) {
        logger.log(Level.WARNING, "Could not $what", e)
        false
    }
}
