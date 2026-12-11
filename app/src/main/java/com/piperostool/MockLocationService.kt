package com.piperostool

import android.Manifest
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import kotlin.math.roundToInt
import kotlin.random.Random

class MockLocationService : Service() {
    data class State(
        val running: Boolean = false,
        val paused: Boolean = false,
        val arrived: Boolean = false,
        val progress: Double = 0.0,
        val point: RoutePoint? = null,
        val mode: MockScenarioMode? = null,
        val error: String? = null
    )

    private lateinit var locationManager: LocationManager
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private var scenario: MockScenario? = null
    private var progressor: RouteProgressor? = null
    private var distanceMeters = 0.0
    private var forward = true
    private var paused = false
    private var arrived = false
    private var providersReady = false
    private val activeMockProviders = linkedSetOf<String>()
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastTickElapsed = 0L
    private var lastNotificationElapsed = 0L
    private var lastCheckpointElapsed = 0L
    private var nextNaturalStopElapsed = Long.MAX_VALUE
    private var dwellUntilElapsed = 0L
    private var lastPoint: RoutePoint? = null
    private var lastBearing = 0f
    private var fusedMockReady = false
    private var lastLocationElapsedNanos = 0L

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            if (snapshot.running) worker.postDelayed(this, when {
                paused -> PAUSED_UPDATE_INTERVAL_MS
                scenario?.mode == MockScenarioMode.FIXED -> FIXED_UPDATE_INTERVAL_MS
                else -> UPDATE_INTERVAL_MS
            })
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(LocationManager::class.java)
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        workerThread = HandlerThread("PiperMockLocation", Process.THREAD_PRIORITY_BACKGROUND)
        workerThread.start()
        worker = Handler(workerThread.looper)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val needsCore = action == ACTION_START || action == ACTION_RESUME ||
            (action == null && MockLocationRuntimeStore.load(this)?.active == true)
        if (needsCore) {
            startAsForeground(NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_location_pin)
                .setContentTitle(getString(R.string.app_name))
                .setContentText("Đang xác minh PiperOS SDK và Services…")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build())
            PiperCoreGate.check(
                this,
                com.piperos.services.sdk.PiperServicesSdk.Feature.FAKE_MAP_GPS,
                "start"
            ) { missing ->
                if (missing != null) {
                    MockLocationRuntimeStore.clear(this)
                    snapshot = State(error = "$missing không sẵn sàng; đã dừng mô phỏng vị trí.")
                    sendStateBroadcast()
                    stopSelfResult(startId)
                } else {
                    handleStartCommand(intent, flags, startId)
                }
            }
            return START_NOT_STICKY
        }
        return handleStartCommand(intent, flags, startId)
    }

    private fun handleStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopMocking()
            ACTION_PAUSE -> {
                if (restoreSessionIfNeeded()) {
                    paused = true
                    releaseWakeLock()
                    publishState()
                    saveCheckpoint(force = true)
                    updateNotification()
                }
            }
            ACTION_RESUME -> {
                if (restoreSessionIfNeeded()) {
                    paused = false
                    acquireWakeLock()
                    arrived = false
                    lastTickElapsed = SystemClock.elapsedRealtime()
                    publishState()
                    saveCheckpoint(force = true)
                    updateNotification()
                    worker.removeCallbacks(ticker)
                    worker.post(ticker)
                }
            }
            ACTION_START -> startMocking(resumeCheckpoint = false)
            null -> {
                if (MockLocationRuntimeStore.load(this)?.active == true) {
                    startMocking(resumeCheckpoint = true)
                } else {
                    stopSelf(startId)
                }
            }
            else -> stopSelf(startId)
        }
        return if (MockLocationRuntimeStore.load(this)?.active == true) START_STICKY
            else START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        worker.removeCallbacksAndMessages(null)
        disableFusedMockMode()
        if (providersReady) removeMockProviders()
        releaseWakeLock()
        workerThread.quitSafely()
        snapshot = State()
        sendStateBroadcast()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveCheckpoint(force = true)
        super.onTaskRemoved(rootIntent)
    }

    private fun restoreSessionIfNeeded(): Boolean {
        if (scenario != null) return true
        if (MockLocationRuntimeStore.load(this)?.active != true) {
            stopSelf()
            return false
        }
        startMocking(resumeCheckpoint = true)
        return scenario != null
    }

    private fun startMocking(resumeCheckpoint: Boolean) {
        val loaded = MockRouteStore.load(this)
        if (loaded == null) {
            fail(getString(R.string.fake_map_select_point))
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            fail(getString(R.string.fake_map_permission_needed))
            return
        }
        startAsForeground(buildNotification(loaded))
        if (!isMockLocationEnabled(this)) {
            fail(getString(R.string.fake_map_mock_not_selected))
            return
        }

        runCatching { prepareMockProviders() }
            .onFailure {
                fail(getString(R.string.fake_map_provider_error))
                return
            }
        enableFusedMockMode()

        scenario = loaded
        progressor = RouteProgressor(loaded.points)
        val checkpoint = MockLocationRuntimeStore.load(this).takeIf { resumeCheckpoint }
        distanceMeters = checkpoint?.distanceMeters
            ?.coerceIn(0.0, progressor?.totalDistanceMeters ?: 0.0)
            ?: 0.0
        forward = checkpoint?.forward ?: true
        paused = checkpoint?.paused ?: false
        arrived = checkpoint?.arrived ?: false
        lastPoint = checkpoint?.point
        lastTickElapsed = SystemClock.elapsedRealtime()
        lastNotificationElapsed = 0L
        lastCheckpointElapsed = 0L
        scheduleNextNaturalStop(lastTickElapsed)
        snapshot = State(
            running = true,
            paused = paused,
            arrived = arrived,
            progress = calculateProgress(),
            point = lastPoint,
            mode = loaded.mode
        )
        if (!paused) acquireWakeLock()
        saveCheckpoint(force = true)
        worker.removeCallbacks(ticker)
        worker.post(ticker)
    }

    private fun tick() {
        val active = scenario ?: return
        val route = progressor ?: return
        val now = SystemClock.elapsedRealtime()
        val elapsedSeconds = ((now - lastTickElapsed).coerceAtLeast(0L)) / 1_000.0
        lastTickElapsed = now

        if (active.naturalStops && !paused && !arrived) {
            if (dwellUntilElapsed > now) {
                publishLastPoint(speedMetersPerSecond = 0f)
                return
            }
            if (now >= nextNaturalStopElapsed) {
                dwellUntilElapsed = now + Random.nextLong(3_000L, 8_001L)
                scheduleNextNaturalStop(dwellUntilElapsed)
                publishLastPoint(speedMetersPerSecond = 0f)
                return
            }
        }

        if (paused) {
            publishLastPoint(speedMetersPerSecond = 0f)
            return
        }

        val position = if (active.mode == MockScenarioMode.FIXED) {
            route.positionAt(0.0)
        } else {
            val speedMetersPerSecond = active.speedKmh / 3.6
            val naturalVariance = Random.nextDouble(0.96, 1.041)
            val delta = speedMetersPerSecond * elapsedSeconds * naturalVariance
            distanceMeters += if (forward) delta else -delta
            distanceMeters = distanceMeters.coerceIn(0.0, route.totalDistanceMeters)
            var calculated = route.positionAt(distanceMeters)
            if (!forward) {
                calculated = calculated.copy(
                    bearing = (calculated.bearing + 180f) % 360f
                )
            }
            val reachedBoundary = if (forward) {
                distanceMeters >= route.totalDistanceMeters
            } else {
                distanceMeters <= 0.0
            }
            if (reachedBoundary) {
                if (active.loop) {
                    forward = !forward
                    arrived = false
                } else {
                    arrived = true
                }
                calculated = calculated.copy(arrived = arrived)
            }
            calculated
        }

        lastPoint = position.point
        lastBearing = position.bearing
        val speed = if (arrived || active.mode == MockScenarioMode.FIXED) {
            0f
        } else {
            ((active.speedKmh / 3.6) * naturalSpeedVariance()).toFloat()
        }
        publishMockLocation(position.point, speed, position.bearing)
        val progress = if (route.totalDistanceMeters > 0.0) {
            distanceMeters / route.totalDistanceMeters
        } else {
            1.0
        }
        snapshot = State(
            running = true,
            paused = paused,
            arrived = arrived,
            progress = progress,
            point = position.point,
            mode = active.mode
        )
        sendStateBroadcast()
        saveCheckpoint()
        if (now - lastNotificationElapsed >= NOTIFICATION_UPDATE_INTERVAL_MS) {
            updateNotification()
            lastNotificationElapsed = now
        }
    }

    private fun publishLastPoint(speedMetersPerSecond: Float) {
        val point = lastPoint ?: scenario?.points?.firstOrNull() ?: return
        publishMockLocation(point, speedMetersPerSecond, lastBearing)
        publishState()
    }

    private fun publishState() {
        snapshot = snapshot.copy(
            running = true,
            paused = paused,
            arrived = arrived,
            point = lastPoint,
            mode = scenario?.mode
        )
        sendStateBroadcast()
    }

    @Suppress("DEPRECATION")
    private fun prepareMockProviders() {
        activeMockProviders.clear()
        candidateProviders().forEach { provider ->
            runCatching {
                runCatching { locationManager.removeTestProvider(provider) }
                locationManager.addTestProvider(
                    provider,
                    false,
                    provider == LocationManager.GPS_PROVIDER,
                    false,
                    false,
                    true,
                    true,
                    true,
                    ProviderProperties.POWER_USAGE_LOW,
                    ProviderProperties.ACCURACY_FINE
                )
                locationManager.setTestProviderEnabled(provider, true)
                activeMockProviders += provider
            }
        }
        check(activeMockProviders.isNotEmpty()) {
            "Required mock providers are unavailable"
        }
        providersReady = activeMockProviders.isNotEmpty()
    }

    private fun publishMockLocation(
        point: RoutePoint,
        speedMetersPerSecond: Float,
        bearing: Float
    ) {
        val wallClockMillis = System.currentTimeMillis()
        val elapsedNanos = nextElapsedRealtimeNanos()
        activeMockProviders.toList().forEach { provider ->
            val location = createMockLocation(
                provider = provider,
                point = point,
                speedMetersPerSecond = speedMetersPerSecond,
                bearing = bearing,
                wallClockMillis = wallClockMillis,
                elapsedNanos = elapsedNanos
            )
            runCatching { locationManager.setTestProviderLocation(provider, location) }
                .onFailure {
                    runCatching { restoreProvider(provider) }
                    runCatching { locationManager.setTestProviderLocation(provider, location) }
                }
        }
        if (fusedMockReady && hasFineLocationPermission()) {
            val fusedLocation = createMockLocation(
                provider = LocationManager.FUSED_PROVIDER,
                point = point,
                speedMetersPerSecond = speedMetersPerSecond,
                bearing = bearing,
                wallClockMillis = wallClockMillis,
                elapsedNanos = elapsedNanos
            )
            try {
                fusedLocationClient.setMockLocation(fusedLocation)
                    .addOnFailureListener { fusedMockReady = false }
            } catch (_: SecurityException) {
                fusedMockReady = false
            }
        }
    }

    private fun createMockLocation(
        provider: String,
        point: RoutePoint,
        speedMetersPerSecond: Float,
        bearing: Float,
        wallClockMillis: Long,
        elapsedNanos: Long
    ): Location = Location(provider).apply {
        latitude = point.latitude
        longitude = point.longitude
        altitude = 8.0
        accuracy = if (provider == LocationManager.NETWORK_PROVIDER) 12f else 3.5f
        speed = speedMetersPerSecond.coerceAtLeast(0f)
        this.bearing = ((bearing % 360f) + 360f) % 360f
        time = wallClockMillis
        elapsedRealtimeNanos = elapsedNanos
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            verticalAccuracyMeters = 4f
            speedAccuracyMetersPerSecond = 0.25f
            bearingAccuracyDegrees = 2f
        }
    }

    private fun nextElapsedRealtimeNanos(): Long {
        val current = SystemClock.elapsedRealtimeNanos()
        val monotonic = maxOf(current, lastLocationElapsedNanos + 1L)
        lastLocationElapsedNanos = monotonic
        return monotonic
    }

    private fun naturalSpeedVariance(): Double = Random.nextDouble(0.985, 1.016)

    private fun enableFusedMockMode() {
        fusedMockReady = false
        if (!hasFineLocationPermission()) return
        try {
            fusedLocationClient.setMockMode(true)
                .addOnSuccessListener {
                    fusedMockReady = true
                    val current = lastPoint ?: scenario?.points?.firstOrNull()
                    if (current != null) {
                        worker.post { publishMockLocation(current, 0f, lastBearing) }
                    }
                }
                .addOnFailureListener { fusedMockReady = false }
        } catch (_: SecurityException) {
            fusedMockReady = false
        }
    }

    private fun disableFusedMockMode() {
        if (!::fusedLocationClient.isInitialized) return
        fusedMockReady = false
        if (!hasFineLocationPermission()) return
        try {
            fusedLocationClient.setMockMode(false)
        } catch (_: SecurityException) {
            // Permission may be revoked while the foreground service is active.
        }
    }

    private fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun removeMockProviders() {
        activeMockProviders.toList().forEach { provider ->
            runCatching { locationManager.removeTestProvider(provider) }
        }
        activeMockProviders.clear()
        providersReady = false
    }

    private fun stopMocking() {
        MockLocationRuntimeStore.clear(this)
        disableFusedMockMode()
        releaseWakeLock()
        snapshot = State()
        sendStateBroadcast()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fail(message: String) {
        MockLocationRuntimeStore.clear(this)
        disableFusedMockMode()
        releaseWakeLock()
        snapshot = State(error = message)
        sendStateBroadcast()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun scheduleNextNaturalStop(fromElapsed: Long) {
        nextNaturalStopElapsed = fromElapsed + Random.nextLong(45_000L, 105_001L)
    }

    private fun updateNotification() {
        val active = scenario ?: return
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(active))
    }

    private fun buildNotification(active: MockScenario): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            Intent(this, FakeMapActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pauseAction = if (paused) ACTION_RESUME else ACTION_PAUSE
        val pauseIntent = PendingIntent.getService(
            this,
            REQUEST_PAUSE,
            Intent(this, MockLocationService::class.java).setAction(pauseAction),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, MockLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val content = when {
            paused -> getString(R.string.fake_map_notification_paused)
            active.mode == MockScenarioMode.FIXED -> {
                val point = snapshot.point ?: active.points.first()
                getString(
                    R.string.fake_map_notification_fixed,
                    coordinateLabel(point)
                )
            }
            else -> getString(
                R.string.fake_map_notification_route,
                snapshot.progress.coerceIn(0.0, 1.0) * 100.0,
                active.travelMode.displayName
            )
        }
        val progress = (snapshot.progress * 100.0).roundToInt().coerceIn(0, 100)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_location_pin)
            .setContentTitle(getString(R.string.fake_map_notification_title))
            .setContentText(content)
            .setContentIntent(openIntent)
            .setCategory(
                if (active.mode == MockScenarioMode.ROUTE) {
                    Notification.CATEGORY_PROGRESS
                } else {
                    Notification.CATEGORY_SERVICE
                }
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(
                100,
                progress,
                active.mode == MockScenarioMode.FIXED
            )
            .addAction(
                if (paused) R.drawable.ic_media_play else R.drawable.ic_media_pause,
                getString(if (paused) R.string.fake_map_resume else R.string.fake_map_pause),
                pauseIntent
            )
            .addAction(
                R.drawable.ic_stop,
                getString(R.string.fake_map_notification_stop),
                stopIntent
            )

        if (Build.VERSION.SDK_INT >= 36) {
            val style = NotificationCompat.ProgressStyle()
            if (active.mode == MockScenarioMode.FIXED) {
                style.setProgressIndeterminate(true)
            } else {
                style
                    .setProgress(progress)
                    .setStyledByProgress(true)
                    .setProgressTrackerIcon(
                        IconCompat.createWithResource(this, R.drawable.ic_location_pin)
                    )
                    .addProgressSegment(
                        NotificationCompat.ProgressStyle.Segment(100)
                            .setColor(ContextCompat.getColor(this, R.color.green_neon))
                    )
                builder.setShortCriticalText("$progress%")
            }
            builder
                .setStyle(style)
                .setRequestPromotedOngoing(true)
        }

        return builder.build()
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.fake_map_notification_channel),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.fake_map_notification_channel_description)
            setSound(null, null)
            enableVibration(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun sendStateBroadcast() {
        sendBroadcast(
            Intent(ACTION_STATE_CHANGED)
                .setPackage(packageName)
        )
    }

    private fun coordinateLabel(point: RoutePoint): String =
        String.format("%.5f, %.5f", point.latitude, point.longitude)

    @Suppress("DEPRECATION")
    private fun restoreProvider(provider: String) {
        runCatching { locationManager.removeTestProvider(provider) }
        locationManager.addTestProvider(
            provider,
            false,
            provider == LocationManager.GPS_PROVIDER,
            false,
            false,
            true,
            true,
            true,
            ProviderProperties.POWER_USAGE_LOW,
            ProviderProperties.ACCURACY_FINE
        )
        locationManager.setTestProviderEnabled(provider, true)
        activeMockProviders += provider
    }

    private fun candidateProviders(): List<String> = buildList {
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(LocationManager.FUSED_PROVIDER)
        }
    }

    private fun calculateProgress(): Double {
        val totalDistance = progressor?.totalDistanceMeters ?: return 0.0
        return if (totalDistance > 0.0) {
            (distanceMeters / totalDistance).coerceIn(0.0, 1.0)
        } else {
            1.0
        }
    }

    private fun saveCheckpoint(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastCheckpointElapsed < CHECKPOINT_INTERVAL_MS) return
        if (scenario == null || !snapshot.running) return
        MockLocationRuntimeStore.save(
            this,
            MockLocationCheckpoint(
                active = true,
                distanceMeters = distanceMeters,
                forward = forward,
                paused = paused,
                arrived = arrived,
                point = lastPoint
            )
        )
        lastCheckpointElapsed = now
    }

    @Suppress("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:mock-location")
            .apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    companion object {
        const val ACTION_START = "com.piperostool.mock.START"
        const val ACTION_STOP = "com.piperostool.mock.STOP"
        const val ACTION_PAUSE = "com.piperostool.mock.PAUSE"
        const val ACTION_RESUME = "com.piperostool.mock.RESUME"
        const val ACTION_STATE_CHANGED = "com.piperostool.mock.STATE_CHANGED"
        private const val CHANNEL_ID = "piperos_mock_location_live"
        private const val NOTIFICATION_ID = 4801
        private const val REQUEST_OPEN = 4802
        private const val REQUEST_PAUSE = 4803
        private const val REQUEST_STOP = 4804
        private const val UPDATE_INTERVAL_MS = 1_000L
        private const val FIXED_UPDATE_INTERVAL_MS = 2_000L
        private const val PAUSED_UPDATE_INTERVAL_MS = 15_000L
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 5_000L
        private const val CHECKPOINT_INTERVAL_MS = 2_000L

        @Volatile
        var snapshot = State()
            private set

        fun isMockLocationEnabled(context: Context): Boolean {
            val appOps = context.getSystemService(AppOpsManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_MOCK_LOCATION,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_MOCK_LOCATION,
                    Process.myUid(),
                    context.packageName
                )
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, MockLocationService::class.java).setAction(ACTION_START)
            )
        }

        fun sendAction(context: Context, action: String) {
            context.startService(
                Intent(context, MockLocationService::class.java).setAction(action)
            )
        }
    }
}
