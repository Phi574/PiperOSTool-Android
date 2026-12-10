package com.piperostool

import android.animation.ValueAnimator
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import android.view.animation.AccelerateDecelerateInterpolator

class FakeMapActivity : AppCompatActivity() {
    private enum class MapLayer(val key: String) {
        NORMAL("normal"),
        SATELLITE("satellite"),
        TERRAIN("terrain")
    }

    private enum class SelectionTarget {
        FIXED,
        START,
        END,
        WAYPOINT
    }

    private lateinit var root: View
    private lateinit var toolbar: View
    private lateinit var controls: View
    private lateinit var map: MapView
    private lateinit var statusView: TextView
    private lateinit var selectionHint: TextView
    private lateinit var routeInfo: TextView
    private lateinit var modeSelector: PiperSegmentedSelector
    private lateinit var mapLayerSelector: PiperSegmentedSelector
    private lateinit var pointGroup: View
    private lateinit var pointSelector: PiperSegmentedSelector
    private lateinit var travelSelector: PiperSegmentedSelector
    private lateinit var travelScroll: View
    private lateinit var speedLabel: TextView
    private lateinit var speedSeek: SeekBar
    private lateinit var routeOptions: View
    private lateinit var waypointActions: View
    private lateinit var naturalStops: SwitchMaterial
    private lateinit var routeLoop: SwitchMaterial
    private lateinit var startButton: MaterialButton
    private lateinit var stopButton: MaterialButton
    private lateinit var currentLocationButton: ImageButton
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var scenarioMode = MockScenarioMode.FIXED
    private var mapLayer = MapLayer.NORMAL
    private var pendingModeSwitch: MockScenarioMode? = null
    private var selectionTarget = SelectionTarget.FIXED
    private var travelMode = MockTravelMode.MOTORBIKE
    private var speedKmh = travelMode.defaultSpeedKmh
    private var fixedPoint: RoutePoint? = null
    private var routeStart: RoutePoint? = null
    private var routeEnd: RoutePoint? = null
    private val routeWaypoints = mutableListOf<RoutePoint>()
    private var routePoints = emptyList<RoutePoint>()
    private var suggestedRoutes = emptyList<PlannedMockRoute>()
    private var routeLoading = false
    private var fixedMarker: Marker? = null
    private var startMarker: Marker? = null
    private var endMarker: Marker? = null
    private val waypointMarkers = mutableListOf<Marker>()
    private var routeLine: Polyline? = null
    private var liveMarker: Marker? = null
    private var liveMarkerPoint: RoutePoint? = null
    private var liveMarkerAnimator: ValueAnimator? = null
    private var pendingPermissionAction: (() -> Unit)? = null
    private var receiverRegistered = false
    private var lastErrorShown: String? = null
    private var locationRequestId = 0
    private var locationCancellation: CancellationTokenSource? = null

    private val routeExecutor = Executors.newSingleThreadExecutor()
    private val routeGeneration = AtomicInteger()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val locationGranted =
            result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
        if (locationGranted) {
            pendingPermissionAction?.invoke()
        } else {
            Toast.makeText(
                this,
                R.string.fake_map_permission_needed,
                Toast.LENGTH_LONG
            ).show()
        }
        pendingPermissionAction = null
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            renderServiceState()
            val pendingMode = pendingModeSwitch
            if (pendingMode != null && !MockLocationService.snapshot.running) {
                pendingModeSwitch = null
                applyScenarioMode(pendingMode)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.BLACK

        Configuration.getInstance().load(
            this,
            getSharedPreferences("osmdroid", MODE_PRIVATE)
        )
        Configuration.getInstance().userAgentValue =
            "${packageName}/${AppVersion.name(this)}"
        setContentView(R.layout.activity_fake_map)
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        bindViews()
        applyInsets()
        configureMap()
        configureControls()
        PiperCoreGate.guard(this, "PiperOS Fake Map GPS") {
            restoreScenario()
            renderMode()
            renderServiceState()
        }
    }

