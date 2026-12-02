package org.opentrafficmap.citstogo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opentrafficmap.citstogo.livemap.MapLayerFeatures

import android.Manifest
import android.content.ComponentCallbacks
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.location.Location
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.Serializable
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.location.LocationComponent
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.OnLocationStaleListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.zoom
import org.opentrafficmap.citstogo.livemap.LiveMapFeatures
import org.opentrafficmap.citstogo.livemap.LiveMapLayers
import org.opentrafficmap.citstogo.livemap.MapPresentation
import org.opentrafficmap.citstogo.livemap.MapFocus
import org.opentrafficmap.citstogo.livemap.MapIcons
import org.opentrafficmap.citstogo.livemap.MarkerRef
import org.opentrafficmap.citstogo.srem.SremProfile

private const val LIGHT_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val DARK_STYLE_URL = "https://tiles.openfreemap.org/styles/dark"
private const val FOLLOW_ZOOM = 16.0
private const val FOLLOW_MIN_ZOOM = 12.0
private const val FOLLOW_TRANSITION_MS = 750L
private const val FOCUS_ZOOM = 17.0
// The 48 dp profile icon shrinks to about a 29 dp station marker, and further when zoomed out.
private const val OWN_VEHICLE_MAX_SCALE = 0.6f
private const val OWN_VEHICLE_MIN_SCALE = 0.4f

private data class SavedCamera(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double,
    val bearing: Double,
) : Serializable

// Austria, until the first position fix.
private val DEFAULT_CAMERA = SavedCamera(latitude = 47.6, longitude = 13.3, zoom = 6.0, bearing = 0.0)

internal data class MapSurfaceStatus(val styleFailed: Boolean = false, val locationShown: Boolean = false)

