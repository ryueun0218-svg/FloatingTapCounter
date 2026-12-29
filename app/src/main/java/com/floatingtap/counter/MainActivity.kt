package com.floatingtap.counter

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.floatingtap.counter.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var previewAnimator: MascotAnimator
    private val uiHandler = Handler(Looper.getMainLooper())
    private val hidePreviewBubbleRunnable = Runnable { hidePreviewBubble() }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateUi()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        startOverlayService()
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            val saved = CounterPrefs.saveCustomImage(this, uri)
            if (saved) {
                Toast.makeText(this, R.string.toast_image_updated, Toast.LENGTH_SHORT).show()
                updateMascotPreview()
            } else {
                Toast.makeText(this, R.string.toast_image_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            CounterPrefs.KEY_COUNT,
            CounterPrefs.KEY_RUNNING -> runOnUiThread { updateUi() }

            CounterPrefs.KEY_IMAGE_VERSION -> runOnUiThread { updateMascotPreview() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        previewAnimator = MascotAnimator(binding.imgPreviewMascot)
        previewAnimator.applyConfigFromPrefs()

        setupPreviewInteractions()
        setupSliders()
        setupSpeechControls()

        binding.btnChangeImage.setOnClickListener {
            pickImageLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        binding.btnResetImage.setOnClickListener {
            CounterPrefs.clearCustomImage(this)
            Toast.makeText(this, R.string.toast_image_reset, Toast.LENGTH_SHORT).show()
            updateMascotPreview()
        }

        binding.btnGrantPermission.setOnClickListener {
            openOverlayPermissionSettings()
        }

        binding.btnToggleOverlay.setOnClickListener {
            if (FloatingOverlayService.isServiceRunning) {
                stopOverlayService()
            } else {
                requestPermissionsAndStart()
            }
        }

        binding.btnResetCount.setOnClickListener {
            showResetDialog()
        }
    }

    override fun onStart() {
        super.onStart()
        CounterPrefs.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        updateMascotPreview()
        updateUi()
        previewAnimator.applyConfigFromPrefs()
        previewAnimator.startIdleLoop()
    }

    override fun onStop() {
        uiHandler.removeCallbacks(hidePreviewBubbleRunnable)
        previewAnimator.pauseForInteraction()
        CounterPrefs.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onStop()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        previewAnimator.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        updateUi()
    }

    private fun setupSliders() {
        val sizeDp = CounterPrefs.getMascotSizeDp(this)
        val intervalSec = CounterPrefs.getJumpIntervalSec(this)
        val jumpHeightDp = CounterPrefs.getJumpHeightDp(this)
        val petIntensity = CounterPrefs.getPetIntensity(this)

        binding.sliderSize.value = snapValue(sizeDp.toFloat(), 64f, 240f, 4f)
        binding.sliderJumpInterval.value = snapValue(intervalSec.toFloat(), 1f, 15f, 1f)
        binding.sliderJumpHeight.value = snapValue(jumpHeightDp.toFloat(), 0f, 60f, 2f)
        binding.sliderPetIntensity.value = snapValue(petIntensity.toFloat(), 20f, 200f, 10f)

        updateSliderLabels(sizeDp, intervalSec, jumpHeightDp, petIntensity)
        applyPreviewSize(sizeDp)

        binding.sliderSize.addOnChangeListener { _, value, fromUser ->
            val v = value.roundToInt()
            binding.tvSizeValue.text = getString(R.string.value_dp, v)
            applyPreviewSize(v)
            if (fromUser) CounterPrefs.setMascotSizeDp(this, v)
        }

        binding.sliderJumpInterval.addOnChangeListener { _, value, fromUser ->
            val v = value.roundToInt()
            binding.tvJumpIntervalValue.text = getString(R.string.value_sec, v)
            if (fromUser) {
                CounterPrefs.setJumpIntervalSec(this, v)
                previewAnimator.jumpIntervalSec = v
                previewAnimator.rescheduleIdleLoop()
            }
        }

        binding.sliderJumpHeight.addOnChangeListener { _, value, fromUser ->
            val v = value.roundToInt()
            binding.tvJumpHeightValue.text =
                if (v == 0) getString(R.string.value_jump_off) else getString(R.string.value_dp, v)
            if (fromUser) {
                CounterPrefs.setJumpHeightDp(this, v)
                previewAnimator.jumpHeightDp = v
                if (v > 0) previewAnimator.startIdleLoop(initialDelayMs = 600L)
            }
        }

        binding.sliderPetIntensity.addOnChangeListener { _, value, fromUser ->
            val v = value.roundToInt()
            binding.tvPetIntensityValue.text = getString(R.string.value_percent, v)
            if (fromUser) {
                CounterPrefs.setPetIntensity(this, v)
                previewAnimator.petIntensityPercent = v
            }
        }
    }

    private fun snapValue(value: Float, min: Float, max: Float, step: Float): Float {
        val clamped = value.coerceIn(min, max)
        val steps = ((clamped - min) / step).roundToInt()
        return (min + steps * step).coerceIn(min, max)
    }

    private fun updateSliderLabels(sizeDp: Int, intervalSec: Int, heightDp: Int, intensity: Int) {
        binding.tvSizeValue.text = getString(R.string.value_dp, sizeDp)
        binding.tvJumpIntervalValue.text = getString(R.string.value_sec, intervalSec)
        binding.tvJumpHeightValue.text =
            if (heightDp == 0) getString(R.string.value_jump_off) else getString(R.string.value_dp, heightDp)
        binding.tvPetIntensityValue.text = getString(R.string.value_percent, intensity)
    }

    private fun applyPreviewSize(sizeDp: Int) {
        val density = resources.displayMetrics.density
        // Scale preview smoothly inside its card while the floating overlay uses full 64..240dp
        val previewDp = 56f + ((sizeDp - CounterPrefs.MIN_MASCOT_SIZE_DP).toFloat() /
            (CounterPrefs.MAX_MASCOT_SIZE_DP - CounterPrefs.MIN_MASCOT_SIZE_DP)) * 84f
        val px = (previewDp * density).toInt()
        binding.imgPreviewMascot.layoutParams = binding.imgPreviewMascot.layoutParams.apply {
            width = px
            height = px
        }
    }

    private fun setupSpeechControls() {
        binding.switchSpeechEnabled.isChecked = CounterPrefs.isSpeechEnabled(this)
        binding.etSpeechLines.setText(CounterPrefs.getSpeechRawText(this))
        updateSpeechCountLabel()

        binding.switchSpeechEnabled.setOnCheckedChangeListener { _, isChecked ->
            CounterPrefs.setSpeechEnabled(this, isChecked)
        }

        binding.btnSaveSpeech.setOnClickListener {
            val raw = binding.etSpeechLines.text?.toString() ?: ""
            CounterPrefs.setSpeechRawText(this, raw)
            val lines = CounterPrefs.getSpeechLines(this)
            updateSpeechCountLabel()
            if (lines.isEmpty()) {
                Toast.makeText(this, R.string.toast_speech_cleared, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    this,
                    getString(R.string.toast_speech_saved, lines.size),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        binding.btnPreviewSpeech.setOnClickListener {
            val raw = binding.etSpeechLines.text?.toString() ?: ""
            val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (lines.isEmpty()) {
                Toast.makeText(this, R.string.toast_speech_empty, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showPreviewBubble(lines.random())
        }
    }

    private fun updateSpeechCountLabel() {
        val count = CounterPrefs.getSpeechLines(this).size
        binding.tvSpeechCountInfo.text = getString(R.string.speech_count_saved, count)
    }

    private fun showPreviewBubble(text: String) {
        uiHandler.removeCallbacks(hidePreviewBubbleRunnable)
        binding.tvPreviewBubble.text = text
        val container = binding.previewBubbleContainer
        container.animate().cancel()
        container.visibility = View.VISIBLE
        container.alpha = 0f
        container.scaleX = 0.72f
        container.scaleY = 0.72f
        container.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240L)
            .setInterpolator(OvershootInterpolator(2.2f))
            .start()
        uiHandler.postDelayed(hidePreviewBubbleRunnable, 3_200L)
    }

    private fun hidePreviewBubble() {
        val container = binding.previewBubbleContainer
        container.animate().cancel()
        container.animate()
            .alpha(0f)
            .scaleX(0.85f)
            .scaleY(0.85f)
            .setDuration(180L)
            .withEndAction { container.visibility = View.INVISIBLE }
            .start()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPreviewInteractions() {
        val density = resources.displayMetrics.density
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var initialTouchX = 0f
        var prevTouchX = 0f
        var travelX = 0f
        var isPetting = false

        binding.imgPreviewMascot.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    previewAnimator.pauseForInteraction()
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    initialTouchX = event.rawX
                    prevTouchX = event.rawX
                    travelX = 0f
                    isPetting = false
                    previewAnimator.animatePressDown()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val stepDx = event.rawX - prevTouchX
                    prevTouchX = event.rawX
                    if (!isPetting && abs(dx) > touchSlop) {
                        isPetting = true
                    }
                    if (isPetting) {
                        travelX += abs(stepDx)
                        val wave = sin((travelX / (24f * density)).toDouble()).toFloat() * 14f
                        val lean = (dx / (28f * density)).coerceIn(-1f, 1f) * 6f
                        previewAnimator.updatePetTilt(wave + lean)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (isPetting) {
                        previewAnimator.animatePetRelease()
                    } else {
                        val next = CounterPrefs.incrementCount(this)
                        binding.tvMainCount.text = next.toString()
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        previewAnimator.animateTapBounce()
                    }
                    previewAnimator.resumeAfterInteraction()
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (isPetting) previewAnimator.animatePetRelease() else previewAnimator.animateReleaseSoft()
                    previewAnimator.resumeAfterInteraction()
                    true
                }

                else -> false
            }
        }
    }

    private fun updateMascotPreview() {
        CounterPrefs.applyMascotImage(this, binding.imgPreviewMascot)
        binding.btnResetImage.visibility =
            if (CounterPrefs.hasCustomImage(this)) View.VISIBLE else View.GONE
    }

    private fun requestPermissionsAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.toast_permission_required, Toast.LENGTH_SHORT).show()
            openOverlayPermissionSettings()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        startOverlayService()
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        overlayPermissionLauncher.launch(intent)
    }

    private fun startOverlayService() {
        val intent = Intent(this, FloatingOverlayService::class.java).apply {
            action = FloatingOverlayService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopOverlayService() {
        val intent = Intent(this, FloatingOverlayService::class.java).apply {
            action = FloatingOverlayService.ACTION_STOP
        }
        startService(intent)
    }

    private fun showResetDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.reset_dialog_title)
            .setMessage(R.string.reset_dialog_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.reset_confirm) { _, _ ->
                CounterPrefs.setCount(this, 0)
                Toast.makeText(this, R.string.toast_reset_done, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun updateUi() {
        binding.tvMainCount.text = CounterPrefs.getCount(this).toString()

        val hasOverlayPermission = Settings.canDrawOverlays(this)
        if (hasOverlayPermission) {
            binding.tvPermissionStatus.text = getString(R.string.permission_granted)
            binding.tvPermissionStatus.setTextColor(
                ContextCompat.getColor(this, R.color.status_green)
            )
            binding.btnGrantPermission.visibility = View.GONE
        } else {
            binding.tvPermissionStatus.text = getString(R.string.permission_needed)
            binding.tvPermissionStatus.setTextColor(
                ContextCompat.getColor(this, R.color.status_amber)
            )
            binding.btnGrantPermission.visibility = View.VISIBLE
        }

        val running = FloatingOverlayService.isServiceRunning
        if (running) {
            binding.btnToggleOverlay.text = getString(R.string.btn_stop_overlay)
            binding.btnToggleOverlay.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.stop_red)
        } else {
            binding.btnToggleOverlay.text = getString(R.string.btn_start_overlay)
            binding.btnToggleOverlay.backgroundTintList =
                ContextCompat.getColorStateList(this, R.color.accent_coral)
        }
    }
}
