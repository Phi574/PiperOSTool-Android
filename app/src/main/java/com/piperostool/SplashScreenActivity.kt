package com.piperostool

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.util.concurrent.Executor

class SplashScreenActivity : AppCompatActivity() {

    private val integrityCheck by lazy {
        lifecycleScope.async(Dispatchers.IO) { PiperIntegrity.verifyPackage(applicationContext, "tool") }
    }
    private lateinit var appNameTextView: TextView
    private lateinit var developerTextView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var navigating = false
    private var sessionResolved = false
    private var passwordResolved = false
    private var startupChecksResolved = false
    private var biometricRequired = false
    private var biometricPromptActive = false
    private var activityResumed = false
    private var introFinished = false
    private var introPlayer: ExoPlayer? = null

    // --- Biometric Variables ---
    private lateinit var executor: Executor
    private lateinit var biometricPrompt: BiometricPrompt
    private lateinit var promptInfo: BiometricPrompt.PromptInfo

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        integrityCheck // Verify while the intro is playing.
        // Let the intro video extend behind the hidden status/navigation bars.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_start_screen)

        appNameTextView = findViewById(R.id.appNameTextView)
        developerTextView = findViewById(R.id.developerTextView)

        // Khởi tạo Biometric
        setupBiometric()

        startStartupIntro()
    }

    private fun startStartupIntro() {
        val playerView = findViewById<PlayerView>(R.id.startupIntroVideo)
        findViewById<View>(R.id.startupSkipTapArea).setOnClickListener {
            finishStartupIntro(skipped = true)
        }
        hideSystemBarsForIntro()

        val player = ExoPlayer.Builder(this).build()
        introPlayer = player
        playerView.player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) finishStartupIntro(skipped = false)
            }

            override fun onPlayerError(error: PlaybackException) {
                finishStartupIntro(skipped = true)
            }
        })
        player.setMediaItem(MediaItem.fromUri("android.resource://$packageName/${R.raw.videobootapp}"))
        player.prepare()
        player.playWhenReady = true
    }

    private fun hideSystemBarsForIntro() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun showSystemBarsAfterIntro() {
        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
    }

    private fun finishStartupIntro(skipped: Boolean) {
        if (introFinished || isFinishing || isDestroyed) return
        introFinished = true

        val playerView = findViewById<PlayerView>(R.id.startupIntroVideo)
        val flash = findViewById<View>(R.id.startupTransitionFlash)
        findViewById<View>(R.id.startupSkipTapArea).apply {
            isEnabled = false
            visibility = View.GONE
        }
        flash.visibility = View.VISIBLE
        flash.alpha = 0f

        if (!skipped && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            playerView.setRenderEffect(
                RenderEffect.createBlurEffect(20f, 20f, Shader.TileMode.CLAMP)
            )
        }

        val duration = if (skipped) 180L else 620L
        val videoFade = ObjectAnimator.ofFloat(playerView, View.ALPHA, playerView.alpha, 0f)
        val videoZoomX = ObjectAnimator.ofFloat(playerView, View.SCALE_X, 1f, 1.035f)
        val videoZoomY = ObjectAnimator.ofFloat(playerView, View.SCALE_Y, 1f, 1.035f)
        val lightBloom = ObjectAnimator.ofFloat(
            flash,
            View.ALPHA,
            0f,
            if (skipped) 0.48f else 0.92f,
            0f
        )
        AnimatorSet().apply {
            playTogether(videoFade, videoZoomX, videoZoomY, lightBloom)
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addListener(object : android.animation.Animator.AnimatorListener {
                override fun onAnimationStart(animation: android.animation.Animator) = Unit

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        playerView.setRenderEffect(null)
                    }
                    playerView.visibility = View.GONE
                    flash.visibility = View.GONE
                    introPlayer?.pause()
                    WindowCompat.setDecorFitsSystemWindows(window, true)
                    showSystemBarsAfterIntro()
                    continueToApp()
                }

                override fun onAnimationCancel(animation: android.animation.Animator) = Unit
                override fun onAnimationRepeat(animation: android.animation.Animator) = Unit
            })
            start()
        }
    }

    private fun continueToApp() {
        if (navigating || startupChecksResolved) return
        startupChecksResolved = true
        lifecycleScope.launch {
            val result = integrityCheck.await()
            if (isFinishing || isDestroyed) return@launch
            if (!result.valid) {
                startActivity(Intent(this@SplashScreenActivity, IntegrityErrorActivity::class.java))
                finish()
            } else {
                checkNavigation()
            }
        }
    }

    private fun checkNavigation() {
        if (navigating) return
        val currentUser = FirebaseAuth.getInstance().currentUser
        if (currentUser == null) {
            val fingerprintEnabled = AccountDataScope.preferences(this, "PiperPrefs")
                .getBoolean("fingerprint_enabled", false)
            continueWithCachedSecurity(fingerprintEnabled)
            return
        }
        val emailNeedsVerification = currentUser.providerData.any {
            it.providerId == com.google.firebase.auth.EmailAuthProvider.PROVIDER_ID
        } && !currentUser.isEmailVerified
        if (emailNeedsVerification) {
            FirebaseAuth.getInstance().signOut()
            navigateTo(HomeActivity::class.java)
            return
        }

        val timeout = Runnable {
            if (!sessionResolved && !navigating) {
                sessionResolved = true
                continueSecurityNavigation(currentUser.uid, forceOffline = true)
            }
        }
        handler.postDelayed(timeout, 3_500L)
        AccountSessionGuard.verify(this) { state ->
            if (sessionResolved || navigating) return@verify
            sessionResolved = true
            handler.removeCallbacks(timeout)
            when (state) {
                AccountSessionState.Valid, AccountSessionState.Offline ->
                    continueSecurityNavigation(currentUser.uid)
                AccountSessionState.SignedOut -> navigateTo(HomeActivity::class.java)
                is AccountSessionState.Expired -> {
                    FirebaseAuth.getInstance().signOut()
                    navigateTo(HomeActivity::class.java)
                }
            }
        }
    }

    private fun continueSecurityNavigation(userId: String, forceOffline: Boolean = false) {

        // 2. Đã đăng nhập -> Kiểm tra các lớp bảo mật
        val prefs = AccountDataScope.preferences(this, "PiperPrefs")
        val isFingerprintEnabled = prefs.getBoolean("fingerprint_enabled", false)
        val localPassword = AccountDataScope.preferences(this, LockScreenActivity.PREFS_NAME)
            .getString(LockScreenActivity.KEY_CACHED_PASS, null)
        if (localPassword != null) {
            continueWithCachedSecurity(isFingerprintEnabled)
            return
        }

        if (forceOffline || !NetworkAccess.isOnline(this)) {
            continueWithCachedSecurity(isFingerprintEnabled)
            return
        }

        val database = FirebaseDatabase.getInstance()
        val myRef = database.getReference("users/$userId/security/password")
        val timeout = Runnable {
            if (!passwordResolved && !navigating) {
                passwordResolved = true
                continueWithCachedSecurity(isFingerprintEnabled)
            }
        }
        handler.postDelayed(timeout, 3_500L)

        myRef.addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (passwordResolved || navigating) return
                passwordResolved = true
                handler.removeCallbacks(timeout)
                val hasPassword = snapshot.exists() && snapshot.value.toString().isNotEmpty()

                when {
                    // Ưu tiên 1: CÓ mật khẩu -> LockScreenActivity
                    hasPassword -> {
                        val intent = Intent(this@SplashScreenActivity, LockScreenActivity::class.java)
                        intent.putExtra("IS_UNLOCK_MODE", true)
                        navigateTo(intent)
                    }

                    // Ưu tiên 2: KHÔNG có mật khẩu, nhưng CÓ vân tay -> Quét luôn
                    isFingerprintEnabled -> {
                        requestBiometricUnlock()
                    }

                    // Trường hợp còn lại: KHÔNG có cả hai -> Vào Home
                    else -> {
                        navigateTo(HomeActivity::class.java)
                    }
                }
            }

            override fun onCancelled(error: DatabaseError) {
                if (passwordResolved || navigating) return
                passwordResolved = true
                handler.removeCallbacks(timeout)
                continueWithCachedSecurity(isFingerprintEnabled)
            }
        })
    }

    private fun continueWithCachedSecurity(isFingerprintEnabled: Boolean) {
        if (navigating) return
        val lockPrefs = AccountDataScope.preferences(this, LockScreenActivity.PREFS_NAME)
        when {
            lockPrefs.getString(LockScreenActivity.KEY_CACHED_PASS, null) != null -> {
                val intent = Intent(this, LockScreenActivity::class.java)
                intent.putExtra("IS_UNLOCK_MODE", true)
                navigateTo(intent)
            }
            isFingerprintEnabled -> requestBiometricUnlock()
            else -> navigateTo(HomeActivity::class.java)
        }
    }

    companion object {
        const val EXTRA_SESSION_EXPIRED = "session_expired"
        private const val BIOMETRIC_RESUME_DELAY_MS = 350L
    }

    // --- LOGIC BIOMETRIC (VÂN TAY) ---
    private fun setupBiometric() {
        executor = ContextCompat.getMainExecutor(this)
        biometricPrompt = BiometricPrompt(this, executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    biometricPromptActive = false
                    biometricRequired = false
                    Toast.makeText(applicationContext, R.string.startup_biometric_success, Toast.LENGTH_SHORT).show()
                    navigateTo(HomeActivity::class.java)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    biometricPromptActive = false
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                        biometricRequired = false
                        finish()
                        return
                    }
                    biometricRequired = true
                    val message = if (errorCode == BiometricPrompt.ERROR_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_USER_CANCELED) {
                        getString(R.string.startup_biometric_cancelled)
                    } else {
                        getString(R.string.startup_biometric_error, errString)
                    }

                    Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
                    if ((errorCode == BiometricPrompt.ERROR_CANCELED ||
                            errorCode == BiometricPrompt.ERROR_USER_CANCELED) && activityResumed) {
                        handler.postDelayed({ showBiometricPromptIfReady() }, BIOMETRIC_RESUME_DELAY_MS)
                    }
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    Toast.makeText(applicationContext, R.string.startup_biometric_failed, Toast.LENGTH_SHORT).show()
                }
            })

        promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.startup_biometric_title))
            .setSubtitle(getString(R.string.startup_biometric_subtitle))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText(getString(R.string.startup_biometric_exit))
            .build()
    }

    private fun requestBiometricUnlock() {
        biometricRequired = true

        showBiometricPromptIfReady()
    }

    private fun showBiometricPromptIfReady() {
        if (!biometricRequired || biometricPromptActive || !activityResumed || navigating) return
        biometricPromptActive = true
        runCatching { biometricPrompt.authenticate(promptInfo) }
            .onFailure { error ->
                biometricPromptActive = false
                Toast.makeText(
                    this,
                    getString(R.string.startup_biometric_open_error, error.message ?: getString(R.string.startup_retry)),
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        if (!introFinished) introPlayer?.play()
        if (biometricRequired && !biometricPromptActive && !navigating) {
            handler.postDelayed({ showBiometricPromptIfReady() }, BIOMETRIC_RESUME_DELAY_MS)
        }
    }

    override fun onPause() {
        activityResumed = false
        if (!introFinished) introPlayer?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        introPlayer?.release()
        introPlayer = null
        super.onDestroy()
    }

    private fun navigateTo(activityClass: Class<*>) {
        if (navigating) return
        navigating = true
        handler.removeCallbacksAndMessages(null)
        val intent = Intent(this, activityClass)
        startActivity(intent)
        finish()
    }

    private fun navigateTo(intent: Intent) {
        if (navigating) return
        navigating = true
        handler.removeCallbacksAndMessages(null)
        startActivity(intent)
        finish()
    }

}