@Composable
internal fun MapLibreSurface(
    frame: MapPresentation,
    focus: MapFocus?,
    currentPosition: DevicePosition?,
    ownVehicleProfile: SremProfile?,
    ownTrailer: Boolean,
    follow: Boolean,
    darkTheme: Boolean,
    onFollowChange: (Boolean) -> Unit,
    onMarkerTap: (MarkerRef?) -> Unit,
    onFocusShown: (String) -> Unit,
    onStatusChange: (MapSurfaceStatus) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentContext by rememberUpdatedState(context)
    val lifecycleOwner = LocalLifecycleOwner.current
    var camera by rememberSaveable { mutableStateOf(DEFAULT_CAMERA) }
    var map by remember(lifecycleOwner) { mutableStateOf<MapLibreMap?>(null) }
    var style by remember(lifecycleOwner) { mutableStateOf<Style?>(null) }
    var styleFailed by remember(lifecycleOwner) { mutableStateOf(false) }
    var positionStyle by remember(lifecycleOwner) { mutableStateOf<Style?>(null) }
    val locationShown = style != null && positionStyle === style
    var ownPositionStale by remember { mutableStateOf(false) }
    var lastOwnHeading by remember { mutableStateOf<Float?>(null) }
    val latestFollowChange by rememberUpdatedState(onFollowChange)
    val latestMarkerTap by rememberUpdatedState(onMarkerTap)
    val latestFocus by rememberUpdatedState(focus)

    val mapView = remember(lifecycleOwner) {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .camera(camera.toCameraPosition())
            .logoEnabled(false)
            .attributionEnabled(false)
            .foregroundLoadColor(ContextCompat.getColor(context, R.color.background))
            .setPrefetchZoomDelta(0)
        // Renders into a SurfaceView; should the map flicker in the drawer or on page changes, add .textureMode(true).
        MapView(context, options).apply { onCreate(null) }
    }
    MapViewLifecycle(mapView)

    val trackingListener = remember(mapView) {
        object : OnCameraTrackingChangedListener {
            override fun onCameraTrackingDismissed() {
                latestFollowChange(false)
            }

            override fun onCameraTrackingChanged(currentMode: Int) = Unit
        }
    }
    val staleListener = remember(mapView) { OnLocationStaleListener { ownPositionStale = it } }

    DisposableEffect(mapView) {
        var attached = true
        val styleFailedListener = MapView.OnDidFailLoadingMapListener { styleFailed = true }
        // The SDK can retry a failed load without re-running the original setStyle callback.
        val styleLoadedListener = MapView.OnDidFinishLoadingStyleListener {
            map?.style?.takeIf { it.isFullyLoaded && it !== style }?.let { loaded ->
                MapIcons.addTo(loaded, currentContext)
                LiveMapLayers.addTo(loaded)
                styleFailed = false
                style = loaded
            }
        }
        mapView.addOnDidFailLoadingMapListener(styleFailedListener)
        mapView.addOnDidFinishLoadingStyleListener(styleLoadedListener)
        var detachMapListeners: (() -> Unit)? = null
        mapView.getMapAsync { loadedMap ->
            if (!attached) return@getMapAsync
            val cameraListener = MapLibreMap.OnCameraIdleListener {
                loadedMap.cameraPosition.toSavedCamera()?.let { camera = it }
            }
            val moveListener = object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: MoveGestureDetector) {
                    latestFollowChange(false)
                }

                override fun onMove(detector: MoveGestureDetector) = Unit

                override fun onMoveEnd(detector: MoveGestureDetector) = Unit
            }
            val clickListener = MapLibreMap.OnMapClickListener { point ->
                val tapped = loadedMap
                    .queryRenderedFeatures(
                        loadedMap.projection.toScreenLocation(point),
                        LiveMapLayers.FOCUS,
                        LiveMapLayers.STATIONS,
                        LiveMapLayers.STATION_POINTERS,
                        LiveMapLayers.DENMS,
                        LiveMapLayers.ROAD_SIDE_UNITS,
                    )
                    .firstNotNullOfOrNull(LiveMapFeatures::markerOf)
                latestMarkerTap(tapped)
                true
            }
            loadedMap.addOnCameraIdleListener(cameraListener)
            loadedMap.addOnMoveListener(moveListener)
            loadedMap.addOnMapClickListener(clickListener)
            detachMapListeners = {
                loadedMap.removeOnCameraIdleListener(cameraListener)
                loadedMap.removeOnMoveListener(moveListener)
                loadedMap.removeOnMapClickListener(clickListener)
            }
            map = loadedMap
        }
        onDispose {
            attached = false
            mapView.removeOnDidFailLoadingMapListener(styleFailedListener)
            mapView.removeOnDidFinishLoadingStyleListener(styleLoadedListener)
            detachMapListeners?.invoke()
        }
    }

    LaunchedEffect(map, darkTheme) {
        val loadedMap = map ?: return@LaunchedEffect
        style = null
        loadedMap.setStyle(Style.Builder().fromUri(if (darkTheme) DARK_STYLE_URL else LIGHT_STYLE_URL))
    }

    LaunchedEffect(style, frame.liveMap, frame.roadSideUnits, focus?.pin) {
        val target = style ?: return@LaunchedEffect
        val features = withContext(Dispatchers.Default) {
            MapLayerFeatures.build(frame.liveMap, frame.roadSideUnits, focus?.pin)
        }
        if (style === target) LiveMapLayers.update(target, features)
    }
    LaunchedEffect(styleFailed, locationShown) { onStatusChange(MapSurfaceStatus(styleFailed, locationShown)) }

    // Only a new fix, style or profile may pass the position on again: MapLibre takes it as a fresh fix and would end
    // the stale state of a lost one.
    LaunchedEffect(style, currentPosition, ownVehicleProfile) {
        val loadedMap = map ?: return@LaunchedEffect
        val loadedStyle = style ?: return@LaunchedEffect
        val position = currentPosition ?: return@LaunchedEffect
        val component = loadedMap.locationComponent
        val shown = component.showPosition(
            context,
            loadedStyle,
            position,
            trackingListener,
            staleListener,
            ownVehicleProfile,
        )
        if (shown) positionStyle = loadedStyle
    }

    // After the position effect, so that the location component and its source are in place.
    LaunchedEffect(style, locationShown, currentPosition, ownVehicleProfile, ownTrailer, ownPositionStale) {
        val loadedMap = map ?: return@LaunchedEffect
        val loadedStyle = style ?: return@LaunchedEffect
        if (!locationShown) return@LaunchedEffect
        currentPosition?.movingHeadingDeg?.let { lastOwnHeading = it }
        // Only behind the vehicle icon and along a heading; the grey dot of a stale position has none.
        val trailerHeading = lastOwnHeading
            ?.takeIf { ownVehicleProfile != null && ownTrailer && !ownPositionStale }
        LiveMapLayers.updateOwnTrailer(loadedStyle, trailerHeading, loadedMap.ownVehicleScale())
    }

    LaunchedEffect(style, locationShown, follow) {
        val loadedMap = map ?: return@LaunchedEffect
        if (locationShown) loadedMap.follow(follow)
    }

    // Once per station: its row keeps updating while the card is open.
    LaunchedEffect(map, focus?.target?.macAddress) {
        val loadedMap = map ?: return@LaunchedEffect
        val pin = latestFocus?.target ?: return@LaunchedEffect
        latestFollowChange(false)
        if (locationShown) loadedMap.follow(false)
        onFocusShown(pin.macAddress)
        loadedMap.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(pin.latitude, pin.longitude), FOCUS_ZOOM),
            FOLLOW_TRANSITION_MS.toInt(),
        )
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/** Forwards the activity lifecycle to [mapView] and destroys it when it leaves the composition. */
@Composable
private fun MapViewLifecycle(mapView: MapView) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!started) {
                    mapView.onStart()
                    started = true
                }
                Lifecycle.Event.ON_RESUME -> if (!resumed) {
                    mapView.onResume()
                    resumed = true
                }
                Lifecycle.Event.ON_PAUSE -> if (resumed) {
                    mapView.onPause()
                    resumed = false
                }
                Lifecycle.Event.ON_STOP -> if (started) {
                    mapView.onStop()
                    started = false
                }
                else -> Unit
            }
        }
        val memoryCallbacks = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() = mapView.onLowMemory()
        }
        lifecycle.addObserver(observer)
        context.applicationContext.registerComponentCallbacks(memoryCallbacks)
        onDispose {
            context.applicationContext.unregisterComponentCallbacks(memoryCallbacks)
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }
}

