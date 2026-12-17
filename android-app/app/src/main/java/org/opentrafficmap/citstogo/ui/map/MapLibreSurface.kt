package org.opentrafficmap.citstogo.ui.map

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opentrafficmap.citstogo.ui.components.iconRes
import org.opentrafficmap.citstogo.livemap.MapLayerFeatures

import android.Manifest
import android.content.ComponentCallbacks
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.RectF
import android.location.Location
import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import org.maplibre.android.location.OnLocationCameraTransitionListener
import org.maplibre.android.location.OnLocationStaleListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.opentrafficmap.citstogo.gnss.PotiDebug
import org.opentrafficmap.citstogo.livemap.PotiDebugMapLayer
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.SymbolLayer
import org.opentrafficmap.citstogo.livemap.DriverIntersection
import org.opentrafficmap.citstogo.livemap.DriverMapFeatures
import org.opentrafficmap.citstogo.livemap.DriverMapLayers
import org.opentrafficmap.citstogo.livemap.LiveMapFeatures
import org.opentrafficmap.citstogo.livemap.LiveMapLayers
import org.opentrafficmap.citstogo.livemap.MapPresentation
import org.opentrafficmap.citstogo.livemap.MapFocus
import org.opentrafficmap.citstogo.livemap.MapIcons
import org.opentrafficmap.citstogo.livemap.MarkerRef
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.ui.DevicePosition

