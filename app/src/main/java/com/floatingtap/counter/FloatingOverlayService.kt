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
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.math.abs

class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var notificationManager: NotificationManager
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var tvOverlayCount: TextView? = null
    private var mascotContainer: View? = null
    private var isOverlayRunning = false

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == CounterPrefs.KEY_COUNT) {
            val count = CounterPrefs.getCount(this)
            tvOverlayCount?.post {
                tvOverlayCount?.text = count.toString()
                updateNotification(count)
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
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground(CounterPrefs.getCount(this))

        if (overlayView == null) {
            showOverlay()
        } else {
            tvOverlayCount?.text = CounterPrefs.getCount(this).toString()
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
        val (clampedX, clampedY) = clampToScreen(params.x, params.y, view)
        params.x = clampedX
        params.y = clampedY
        runCatching { windowManager.updateViewLayout(view, params) }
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
        val container = view.findViewById<View>(R.id.mascotContainer)
        val countText = view.findViewById<TextView>(R.id.tvOverlayCount)
        val closeButton = view.findViewById<ImageButton>(R.id.btnClose)

        countText.text = CounterPrefs.getCount(this).toString()

        val displayMetrics = resources.displayMetrics
        val defaultX = (displayMetrics.widthPixels - (124 * displayMetrics.density).toInt()) / 2
        val defaultY = (displayMetrics.heightPixels * 0.28f).toInt()
        val savedPos = CounterPrefs.getPosition(this)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedPos?.first ?: defaultX
            y = savedPos?.second ?: defaultY
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        container.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    animatePressDown(v)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                        animateReleaseSoft(v)
                    }
                    if (isDragging) {
                        val (clampedX, clampedY) = clampToScreen(initialX + dx, initialY + dy, view)
                        params.x = clampedX
                        params.y = clampedY
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        CounterPrefs.savePosition(this, params.x, params.y)
                        animateReleaseSoft(v)
                    } else {
                        animateTapBounce(v, countText)
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        val newCount = CounterPrefs.incrementCount(this)
                        countText.text = newCount.toString()
                        updateNotification(newCount)
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    animateReleaseSoft(v)
                    true
                }

                else -> false
            }
        }

        closeButton.setOnClickListener {
            stopSelf()
        }

        overlayView = view
        layoutParams = params
        mascotContainer = container
        tvOverlayCount = countText

        windowManager.addView(view, params)
    }

    private fun clampToScreen(x: Int, y: Int, view: View): Pair<Int, Int> {
        val dm = resources.displayMetrics
        val viewWidth = if (view.width > 0) view.width else (120 * dm.density).toInt()
        val viewHeight = if (view.height > 0) view.height else (130 * dm.density).toInt()
        val maxX = (dm.widthPixels - viewWidth).coerceAtLeast(0)
        val maxY = (dm.heightPixels - viewHeight).coerceAtLeast(0)
        return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
    }

    private fun animatePressDown(target: View) {
        target.animate().cancel()
        target.animate()
            .scaleX(1.06f)
            .scaleY(0.84f)
            .translationY(6f)
            .setDuration(75L)
            .start()
    }

    private fun animateReleaseSoft(target: View) {
        target.animate().cancel()
        target.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .translationY(0f)
            .setDuration(120L)
            .setInterpolator(OvershootInterpolator(1.6f))
            .start()
    }

    private fun animateTapBounce(mascot: View, badge: View) {
        mascot.animate().cancel()
        mascot.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .translationY(0f)
            .setDuration(240L)
            .setInterpolator(OvershootInterpolator(3.0f))
            .start()

        badge.animate().cancel()
        badge.scaleX = 1.24f
        badge.scaleY = 1.24f
        badge.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .setDuration(200L)
            .setInterpolator(OvershootInterpolator(2.4f))
            .start()
    }

    private fun removeOverlay() {
        overlayView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        overlayView = null
        layoutParams = null
        tvOverlayCount = null
        mascotContainer = null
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