/**
 * Shows [position] as the own location, with an arrow while moving, or with the upright icon of [vehicleProfile]
 * while CAMs go out with it. MapLibre's own location engine stays off.
 * Returns false without location permission; the activity asks for it when the page opens.
 */
private fun LocationComponent.showPosition(
    context: Context,
    style: Style,
    position: DevicePosition,
    trackingListener: OnCameraTrackingChangedListener,
    staleListener: OnLocationStaleListener,
    vehicleProfile: SremProfile?,
): Boolean {
    val permitted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    // The style is outdated while a new one loads after a theme change.
    if (!permitted || !style.isFullyLoaded) return false
    if (!isLocationComponentActivated) {
        activateLocationComponent(
            LocationComponentActivationOptions.builder(context, style)
                .useDefaultLocationEngine(false)
                .locationComponentOptions(ownPositionOptions(context, vehicleProfile))
                .build(),
        )
        addOnCameraTrackingChangedListener(trackingListener)
        addOnLocationStaleListener(staleListener)
    }
    if (!isLocationComponentEnabled) isLocationComponentEnabled = true
    val options = ownPositionOptions(context, vehicleProfile)
    if (locationComponentOptions.foregroundDrawable() != options.foregroundDrawable()) applyStyle(options)
    // The vehicle icon stays upright like the station icons; the moving arrow is for the plain dot only.
    val mode = if (vehicleProfile == null && position.movingHeadingDeg != null) RenderMode.GPS else RenderMode.NORMAL
    if (renderMode != mode) renderMode = mode
    forceLocationUpdate(position.toLocation())
    return true
}

/**
 * MapLibre's blue dot, or the icon of [vehicleProfile] at about the size of a station marker. A position that has
 * gone stale keeps MapLibre's grey dot, so that a lost fix still shows.
 */
private fun ownPositionOptions(context: Context, vehicleProfile: SremProfile?): LocationComponentOptions {
    val builder = LocationComponentOptions.builder(context)
    vehicleProfile?.iconRes()?.let { icon ->
        builder
            .foregroundDrawable(icon)
            .backgroundDrawable(icon)
            .gpsDrawable(icon)
            .maxZoomIconScale(OWN_VEHICLE_MAX_SCALE)
            .minZoomIconScale(OWN_VEHICLE_MIN_SCALE)
    }
    return builder.build()
}

/** The scale MapLibre gives the own vehicle icon at each zoom level, from its [ownPositionOptions]. */
private fun MapLibreMap.ownVehicleScale(): Expression = interpolate(
    linear(),
    zoom(),
    stop(minZoomLevel, OWN_VEHICLE_MIN_SCALE),
    stop(maxZoomLevel, OWN_VEHICLE_MAX_SCALE),
)

/** Tracks the own position, zooming in from an overview; a pan on the map ends the tracking. */
private fun MapLibreMap.follow(enabled: Boolean) {
    val component = locationComponent
    if (!enabled) {
        if (component.cameraMode != CameraMode.NONE) component.cameraMode = CameraMode.NONE
        return
    }
    if (component.cameraMode == CameraMode.TRACKING) return
    val zoom = FOLLOW_ZOOM.takeIf { cameraPosition.zoom < FOLLOW_MIN_ZOOM }
    component.setCameraMode(CameraMode.TRACKING, FOLLOW_TRANSITION_MS, zoom, null, null, null)
}

private fun DevicePosition.toLocation(): Location = Location("cits-to-go").apply {
    latitude = latitudeE7 / 10_000_000.0
    longitude = longitudeE7 / 10_000_000.0
    time = timeMs
    accuracyM?.let { accuracy = it }
    speedMetersPerSecond?.let { speed = it }
    movingHeadingDeg?.let { bearing = it }
}

private fun SavedCamera.toCameraPosition(): CameraPosition = CameraPosition.Builder()
    .target(LatLng(latitude, longitude))
    .zoom(zoom)
    .bearing(bearing)
    .build()

private fun CameraPosition.toSavedCamera(): SavedCamera? {
    val target = target ?: return null
    return SavedCamera(target.latitude, target.longitude, zoom, bearing)
}

/** A map button that is filled while its function is on. */