private const val LIGHT_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val DARK_STYLE_URL = "https://tiles.openfreemap.org/styles/dark"
private const val FOLLOW_ZOOM = 16.0
private const val FOLLOW_MIN_ZOOM = 12.0
private const val FOLLOW_TRANSITION_MS = 750L
private const val FOCUS_ZOOM = 17.0
// Driver View: close and tilted like a navigation map, turning with the course.
private const val DRIVER_ZOOM = 17.5
/** How far from the finger a press still hits a lane, in dp. */
private const val DRIVER_TAP_SLOP_DP = 18f
private const val DRIVER_MIN_ZOOM = 16.0
private const val DRIVER_TILT = 55.0
private const val DRIVER_POSITION_FROM_TOP = 0.75
private val COMPASS_MARGIN = 8.dp
private const val MAX_STYLE_ZOOM = 24f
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
    /** Non-null in the Driver View: draws these intersections and follows the position tilted, heading up. */
    driverIntersections: List<DriverIntersection>? = null,
    /** Height of what covers the bottom of the Driver View map; its compass sits above it. */
    driverBottomOverlayPx: Int = 0,
    /** Draws the poses of the PoTi node while the debug menu is on. */
    potiDebug: PotiDebug? = null,
    /** A press on a lane of the Driver View map: the intersection's key as text, and the lane id. */
    onDriverLaneTap: (String, Int) -> Unit = { _, _ -> },
    /** A press on the Driver View map that hits no lane. */
    onDriverEmptyTap: () -> Unit = {},
) {
    val driverMode = driverIntersections != null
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
    var mapHeightPx by remember { mutableIntStateOf(0) }
    val compassMarginPx = with(LocalDensity.current) { COMPASS_MARGIN.roundToPx() }
    val latestFollowChange by rememberUpdatedState(onFollowChange)
    val latestMarkerTap by rememberUpdatedState(onMarkerTap)
    val latestDriverLaneTap by rememberUpdatedState(onDriverLaneTap)
    val latestDriverEmptyTap by rememberUpdatedState(onDriverEmptyTap)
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
                if (driverMode) {
                    declutter(loaded)
                    DriverMapLayers.addTo(loaded)
                }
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
                val screen = loadedMap.projection.toScreenLocation(point)
                if (driverMode) {
                    // A lane is thin, so the press counts within a small box around the finger.
                    val layers = DriverMapLayers.tappableLayerIds()
                    val slop = DRIVER_TAP_SLOP_DP * mapView.resources.displayMetrics.density
                    val lane = loadedMap.queryRenderedFeatures(
                        RectF(screen.x - slop, screen.y - slop, screen.x + slop, screen.y + slop),
                        *layers,
                    ).minByOrNull { if (it.getStringProperty(DriverMapFeatures.KIND) == DriverMapFeatures.LANE) 0 else 1 }
                    val key = lane?.getStringProperty(DriverMapFeatures.INTERSECTION)
                    val laneId = lane?.getNumberProperty(DriverMapFeatures.LANE_ID)
                    if (key != null && laneId != null) {
                        latestDriverLaneTap(key, laneId.toInt())
                    } else {
                        latestDriverEmptyTap()
                    }
                    return@OnMapClickListener true
                }
                val tapped = loadedMap
                    .queryRenderedFeatures(
                        screen,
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
    LaunchedEffect(style, driverIntersections) {
        val target = style ?: return@LaunchedEffect
        val intersections = driverIntersections ?: return@LaunchedEffect
        val features = withContext(Dispatchers.Default) {
            DriverMapFeatures.build(intersections) { ContextCompat.getColor(currentContext, it) }
        }
        if (style === target) DriverMapLayers.update(target, features)
    }
    LaunchedEffect(style, potiDebug) {
        val target = style ?: return@LaunchedEffect
        PotiDebugMapLayer.update(target, potiDebug)
    }
    LaunchedEffect(styleFailed, locationShown) { onStatusChange(MapSurfaceStatus(styleFailed, locationShown)) }

    // MapLibre treats every forced location as a fresh fix, so only re-send on a real change.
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
            driverMode,
        )
        if (shown) positionStyle = loadedStyle
    }

    // After the position effect, so that the location component and its source are in place.
    LaunchedEffect(style, locationShown, currentPosition, ownVehicleProfile, ownTrailer, ownPositionStale) {
        val loadedMap = map ?: return@LaunchedEffect
        val loadedStyle = style ?: return@LaunchedEffect
        if (!locationShown) return@LaunchedEffect
        currentPosition?.headingDeg?.let { lastOwnHeading = it }
        // The arrow has no stale variant of its own; the grey dot takes its place.
        if (driverMode) loadedMap.locationComponent.showDriverArrow(!ownPositionStale && currentPosition?.headingDeg != null)
        // Only behind the vehicle icon and along a heading; the grey dot of a stale position has none.
        val trailerHeading = lastOwnHeading
            ?.takeIf { ownVehicleProfile != null && ownTrailer && !ownPositionStale }
        LiveMapLayers.updateOwnTrailer(loadedStyle, trailerHeading, loadedMap.ownVehicleScale())
    }

    LaunchedEffect(style, locationShown, follow, mapHeightPx) {
        val loadedMap = map ?: return@LaunchedEffect
        if (locationShown) loadedMap.follow(follow, driverMode, mapHeightPx)
    }

    LaunchedEffect(map, driverBottomOverlayPx) {
        val settings = map?.uiSettings ?: return@LaunchedEffect
        if (!driverMode) return@LaunchedEffect
        settings.compassGravity = Gravity.BOTTOM or Gravity.START
        settings.setCompassMargins(compassMarginPx, 0, 0, driverBottomOverlayPx + compassMarginPx)
    }

    // Once per station: its row keeps updating while the card is open.
    LaunchedEffect(map, focus?.target?.macAddress) {
        val loadedMap = map ?: return@LaunchedEffect
        val pin = latestFocus?.target ?: return@LaunchedEffect
        latestFollowChange(false)
        if (locationShown) loadedMap.follow(false, driverMode, mapHeightPx)
        onFocusShown(pin.macAddress)
        loadedMap.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(pin.latitude, pin.longitude), FOCUS_ZOOM),
            FOLLOW_TRANSITION_MS.toInt(),
        )
    }

    AndroidView(factory = { mapView }, modifier = modifier.onSizeChanged { mapHeightPx = it.height })
}

/**
 * Removes what hides the road at a tilted, close view: 3D buildings (their flat footprints stay) and the icons of
 * shops, restaurants and other points of interest. Layer names as in the OpenFreeMap styles.
 */
