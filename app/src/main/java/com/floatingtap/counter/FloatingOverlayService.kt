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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var notificationManager: NotificationManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var overlayView: View? = null
    private var imgMascot: ImageView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var mascotAnimator: MascotAnimator? = null

    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var tvBubbleText: TextView? = null
    private var imgBubbleTailTop: View? = null
    private var imgBubbleTailBottom: View? = null
    private var isBubbleShowing = false
    private var lastSpeechLine: String? = null

    private var isOverlayRunning = false
    private var lastScreenWidth = 0
    private var lastScreenHeight = 0

    // Schedules 2 speech bubbles at random timestamps inside every 60-second window
    private val minuteSpeechRunnable = object : Runnable {
        override fun run() {
            if (!isOverlayRunning) return
            val firstDelay = Random.nextLong(2_000L, 24_000L)
            val secondDelay = Random.nextLong(34_000L, 56_000L)
            mainHandler.postDelayed(showBubbleRunnable, firstDelay)
            mainHandler.postDelayed(showBubbleRunnable, secondDelay)
            mainHandler.postDelayed(this, 60_000L)
        }
    }

    private val showBubbleRunnable = Runnable {
        if (!isOverlayRunning) return@Runnable
        if (!CounterPrefs.isSpeechEnabled(this)) return@Runnable
        val lines = CounterPrefs.getSpeechLines(this)
        if (lines.isEmpty()) return@Runnable

        val candidates = if (lines.size > 1 && lastSpeechLine != null) {
            lines.filter { it != lastSpeechLine }.ifEmpty { lines }
        } else {
            lines
        }
        val line = candidates.random()
        lastSpeechLine = line
        showSpeechBubble(line)
    }

    private val hideBubbleRunnable = Runnable {
        hideSpeechBubble()
    }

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

            CounterPrefs.KEY_MASCOT_SIZE_DP,
            CounterPrefs.KEY_JUMP_HEIGHT_DP,
            CounterPrefs.KEY_PET_INTENSITY -> {
                overlayView?.post { applyMascotAppearanceAndBounds() }
            }

            CounterPrefs.KEY_JUMP_INTERVAL_SEC -> {
                overlayView?.post {
                    mascotAnimator?.applyConfigFromPrefs()
                    mascotAnimator?.rescheduleIdleLoop()
                }
            }

            CounterPrefs.KEY_SPEECH_ENABLED,
            CounterPrefs.KEY_SPEECH_LINES -> {
                overlayView?.post {
                    if (!CounterPrefs.isSpeechEnabled(this) || CounterPrefs.getSpeechLines(this).isEmpty()) {
                        hideSpeechBubble(immediate = true)
                    }
                    restartSpeechSchedule()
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
            applyMascotAppearanceAndBounds()
            updateNotification(CounterPrefs.getCount(this))
        }

        isOverlayRunning = true
        isServiceRunning = true
        CounterPrefs.setRunning(this, true)
        restartSpeechSchedule()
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
            if (isBubbleShowing) {
                repositionBubble()
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        CounterPrefs.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        removeOverlay()
        isOverlayRunning = false
        isServiceRunning = false
        CounterPrefs.setRunning(this, false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun restartSpeechSchedule() {
        mainHandler.removeCallbacks(minuteSpeechRunnable)
        mainHandler.removeCallbacks(showBubbleRunnable)
        if (!isOverlayRunning) return
        if (!CounterPrefs.isSpeechEnabled(this)) return
        if (CounterPrefs.getSpeechLines(this).isEmpty()) return
        mainHandler.post(minuteSpeechRunnable)
    }

    private fun showSpeechBubble(text: String) {
        val bView = bubbleView ?: return
        val bText = tvBubbleText ?: return
        bText.text = text

        mainHandler.removeCallbacks(hideBubbleRunnable)
        bView.animate().cancel()

        // Measure before positioning so we place it accurately above/below the mascot
        val maxW = (240 * resources.displayMetrics.density).toInt()
        bView.measure(
            View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        repositionBubble(bView.measuredWidth, bView.measuredHeight)

        bView.visibility = View.VISIBLE
        bView.alpha = 0f
        bView.scaleX = 0.72f
        bView.scaleY = 0.72f
        bView.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240L)
            .setInterpolator(OvershootInterpolator(2.2f))
            .start()
        isBubbleShowing = true

        mainHandler.postDelayed(hideBubbleRunnable, BUBBLE_VISIBLE_MS)
    }

    private fun hideSpeechBubble(immediate: Boolean = false) {
        val bView = bubbleView ?: return
        mainHandler.removeCallbacks(hideBubbleRunnable)
        bView.animate().cancel()
        isBubbleShowing = false
        if (immediate || bView.visibility != View.VISIBLE) {
            bView.visibility = View.INVISIBLE
            bView.alpha = 0f
            return
        }
        bView.animate()
            .alpha(0f)
            .scaleX(0.84f)
            .scaleY(0.84f)
            .setDuration(200L)
            .withEndAction {
                if (!isBubbleShowing) {
                    bView.visibility = View.INVISIBLE
                }
            }
            .start()
    }

    private fun repositionBubble(measuredW: Int? = null, measuredH: Int? = null) {
        val bView = bubbleView ?: return
        val bParams = bubbleParams ?: return
        val mView = overlayView ?: return
        val mParams = layoutParams ?: return
        val mImage = imgMascot ?: return

        val density = resources.displayMetrics.density
        val (screenW, screenH) = getScreenSize()
        val bw = measuredW ?: if (bView.width > 0) bView.width else bView.measuredWidth
        val bh = measuredH ?: if (bView.height > 0) bView.height else bView.measuredHeight
        if (bw <= 0 || bh <= 0) return

        val mascotSizePx = (CounterPrefs.getMascotSizeDp(this) * density).toInt()
        val mascotCenterX = mParams.x + mView.paddingLeft + (if (mImage.width > 0) mImage.width else mascotSizePx) / 2
        val mascotVisualTop = mParams.y + mView.paddingTop
        val mascotVisualBottom = mascotVisualTop + (if (mImage.height > 0) mImage.height else mascotSizePx)

        val marginEdge = (8 * density).toInt()
        val gap = (4 * density).toInt()

        val showBelow = mascotVisualTop - bh - gap < (24 * density).toInt()
        imgBubbleTailTop?.visibility = if (showBelow) View.VISIBLE else View.GONE
        imgBubbleTailBottom?.visibility = if (showBelow) View.GONE else View.VISIBLE

        val desiredX = mascotCenterX - bw / 2
        val desiredY = if (showBelow) {
            mascotVisualBottom + gap
        } else {
            mascotVisualTop - bh - gap
        }

        val maxX = (screenW - bw - marginEdge).coerceAtLeast(marginEdge)
        val maxY = (screenH - bh - marginEdge).coerceAtLeast(marginEdge)
        bParams.x = desiredX.coerceIn(marginEdge, maxX)
        bParams.y = desiredY.coerceIn(marginEdge, maxY)

        runCatching { windowManager.updateViewLayout(bView, bParams) }
    }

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

    private fun computeOverlayPadding(sizePx: Int, jumpHeightDp: Int, petIntensity: Int): QuadPadding {
        val density = resources.displayMetrics.density
        val padTop = max((24 * density).toInt(), ((jumpHeightDp + 16) * density).toInt())
        val padBottom = (10 * density).toInt()
        val extraTiltPad = (sizePx * 0.18f * (petIntensity / 100f).coerceAtMost(1.8f)).toInt()
        val padSide = max((14 * density).toInt(), extraTiltPad)
        return QuadPadding(padSide, padTop, padSide, padBottom)
    }

    private data class QuadPadding(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private fun applyMascotAppearanceAndBounds() {
        val root = overlayView ?: return
        val iv = imgMascot ?: return
        val params = layoutParams ?: return
        val density = resources.displayMetrics.density

        val sizeDp = CounterPrefs.getMascotSizeDp(this)
        val jumpHeightDp = CounterPrefs.getJumpHeightDp(this)
        val petIntensity = CounterPrefs.getPetIntensity(this)
        val sizePx = (sizeDp * density).toInt()

        iv.layoutParams = iv.layoutParams.apply {
            width = sizePx
            height = sizePx
        }
        val pad = computeOverlayPadding(sizePx, jumpHeightDp, petIntensity)
        root.setPadding(pad.left, pad.top, pad.right, pad.bottom)
        mascotAnimator?.applyConfigFromPrefs()

        root.post {
            val (clampedX, clampedY) = clampToScreen(params.x, params.y, root)
            params.x = clampedX
            params.y = clampedY
            runCatching { windowManager.updateViewLayout(root, params) }
            if (isBubbleShowing) {
                repositionBubble()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.overlay_floating_mascot, null)
        val mascotView = view.findViewById<ImageView>(R.id.imgMascot)
        CounterPrefs.applyMascotImage(this, mascotView)

        val density = resources.displayMetrics.density
        val sizeDp = CounterPrefs.getMascotSizeDp(this)
        val jumpHeightDp = CounterPrefs.getJumpHeightDp(this)
        val petIntensity = CounterPrefs.getPetIntensity(this)
        val sizePx = (sizeDp * density).toInt()
        val pad = computeOverlayPadding(sizePx, jumpHeightDp, petIntensity)

        mascotView.layoutParams = mascotView.layoutParams.apply {
            width = sizePx
            height = sizePx
        }
        view.setPadding(pad.left, pad.top, pad.right, pad.bottom)

        val animator = MascotAnimator(mascotView).apply { applyConfigFromPrefs() }
        val (screenW, screenH) = getScreenSize()
        lastScreenWidth = screenW
        lastScreenHeight = screenH

        val estW = sizePx + pad.left + pad.right
        val estH = sizePx + pad.top + pad.bottom
        val defaultX = (screenW - estW) / 2
        val defaultY = (screenH * 0.28f).toInt()
        val savedPos = CounterPrefs.getPosition(this)
        val maxXInit = (screenW - estW).coerceAtLeast(0)
        val maxYInit = (screenH - estH).coerceAtLeast(0)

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

        // Separate non-touchable speech bubble window so it never steals touches or shifts the mascot
        val bView = inflater.inflate(R.layout.overlay_speech_bubble, null)
        bView.visibility = View.INVISIBLE
        bView.alpha = 0f
        val bParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val petDirThreshold = 10f * density
        val petMaxVerticalDrift = 56f * density
        val petMaxStartDistance = 84f * density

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
                        if (isBubbleShowing) repositionBubble()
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
                            if (isBubbleShowing) repositionBubble()
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    when {
                        isPetting -> animator.animatePetRelease()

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
                    if (isPetting) animator.animatePetRelease() else animator.animateReleaseSoft()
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

        bubbleView = bView
        bubbleParams = bParams
        tvBubbleText = bView.findViewById(R.id.tvBubbleText)
        imgBubbleTailTop = bView.findViewById(R.id.imgBubbleTailTop)
        imgBubbleTailBottom = bView.findViewById(R.id.imgBubbleTailBottom)

        windowManager.addView(view, params)
        windowManager.addView(bView, bParams)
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
        val sizePx = (CounterPrefs.getMascotSizeDp(this) * density).toInt()
        val estW = sizePx + view.paddingLeft + view.paddingRight
        val estH = sizePx + view.paddingTop + view.paddingBottom
        val w = if (view.width > 0) view.width else estW
        val h = if (view.height > 0) view.height else estH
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
        bubbleView?.let { bv ->
            bv.animate().cancel()
            runCatching { windowManager.removeView(bv) }
        }
        overlayView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        bubbleView = null
        bubbleParams = null
        tvBubbleText = null
        imgBubbleTailTop = null
        imgBubbleTailBottom = null
        isBubbleShowing = false
        overlayView = null
        imgMascot = null
        layoutParams = null
    }

    companion object {
        private const val CHANNEL_ID = "floating_mascot_channel"
        private const val NOTIFICATION_ID = 1001
        private const val BUBBLE_VISIBLE_MS = 3_800L
        const val ACTION_START = "com.floatingtap.counter.ACTION_START"
        const val ACTION_STOP = "com.floatingtap.counter.ACTION_STOP"

        @Volatile
        var isServiceRunning: Boolean = false
    }
}
