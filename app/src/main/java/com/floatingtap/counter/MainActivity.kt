package com.floatingtap.counter

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.floatingtap.counter.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.abs
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var previewAnimator: MascotAnimator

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
        setupPreviewInteractions()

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
        previewAnimator.startIdleLoop(initialDelayMs = 2600L)
    }

    override fun onStop() {
        previewAnimator.pauseForInteraction()
        CounterPrefs.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onStop()
    }

    override fun onDestroy() {
        previewAnimator.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        updateUi()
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
                    if (isPetting) {
                        previewAnimator.animatePetRelease()
                    } else {
                        previewAnimator.animateReleaseSoft()
                    }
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