    override fun onStart() {
        super.onStart()
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                stateReceiver,
                IntentFilter(MockLocationService.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        if (::modeSelector.isInitialized) modeSelector.refresh(animate = false)
        if (::mapLayerSelector.isInitialized) mapLayerSelector.refresh(animate = false)
        if (::pointSelector.isInitialized) pointSelector.refresh(animate = false)
        if (::travelSelector.isInitialized) travelSelector.refresh(animate = false)
        renderServiceState()
    }

    override fun onPause() {
        map.onPause()
        super.onPause()
    }

    override fun onStop() {
        if (receiverRegistered) {
            unregisterReceiver(stateReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        locationRequestId++
        locationCancellation?.cancel()
        routeExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun bindViews() {
        root = findViewById(R.id.fakeMapRoot)
        toolbar = findViewById(R.id.fakeMapToolbar)
        controls = findViewById(R.id.fakeMapControls)
        map = findViewById(R.id.fakeMapView)
        statusView = findViewById(R.id.fakeMapStatus)
        selectionHint = findViewById(R.id.fakeMapSelectionHint)
        routeInfo = findViewById(R.id.fakeMapRouteInfo)
        pointGroup = findViewById(R.id.fakeMapPointGroup)
        travelScroll = findViewById(R.id.fakeMapTravelScroll)
        speedLabel = findViewById(R.id.fakeMapSpeedLabel)
        speedSeek = findViewById(R.id.fakeMapSpeed)
        routeOptions = findViewById(R.id.fakeMapRouteOptions)
        waypointActions = findViewById(R.id.fakeMapWaypointActions)
        naturalStops = findViewById(R.id.switchNaturalStops)
        routeLoop = findViewById(R.id.switchRouteLoop)
        startButton = findViewById(R.id.btnStartMock)
        stopButton = findViewById(R.id.btnStopMock)
        currentLocationButton = findViewById(R.id.btnUseCurrentLocation)
    }

    private fun applyInsets() {
        val toolbarTop = toolbar.paddingTop
        val controlsBottom = controls.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.setPadding(
                toolbar.paddingLeft,
                toolbarTop + bars.top,
                toolbar.paddingRight,
                toolbar.paddingBottom
            )
            toolbar.layoutParams = toolbar.layoutParams.apply {
                height = resources.getDimensionPixelSize(R.dimen.fake_map_toolbar_height) +
                    bars.top
            }
            controls.setPadding(
                controls.paddingLeft,
                controls.paddingTop,
                controls.paddingRight,
                controlsBottom + bars.bottom
            )
            insets
        }
    }

    private fun configureMap() {
        mapLayer = loadMapLayer()
        map.setTileSource(tileSource(mapLayer))
        map.setMultiTouchControls(true)
        map.setBuiltInZoomControls(false)
        map.controller.setZoom(14.0)
        map.controller.setCenter(DEFAULT_CENTER)
        map.overlays += CopyrightOverlay(this)
        map.overlays += MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(point: GeoPoint): Boolean {
                selectPoint(RoutePoint(point.latitude, point.longitude))
                return true
            }

            override fun longPressHelper(point: GeoPoint): Boolean {
                selectPoint(RoutePoint(point.latitude, point.longitude))
                return true
            }
        })
    }

    private fun configureControls() {
        findViewById<View>(R.id.btnFakeMapBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnMockSettings).setOnClickListener {
            openMockLocationSettings()
        }
        currentLocationButton.setOnClickListener {
            withLocationPermission(::useCurrentLocation)
        }

        modeSelector = PiperSegmentedSelector.bind(
            root = root,
            selectorId = R.id.fakeMapModeGroup,
            optionsId = R.id.fakeMapModeOptions,
            indicatorId = R.id.fakeMapModeIndicator,
            itemIds = listOf(R.id.btnModeFixed, R.id.btnModeRoute),
            initialSelection = R.id.btnModeFixed
        ) { checkedId ->
            val requestedMode = if (checkedId == R.id.btnModeRoute) {
                MockScenarioMode.ROUTE
            } else {
                MockScenarioMode.FIXED
            }
            if (requestedMode == scenarioMode) return@bind
            if (pendingModeSwitch != null) {
                modeSelector.select(modeButtonId(scenarioMode), animate = false)
                return@bind
            }
            val state = MockLocationService.snapshot
            if (state.running) {
                modeSelector.select(modeButtonId(scenarioMode), animate = false)
                val activeMode = if (state.mode == MockScenarioMode.ROUTE) {
                    getString(R.string.fake_map_route)
                } else {
                    getString(R.string.fake_map_fixed)
                }
                val nextMode = if (requestedMode == MockScenarioMode.ROUTE) {
                    getString(R.string.fake_map_route)
                } else {
                    getString(R.string.fake_map_fixed)
                }
                PiperDialog.showConfirm(
                    context = this,
                    title = getString(R.string.fake_map_switch_mode_title),
                    message = getString(R.string.fake_map_switch_mode_message, activeMode, nextMode),
                    positiveLabel = getString(R.string.fake_map_stop_and_switch),
                    negativeLabel = getString(R.string.fake_map_keep_running),
                    destructive = true
                ) {
                    pendingModeSwitch = requestedMode
                    setModeSelectorEnabled(false)
                    MockLocationService.sendAction(this, MockLocationService.ACTION_STOP)
                    if (!MockLocationService.snapshot.running) applyPendingModeSwitch()
                }
            } else {
                applyScenarioMode(requestedMode)
            }
        }
        mapLayerSelector = PiperSegmentedSelector.bind(
            root = root,
            selectorId = R.id.fakeMapLayerGroup,
            optionsId = R.id.fakeMapLayerOptions,
            indicatorId = R.id.fakeMapLayerIndicator,
            itemIds = listOf(R.id.btnMapLayerNormal, R.id.btnMapLayerSatellite, R.id.btnMapLayerTerrain),
            initialSelection = mapLayerButtonId(mapLayer)
        ) { checkedId ->
            mapLayer = when (checkedId) {
                R.id.btnMapLayerSatellite -> MapLayer.SATELLITE
                R.id.btnMapLayerTerrain -> MapLayer.TERRAIN
                else -> MapLayer.NORMAL
            }
            getSharedPreferences(PREFS_FAKE_MAP, MODE_PRIVATE)
                .edit().putString(KEY_MAP_LAYER, mapLayer.key).apply()
            map.setTileSource(tileSource(mapLayer))
            map.invalidate()
        }
        pointSelector = PiperSegmentedSelector.bind(
            root = root,
            selectorId = R.id.fakeMapPointGroup,
            optionsId = R.id.fakeMapPointOptions,
            indicatorId = R.id.fakeMapPointIndicator,
            itemIds = listOf(R.id.btnPickStart, R.id.btnPickEnd, R.id.btnPickWaypoint),
            initialSelection = R.id.btnPickStart
        ) { checkedId ->
            selectionTarget = when (checkedId) {
                R.id.btnPickEnd -> SelectionTarget.END
                R.id.btnPickWaypoint -> SelectionTarget.WAYPOINT
                else -> SelectionTarget.START
            }
            renderSelectionHint()
        }
        travelSelector = PiperSegmentedSelector.bind(
            root = root,
            selectorId = R.id.fakeMapTravelGroup,
            optionsId = R.id.fakeMapTravelOptions,
            indicatorId = R.id.fakeMapTravelIndicator,
            itemIds = listOf(
                R.id.btnTravelWalk,
                R.id.btnTravelMotorbike,
                R.id.btnTravelCar,
                R.id.btnTravelPlane
            ),
            initialSelection = R.id.btnTravelMotorbike
        ) { checkedId ->
            travelMode = when (checkedId) {
                R.id.btnTravelWalk -> MockTravelMode.WALK
                R.id.btnTravelCar -> MockTravelMode.CAR
                R.id.btnTravelPlane -> MockTravelMode.PLANE
                else -> MockTravelMode.MOTORBIKE
            }
            configureSpeed(travelMode.defaultSpeedKmh)
            if (routeStart != null && routeEnd != null) calculateRoute()
        }
        speedSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                speedKmh = (progress + 1).toDouble()
                renderSpeed()
                renderRouteInfo()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        startButton.setOnClickListener {
            val state = MockLocationService.snapshot
            when {
                state.running && state.paused ->
                    MockLocationService.sendAction(this, MockLocationService.ACTION_RESUME)
                state.running ->
                    MockLocationService.sendAction(this, MockLocationService.ACTION_PAUSE)
                else -> beginSimulation()
            }
        }
        stopButton.setOnClickListener {
            MockLocationService.sendAction(this, MockLocationService.ACTION_STOP)
        }
        findViewById<View>(R.id.btnRouteSuggestions).setOnClickListener {
            if (routeStart == null || routeEnd == null) {
                Toast.makeText(this, R.string.fake_map_pick_route_points_first, Toast.LENGTH_SHORT).show()
            } else {
                calculateRoute(showChooser = true)
            }
        }
        findViewById<View>(R.id.btnUndoWaypoint).setOnClickListener {
            if (routeWaypoints.isNotEmpty()) {
                routeWaypoints.removeAt(routeWaypoints.lastIndex)
                renderSelectionHint()
                calculateRoute()
            } else {
                Toast.makeText(this, R.string.fake_map_no_waypoints, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun restoreScenario() {
        val saved = MockRouteStore.load(this) ?: return
        scenarioMode = saved.mode
        travelMode = saved.travelMode
        speedKmh = saved.speedKmh
        naturalStops.isChecked = saved.naturalStops
        routeLoop.isChecked = saved.loop
        if (saved.mode == MockScenarioMode.FIXED) {
            fixedPoint = saved.points.firstOrNull()
            modeSelector.select(R.id.btnModeFixed, animate = false)
        } else {
            routePoints = saved.points
            routeStart = saved.points.firstOrNull()
            routeEnd = saved.points.lastOrNull()
            modeSelector.select(R.id.btnModeRoute, animate = false)
            travelSelector.select(travelButtonId(saved.travelMode), animate = false)
        }
        configureSpeed(saved.speedKmh)
        redrawMap()
        saved.points.firstOrNull()?.let {
            map.controller.setCenter(GeoPoint(it.latitude, it.longitude))
        }
    }

    private fun renderMode() {
        val routeMode = scenarioMode == MockScenarioMode.ROUTE
        pointGroup.visibility = if (routeMode) View.VISIBLE else View.GONE
        travelScroll.visibility = if (routeMode) View.VISIBLE else View.GONE
        speedLabel.visibility = if (routeMode) View.VISIBLE else View.GONE
        speedSeek.visibility = if (routeMode) View.VISIBLE else View.GONE
        routeOptions.visibility = if (routeMode) View.VISIBLE else View.GONE
        waypointActions.visibility = if (routeMode) View.VISIBLE else View.GONE
        if (!routeMode) selectionTarget = SelectionTarget.FIXED
        renderSelectionHint()
        renderRouteInfo()
        redrawMap()
    }

    private fun applyScenarioMode(mode: MockScenarioMode) {
        pendingModeSwitch = null
        setModeSelectorEnabled(true)
        routeGeneration.incrementAndGet()
        routeLoading = false
        suggestedRoutes = emptyList()
        startButton.isEnabled = true
        scenarioMode = mode
        selectionTarget = if (mode == MockScenarioMode.FIXED) {
            SelectionTarget.FIXED
        } else {
            SelectionTarget.START
        }
        modeSelector.select(modeButtonId(mode), animate = true)
        renderMode()
    }

    private fun applyPendingModeSwitch() {
        pendingModeSwitch?.let(::applyScenarioMode)
    }

    private fun setModeSelectorEnabled(enabled: Boolean) {
        listOf(R.id.btnModeFixed, R.id.btnModeRoute).forEach { id ->
            root.findViewById<View>(id).isEnabled = enabled
            root.findViewById<View>(id).alpha = if (enabled) 1f else 0.55f
        }
    }

    private fun renderSelectionHint() {
        val selectedButtonId = when (selectionTarget) {
            SelectionTarget.FIXED -> View.NO_ID
            SelectionTarget.START -> R.id.btnPickStart
            SelectionTarget.END -> R.id.btnPickEnd
            SelectionTarget.WAYPOINT -> R.id.btnPickWaypoint
        }
        if (selectedButtonId != View.NO_ID) {
            pointSelector.select(selectedButtonId, animate = false)
        }
        selectionHint.setText(
            when (selectionTarget) {
                SelectionTarget.FIXED -> R.string.fake_map_pick_fixed
                SelectionTarget.START -> R.string.fake_map_pick_start
                SelectionTarget.END -> R.string.fake_map_pick_end
                SelectionTarget.WAYPOINT -> {
                    selectionHint.text = getString(
                        R.string.fake_map_pick_waypoint_count,
                        routeWaypoints.size,
                        MAX_WAYPOINTS
                    )
                    return
                }
            }
        )
    }

    private fun selectPoint(point: RoutePoint) {
        when (selectionTarget) {
            SelectionTarget.FIXED -> {
                fixedPoint = point
                saveDraftIfReady()
            }
            SelectionTarget.START -> {
                routeStart = point
                routePoints = emptyList()
                routeWaypoints.clear()
                selectionTarget = SelectionTarget.END
                pointSelector.select(R.id.btnPickEnd)
            }
            SelectionTarget.END -> {
                routeEnd = point
                routePoints = emptyList()
            }
            SelectionTarget.WAYPOINT -> {
                if (routeStart == null || routeEnd == null) {
                    Toast.makeText(this, R.string.fake_map_pick_route_points_first, Toast.LENGTH_SHORT).show()
                    return
                }
                if (routeWaypoints.size >= MAX_WAYPOINTS) {
                    Toast.makeText(this, R.string.fake_map_waypoint_limit, Toast.LENGTH_SHORT).show()
                    return
                }
                routeWaypoints += point
                routePoints = emptyList()
            }
        }
        renderSelectionHint()
        redrawMap()
        renderRouteInfo()
        if (scenarioMode == MockScenarioMode.ROUTE &&
            routeStart != null &&
            routeEnd != null
        ) {
            calculateRoute()
        }
    }

    private fun calculateRoute(showChooser: Boolean = false) {
        val start = routeStart ?: return
        val end = routeEnd ?: return
        val controlPoints = listOf(start) + routeWaypoints + end
        val generation = routeGeneration.incrementAndGet()
        routeLoading = true
        routeInfo.setText(R.string.fake_map_route_loading)
        startButton.isEnabled = false
        routeExecutor.execute {
            val results = MockRoutePlanner.planAlternatives(controlPoints, travelMode)
            runOnUiThread {
                if (generation != routeGeneration.get() || isFinishing || isDestroyed) {
                    return@runOnUiThread
                }
                routeLoading = false
                suggestedRoutes = results
                routePoints = results.firstOrNull()?.points.orEmpty().ifEmpty { controlPoints }
                startButton.isEnabled = true
                redrawMap()
                renderRouteInfo()
                saveDraftIfReady()
                if (results.firstOrNull()?.usedFallback == true) {
                    Toast.makeText(
                        this,
                        R.string.fake_map_route_failed,
                        Toast.LENGTH_LONG
                    ).show()
                } else if (showChooser && results.size > 1) {
                    showRouteSuggestions(results)
                }
            }
        }
    }

    private fun showRouteSuggestions(routes: List<PlannedMockRoute>) {
        val labels = routes.mapIndexed { index, route ->
            val duration = route.distanceMeters / (speedKmh / 3.6)
            "Tuyến ${index + 1} • %.1f km • %s".format(route.distanceMeters / 1_000.0, formatDuration(duration))
        }.toTypedArray()
        val selected = routes.indexOfFirst { it.points == routePoints }.coerceAtLeast(0)
        PiperActionSheet.showSingleSelect(
            context = this,
            title = "Chọn tuyến đường",
            choices = labels.mapIndexed { index, label ->
                PiperSheetChoice(index.toString(), label, selected == index)
            },
            onSelect = { key ->
                routePoints = routes[key.toInt()].points
                redrawMap()
                renderRouteInfo()
                saveDraftIfReady()
            },
            onRemove = {},
            onAdd = {}
        )
    }

    private fun redrawMap() {
        listOfNotNull(fixedMarker, startMarker, endMarker, routeLine).forEach {
            map.overlays.remove(it)
        }
        waypointMarkers.forEach { map.overlays.remove(it) }
        waypointMarkers.clear()
        fixedMarker = null
        startMarker = null
        endMarker = null
        routeLine = null

        fixedPoint?.takeIf { scenarioMode == MockScenarioMode.FIXED }?.let { point ->
            fixedMarker = addMarker(
                point,
                getString(R.string.fake_map_fixed),
                R.drawable.ic_map_marker_start
            )
        }
        if (scenarioMode == MockScenarioMode.ROUTE) {
            val visibleRoute = routePoints.takeIf { it.size >= 2 }
                ?: listOfNotNull(routeStart) + routeWaypoints + listOfNotNull(routeEnd)
            if (visibleRoute.size >= 2) {
                routeLine = Polyline(map).apply {
                    outlinePaint.color = 0xFF4D8DFF.toInt()
                    outlinePaint.strokeWidth = 4.5f * resources.displayMetrics.density
                    setPoints(visibleRoute.map { GeoPoint(it.latitude, it.longitude) })
                }
                map.overlays.add(routeLine)
                map.post {
                    val geoPoints = visibleRoute.map { GeoPoint(it.latitude, it.longitude) }
                    map.zoomToBoundingBox(BoundingBox.fromGeoPoints(geoPoints), true, 72)
                }
            }
            routeStart?.let {
                startMarker = addMarker(
                    it,
                    getString(R.string.fake_map_pick_start),
                    R.drawable.ic_map_marker_start
                )
            }
            routeEnd?.let {
                endMarker = addMarker(
                    it,
                    getString(R.string.fake_map_pick_end),
                    R.drawable.ic_map_marker_end
                )
            }
            routeWaypoints.forEachIndexed { index, point ->
                waypointMarkers += addMarker(
                    point,
                    getString(R.string.fake_map_waypoint_number, index + 1),
                    R.drawable.ic_location_pin,
                    tint = WAYPOINT_TINT
                )
            }
        }
        liveMarker?.let { marker ->
            map.overlays.remove(marker)
            map.overlays.add(marker)
        }
        map.invalidate()
    }

    private fun addMarker(
        point: RoutePoint,
        label: String,
        iconResource: Int,
        tint: Int? = null
    ): Marker =
        Marker(map).apply {
            position = GeoPoint(point.latitude, point.longitude)
            title = label
            icon = compactMarkerIcon(iconResource, tint)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            map.overlays.add(this)
        }

    private val markerBitmaps = mutableMapOf<Pair<Int, Int?>, android.graphics.Bitmap>()

    private fun compactMarkerIcon(resource: Int, tint: Int? = null): android.graphics.drawable.Drawable {
        val size = (24 * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val bitmap = markerBitmaps.getOrPut(resource to tint) {
            requireNotNull(ContextCompat.getDrawable(this, resource)).mutate().apply {
                tint?.let(::setTint)
            }.toBitmap(size, size)
        }
        return android.graphics.drawable.BitmapDrawable(resources, bitmap).apply {
            setBounds(0, 0, size, size)
        }
    }

    private fun configureSpeed(value: Double) {
        speedSeek.max = (travelMode.maximumSpeedKmh - 1).coerceAtLeast(1)
        speedSeek.progress = (value.roundToInt() - 1).coerceIn(0, speedSeek.max)
        speedKmh = speedSeek.progress + 1.0
        renderSpeed()
    }

    private fun renderSpeed() {
        speedLabel.text = getString(R.string.fake_map_speed, speedKmh)
    }

    private fun renderRouteInfo() {
        if (scenarioMode == MockScenarioMode.FIXED) {
            routeInfo.text = fixedPoint?.let {
                getString(R.string.fake_map_coordinates, it.latitude, it.longitude)
            }.orEmpty()
            return
        }
        if (routeLoading) {
            routeInfo.setText(R.string.fake_map_route_loading)
            return
        }
        if (routePoints.size < 2) {
            routeInfo.text = listOfNotNull(
                routeStart?.let { "A: %.5f, %.5f".format(it.latitude, it.longitude) },
                routeEnd?.let { "B: %.5f, %.5f".format(it.latitude, it.longitude) }
            ).joinToString("  •  ")
            return
        }
        val distance = RouteProgressor(routePoints).totalDistanceMeters
        val durationSeconds = distance / (speedKmh / 3.6)
        routeInfo.text = getString(
            R.string.fake_map_route_ready,
            distance / 1_000.0,
            formatDuration(durationSeconds)
        ) + if (routeWaypoints.isEmpty()) "" else " • " +
            getString(R.string.fake_map_route_waypoint_count, routeWaypoints.size)
    }

    private fun beginSimulation() {
        val scenario = createScenario() ?: return
        MockRouteStore.save(this, scenario)
        withLocationPermission {
            if (!MockLocationService.isMockLocationEnabled(this)) {
                Toast.makeText(
                    this,
                    R.string.fake_map_mock_not_selected,
                    Toast.LENGTH_LONG
                ).show()
                openMockLocationSettings()
            } else {
                MockLocationService.start(this)
            }
        }
    }

    private fun createScenario(): MockScenario? {
        val points = if (scenarioMode == MockScenarioMode.FIXED) {
            listOfNotNull(fixedPoint)
        } else {
            routePoints
        }
        if (points.isEmpty()) {
            Toast.makeText(
                this,
                if (scenarioMode == MockScenarioMode.FIXED) {
                    R.string.fake_map_select_point
                } else {
                    R.string.fake_map_select_route_points
                },
                Toast.LENGTH_SHORT
            ).show()
            return null
        }
        return MockScenario(
            mode = scenarioMode,
            travelMode = travelMode,
            speedKmh = speedKmh,
            naturalStops = scenarioMode == MockScenarioMode.ROUTE && naturalStops.isChecked,
            loop = scenarioMode == MockScenarioMode.ROUTE && routeLoop.isChecked,
            points = points
        )
    }

    private fun saveDraftIfReady() {
        createScenarioSilently()?.let { MockRouteStore.save(this, it) }
    }

    private fun createScenarioSilently(): MockScenario? {
        val points = if (scenarioMode == MockScenarioMode.FIXED) {
            listOfNotNull(fixedPoint)
        } else {
            routePoints
        }
        if (points.isEmpty()) return null
        return MockScenario(
            mode = scenarioMode,
            travelMode = travelMode,
            speedKmh = speedKmh,
            naturalStops = naturalStops.isChecked,
            loop = routeLoop.isChecked,
            points = points
        )
    }

    private fun renderServiceState() {
        val state = MockLocationService.snapshot
        if (state.error != null && state.error != lastErrorShown) {
            lastErrorShown = state.error
            Toast.makeText(this, state.error, Toast.LENGTH_LONG).show()
        }
        val pointLabel = state.point?.let {
            getString(R.string.fake_map_coordinates, it.latitude, it.longitude)
        }.orEmpty()
        statusView.text = when {
            state.arrived -> getString(R.string.fake_map_arrived)
            state.running && state.paused ->
                getString(R.string.fake_map_paused, pointLabel)
            state.running ->
                getString(R.string.fake_map_running, pointLabel)
            MockLocationService.isMockLocationEnabled(this) ->
                getString(R.string.fake_map_ready)
            else -> getString(R.string.fake_map_setup_required)
        }
        startButton.setText(
            when {
                state.running && state.paused -> R.string.fake_map_resume
                state.running -> R.string.fake_map_pause
                else -> R.string.fake_map_start
            }
        )
        startButton.setIconResource(
            if (state.running && !state.paused) {
                R.drawable.ic_media_pause
            } else {
                R.drawable.ic_media_play
            }
        )
        stopButton.visibility = if (state.running) View.VISIBLE else View.GONE
        if (state.running && state.point != null) {
            animateLiveMarker(state.point)
        } else {
            liveMarkerAnimator?.cancel()
            liveMarker?.let(map.overlays::remove)
            liveMarker = null
            liveMarkerPoint = null
            map.invalidate()
        }
    }

    private fun animateLiveMarker(target: RoutePoint) {
        val marker = liveMarker ?: addMarker(target, "GPS đang mô phỏng", R.drawable.ic_location_crosshair).also {
            liveMarker = it
            liveMarkerPoint = target
            map.controller.animateTo(GeoPoint(target.latitude, target.longitude))
            return
        }
        val start = liveMarkerPoint ?: target
        liveMarkerAnimator?.cancel()
        liveMarkerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 800L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                val fraction = animator.animatedFraction.toDouble()
                marker.position = GeoPoint(
                    start.latitude + (target.latitude - start.latitude) * fraction,
                    start.longitude + (target.longitude - start.longitude) * fraction
                )
                map.invalidate()
            }
            start()
        }
        liveMarkerPoint = target
        map.controller.animateTo(GeoPoint(target.latitude, target.longitude))
    }

    private fun useCurrentLocation() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(
                this,
                R.string.fake_map_permission_needed,
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val requestId = ++locationRequestId
        locationCancellation?.cancel()
        val cancellation = CancellationTokenSource()
        locationCancellation = cancellation
        currentLocationButton.isEnabled = false
        Toast.makeText(this, R.string.fake_map_location_fetching, Toast.LENGTH_SHORT).show()
        fusedLocationClient.getCurrentLocation(
            Priority.PRIORITY_HIGH_ACCURACY,
            cancellation.token
        ).addOnCompleteListener { task ->
            if (requestId != locationRequestId || isFinishing || isDestroyed) return@addOnCompleteListener
            currentLocationButton.isEnabled = true
            locationCancellation = null
            val location = runCatching { task.result }.getOrNull() ?: lastKnownLocation()
            if (location == null) {
                Toast.makeText(
                    this,
                    R.string.fake_map_current_unavailable,
                    Toast.LENGTH_SHORT
                ).show()
                return@addOnCompleteListener
            }
            val point = RoutePoint(location.latitude, location.longitude)
            selectPoint(point)
            map.controller.animateTo(GeoPoint(point.latitude, point.longitude))
            map.controller.setZoom(16.0)
        }
    }

    private fun lastKnownLocation(): android.location.Location? {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) return null
        val locationManager = getSystemService(LocationManager::class.java)
        return listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).mapNotNull { provider ->
            runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
        }.maxWithOrNull(
            compareBy<android.location.Location> { it.time }
                .thenBy { -(if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE) }
        )
    }

    private fun withLocationPermission(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            action()
            return
        }
        pendingPermissionAction = action
        val permissions = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }

    private fun openMockLocationSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        }.onFailure {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
        Toast.makeText(
            this,
            R.string.fake_map_mock_not_selected,
            Toast.LENGTH_LONG
        ).show()
    }

