package org.opentrafficmap.citstogo.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper

internal class AndroidCamLocation(private val context: Context) {
    private val manager by lazy { context.getSystemService(LocationManager::class.java) }
    private var listener: LocationListener? = null

    fun start(looper: Looper, onLocation: (Location) -> Unit): Boolean {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return false
        stop()
        val updates = LocationListener(onLocation)
        listener = updates
        manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let(onLocation)
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 100L, 0f, updates, looper)
        if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 250L, 0f, updates, looper)
        }
        return true
    }

    fun stop() {
        listener?.let { runCatching { manager.removeUpdates(it) } }
        listener = null
    }
}