private fun declutter(style: Style) {
    for (layer in style.layers) {
        if (layer is FillExtrusionLayer || layer is SymbolLayer && layer.sourceLayer == "poi") {
            layer.setProperties(visibility(Property.NONE))
        } else if (layer.id == "building") {
            layer.maxZoom = MAX_STYLE_ZOOM
        }
    }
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
 * Shows [position] as a dot (with an arrow while moving) or as the [vehicleProfile] icon while CAMs are
 * sent. Returns false without location permission.
 */
private fun LocationComponent.showPosition(
    context: Context,
    style: Style,
    position: DevicePosition,
    trackingListener: OnCameraTrackingChangedListener,
    staleListener: OnLocationStaleListener,
    vehicleProfile: SremProfile?,
    driver: Boolean,
): Boolean {
    val permitted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    // The style is outdated while a new one loads after a theme change.
    if (!permitted || !style.isFullyLoaded) return false
    if (!isLocationComponentActivated) {
        activateLocationComponent(
            LocationComponentActivationOptions.builder(context, style)
                .useDefaultLocationEngine(false)
                .locationComponentOptions(ownPositionOptions(context, vehicleProfile, driver))
                .build(),
        )
        addOnCameraTrackingChangedListener(trackingListener)
        addOnLocationStaleListener(staleListener)
    }
    if (!isLocationComponentEnabled) isLocationComponentEnabled = true
    val options = ownPositionOptions(context, vehicleProfile, driver)
    if (locationComponentOptions.foregroundDrawable() != options.foregroundDrawable() ||
        locationComponentOptions.gpsDrawable() != options.gpsDrawable()
    ) {
        applyStyle(options)
    }
    // The vehicle icon stays upright like the station icons; the moving arrow is for the plain dot only.
    if (driver) {
        showDriverArrow(position.headingDeg != null)
    } else {
        val mode = if (vehicleProfile == null && position.headingDeg != null) RenderMode.GPS else RenderMode.NORMAL
        if (renderMode != mode) renderMode = mode
    }
    forceLocationUpdate(position.toLocation())
    return true
}

/** The arrow while there is a direction to point in, else the plain dot. */
private fun LocationComponent.showDriverArrow(shown: Boolean) {
    val mode = if (shown) RenderMode.GPS else RenderMode.NORMAL
    if (renderMode != mode) renderMode = mode
}

private fun ownPositionOptions(context: Context, vehicleProfile: SremProfile?, driver: Boolean): LocationComponentOptions {
    val builder = LocationComponentOptions.builder(context)
    if (driver) return builder.gpsDrawable(R.drawable.ic_driver_arrow).minZoomIconScale(1f).build()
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

private fun MapLibreMap.ownVehicleScale(): Expression = interpolate(
    linear(),
    zoom(),
    stop(minZoomLevel, OWN_VEHICLE_MIN_SCALE),
    stop(maxZoomLevel, OWN_VEHICLE_MAX_SCALE),
)

/**
 * Tracks the own position, zooming in from an overview; a pan on the map ends the tracking. The Driver View keeps the
 * position low on the screen, so that most of the map shows the road ahead.
 */
private fun MapLibreMap.follow(enabled: Boolean, driver: Boolean, mapHeightPx: Int) {
    val component = locationComponent
    if (!enabled) {
        if (component.cameraMode != CameraMode.NONE) component.cameraMode = CameraMode.NONE
        return
    }
    val mode = if (driver) CameraMode.TRACKING_GPS else CameraMode.TRACKING
    if (!driver) {
        if (component.cameraMode == mode) return
        val zoom = FOLLOW_ZOOM.takeIf { cameraPosition.zoom < FOLLOW_MIN_ZOOM }
        component.setCameraMode(mode, FOLLOW_TRANSITION_MS, zoom, null, null, null)
        return
    }
    // The camera centres the position in the area below the top padding.
    val padding = doubleArrayOf(0.0, mapHeightPx * (2 * DRIVER_POSITION_FROM_TOP - 1), 0.0, 0.0)
    if (component.cameraMode == mode) {
        component.paddingWhileTracking(padding)
        return
    }
    val zoom = DRIVER_ZOOM.takeIf { cameraPosition.zoom < DRIVER_MIN_ZOOM }
    // MapLibre ignores padding changes while the transition into tracking runs.
    val applyPadding = object : OnLocationCameraTransitionListener {
        override fun onLocationCameraTransitionFinished(cameraMode: Int) = component.paddingWhileTracking(padding)

        override fun onLocationCameraTransitionCanceled(cameraMode: Int) = Unit
    }
    component.setCameraMode(mode, FOLLOW_TRANSITION_MS, zoom, null, DRIVER_TILT, applyPadding)
}

private fun DevicePosition.toLocation(): Location = Location("cits-to-go").apply {
    latitude = latitudeE7 / 10_000_000.0
    longitude = longitudeE7 / 10_000_000.0
    time = timeMs
    accuracyM?.let { accuracy = it }
    speedMetersPerSecond?.let { speed = it }
    headingDeg?.let { bearing = it }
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