    private fun travelButtonId(mode: MockTravelMode): Int = when (mode) {
        MockTravelMode.WALK -> R.id.btnTravelWalk
        MockTravelMode.MOTORBIKE -> R.id.btnTravelMotorbike
        MockTravelMode.CAR -> R.id.btnTravelCar
        MockTravelMode.PLANE -> R.id.btnTravelPlane
    }

    private fun modeButtonId(mode: MockScenarioMode): Int = when (mode) {
        MockScenarioMode.FIXED -> R.id.btnModeFixed
        MockScenarioMode.ROUTE -> R.id.btnModeRoute
    }

    private fun mapLayerButtonId(layer: MapLayer): Int = when (layer) {
        MapLayer.NORMAL -> R.id.btnMapLayerNormal
        MapLayer.SATELLITE -> R.id.btnMapLayerSatellite
        MapLayer.TERRAIN -> R.id.btnMapLayerTerrain
    }

    private fun loadMapLayer(): MapLayer = when (
        getSharedPreferences(PREFS_FAKE_MAP, MODE_PRIVATE).getString(KEY_MAP_LAYER, MapLayer.NORMAL.key)
    ) {
        MapLayer.SATELLITE.key -> MapLayer.SATELLITE
        MapLayer.TERRAIN.key -> MapLayer.TERRAIN
        else -> MapLayer.NORMAL
    }

