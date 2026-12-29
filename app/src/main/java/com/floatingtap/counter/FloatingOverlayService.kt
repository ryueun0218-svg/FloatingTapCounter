package com.floatingtap.counter

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var notificationManager: NotificationManager
    private var overlayView: View? = null
    private var imgMascot: ImageView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var mascotAnimator: MascotAnimator? = null
    private var isOverlayRunning = false
    private var lastScreenWidth = 0
    private var lastScreenHeight = 0

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            CounterPrefs.KEY_COUNT -> {
                val count = CounterPrefs.getCount(this)
                overlayView?.post { updateNotification(count) }
            }

            CounterPrefs.KEY_IMAGE_VERSION -> {
                imgMascot?.let { iv ->
                    iv.post { CounterPrefs.applyMascotImage(this, iv) }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
        CounterPrefs.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            CounterPrefs.setRunning(this, false)
            isServiceRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground(CounterPrefs.getCount(this))

        if (overlayView == null) {
            showOverlay()
        } else {
            imgMascot?.let { CounterPrefs.applyMascotImage(this, it) }
            updateNotification(CounterPrefs.getCount(this))
        }

        isOverlayRunning = true
        isServiceRunning = true
        CounterPrefs.setRunning(this, true)
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val oldW = lastScreenWidth
        val oldH = lastScreenHeight
        val oldX = params.x
        val oldY = params.y

        view.post {
            val (newW, newH) = getScreenSize()
            val (viewW, viewH) = getOverlaySize(view)
            val oldMaxX = (oldW - viewW).coerceAtLeast(1)
            val oldMaxY = (oldH - viewH).coerceAtLeast(1)
            val newMaxX = (newW - viewW).coerceAtLeast(0)
            val newMaxY = (newH - viewH).coerceAtLeast(0)

            val targetX = if (oldW > 0 && newW != oldW) {
                ((oldX.toFloat() / oldMaxX.toFloat()) * newMaxX).toInt()
            } else {
                oldX
            }
            val targetY = if (oldH > 0 && newH != oldH) {
                ((oldY.toFloat() / oldMaxY.toFloat()) * newMaxY).toInt()
            } else {
                oldY
            }

            params.x = targetX.coerceIn(0, newMaxX)
            params.y = targetY.coerceIn(0, newMaxY)
            lastScreenWidth = newW
            lastScreenHeight = newH
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    override fun onDestroy() {
        CounterPrefs.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        removeOverlay()
        isOverlayRunning = false
        isServiceRunning = false
        CounterPrefs.setRunning(this, false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground(count: Int) {
        val notification = buildNotification(count)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(count: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FloatingOverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text, count))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)
            .addAction(
                R.drawable.ic_close,
                getString(R.string.notification_action_stop),
                stopPendingIntent
            )
            .build()
    }

    private fun updateNotification(count: Int) {
        if (!isOverlayRunning) return
        notificationManager.notify(NOTIFICATION_ID, buildNotification(count))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_floating_mascot, null)
        val mascotView = view.findViewById<ImageView>(R.id.imgMascot)
        CounterPrefs.applyMascotImage(this, mascotView)

        val animator = MascotAnimator(mascotView)
        val density = resources.displayMetrics.density
        val (screenW, screenH) = getScreenSize()
        lastScreenWidth = screenW
        lastScreenHeight = screenH

        val defaultX = (screenW - (132 * density).toInt()) / 2
        val defaultY = (screenH * 0.28f).toInt()
        val savedPos = CounterPrefs.getPosition(this)
        val maxXInit = (screenW - (132 * density).toInt()).coerceAtLeast(0)
        val maxYInit = (screenH - (138 * density).toInt()).coerceAtLeast(0)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (savedPos?.first ?: defaultX).coerceIn(0, maxXInit)
            y = (savedPos?.second ?: defaultY).coerceIn(0, maxYInit)
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val petDirThreshold = 10f * density
        val petMaxVerticalDrift = 52f * density
        val petMaxStartDistance = 76f * density

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var prevTouchX = 0f
        var pendingDir = 0
        var lastDir = 0
        var dirAccumX = 0f
        var reversals = 0
        var petTravel = 0f
        var isDragging = false
        var isPetting = false

        mascotView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    animator.pauseForInteraction()
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    prevTouchX = event.rawX
                    pendingDir = 0
                    lastDir = 0
                    dirAccumX = 0f
                    reversals = 0
                    petTravel = 0f
                    isDragging = false
                    isPetting = false
                    animator.animatePressDown()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY
                    val stepDx = event.rawX - prevTouchX
                    prevTouchX = event.rawX

                    // Detect horizontal back-and-forth rubbing for petting gesture
                    val stepDir = when {
                        stepDx > 1.5f -> 1
                        stepDx < -1.5f -> -1
                        else -> 0
                    }
                    if (stepDir != 0) {
                        if (stepDir == pendingDir) {
                            dirAccumX += abs(stepDx)
                        } else {
                            pendingDir = stepDir
                            dirAccumX = abs(stepDx)
                        }
                        if (dirAccumX >= petDirThreshold) {
                            if (lastDir != 0 && lastDir != pendingDir) {
                                reversals++
                            }
                            lastDir = pendingDir
                            dirAccumX = 0f
                        }
                    }

                    val distFromStart = hypot(dx, dy)
                    if (!isPetting &&
                        reversals >= 1 &&
                        abs(dy) < petMaxVerticalDrift &&
                        distFromStart < petMaxStartDistance
                    ) {
                        isPetting = true
                        isDragging = false
                        params.x = initialX
                        params.y = initialY
                        runCatching { windowManager.updateViewLayout(view, params) }
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }

                    if (isPetting) {
                        petTravel += abs(stepDx)
                        val waveAngle = sin((petTravel / (26f * density)).toDouble()).toFloat() * 15f
                        val directLean = (dx / (28f * density)).coerceIn(-1f, 1f) * 6f
                        animator.updatePetTilt(waveAngle + directLean)
                    } else {
                        if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            isDragging = true
                            animator.animateReleaseSoft()
                        }
                        if (isDragging) {
                            val (clampedX, clampedY) = clampToScreen(
                                initialX + dx.toInt(),
                                initialY + dy.toInt(),
                                view
                            )
                            params.x = clampedX
                            params.y = clampedY
                            runCatching { windowManager.updateViewLayout(view, params) }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    when {
                        isPetting -> {
                            animator.animatePetRelease()
                        }

                        isDragging -> {
                            CounterPrefs.savePosition(this, params.x, params.y)
                            animator.animateReleaseSoft()
                        }

                        else -> {
                            animator.animateTapBounce()
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            val newCount = CounterPrefs.incrementCount(this)
                            updateNotification(newCount)
                        }
                    }
                    animator.resumeAfterInteraction()
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (isPetting) {
                        animator.animatePetRelease()
                    } else {
                        animator.animateReleaseSoft()
                    }
                    animator.resumeAfterInteraction()
                    true
                }

                else -> false
            }
        }

        overlayView = view
        imgMascot = mascotView
        layoutParams = params
        mascotAnimator = animator

        windowManager.addView(view, params)
        animator.startIdleLoop()
    }

    private fun getScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun getOverlaySize(view: View): Pair<Int, Int> {
        val density = resources.displayMetrics.density
        val w = if (view.width > 0) view.width else (132 * density).toInt()
        val h = if (view.height > 0) view.height else (138 * density).toInt()
        return w to h
    }

    private fun clampToScreen(x: Int, y: Int, view: View): Pair<Int, Int> {
        val (screenW, screenH) = getScreenSize()
        lastScreenWidth = screenW
        lastScreenHeight = screenH
        val (viewWidth, viewHeight) = getOverlaySize(view)
        val maxX = (screenW - viewWidth).coerceAtLeast(0)
        val maxY = (screenH - viewHeight).coerceAtLeast(0)
        return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
    }

    private fun removeOverlay() {
        mascotAnimator?.release()
        mascotAnimator = null
        overlayView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        overlayView = null
        imgMascot = null
        layoutParams = null
    }

    companion object {
        private const val CHANNEL_ID = "floating_mascot_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.floatingtap.counter.ACTION_START"
        const val ACTION_STOP = "com.floatingtap.counter.ACTION_STOP"

        @Volatile
        var isServiceRunning: Boolean = false
    }
}