    private fun tileSource(layer: MapLayer): ITileSource = when (layer) {
        MapLayer.NORMAL -> TileSourceFactory.MAPNIK
        MapLayer.TERRAIN -> TileSourceFactory.OpenTopo
        MapLayer.SATELLITE -> object : OnlineTileSourceBase(
            "EsriWorldImagery",
            0,
            19,
            256,
            "",
            arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/"),
            "Tiles © Esri, Maxar, Earthstar Geographics, and the GIS User Community"
        ) {
            override fun getTileURLString(tileIndex: Long): String =
                getBaseUrl() + MapTileIndex.getZoom(tileIndex) + "/" +
                    MapTileIndex.getY(tileIndex) + "/" + MapTileIndex.getX(tileIndex)
        }
    }

    private fun formatDuration(seconds: Double): String {
        val totalMinutes = (seconds / 60.0).roundToInt().coerceAtLeast(1)
        return if (totalMinutes < 60) {
            "$totalMinutes phút"
        } else {
            val hours = totalMinutes / 60
            val minutes = totalMinutes % 60
            if (minutes == 0) "$hours giờ" else "$hours giờ $minutes phút"
        }
    }

    companion object {
        private const val PREFS_FAKE_MAP = "fake_map_preferences"
        private const val KEY_MAP_LAYER = "map_layer"
        private const val MAX_WAYPOINTS = 5
        private const val WAYPOINT_TINT = 0xFF22C55E.toInt()
        private val DEFAULT_CENTER = GeoPoint(21.0278, 105.8342)
    }
}
