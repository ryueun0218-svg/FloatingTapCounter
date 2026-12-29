package com.floatingtap.counter

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.floatingtap.counter.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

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

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            CounterPrefs.KEY_COUNT, CounterPrefs.KEY_RUNNING -> {
                runOnUiThread { updateUi() }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.imgPreviewMascot.setOnClickListener { v ->
            val next = CounterPrefs.incrementCount(this)
            binding.tvMainCount.text = next.toString()
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            playPreviewBounce(v)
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
        updateUi()
    }

    override fun onStop() {
        CounterPrefs.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        updateUi()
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

    private fun playPreviewBounce(target: View) {
        target.animate().cancel()
        target.scaleX = 1.07f
        target.scaleY = 0.85f
        target.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .setDuration(240L)
            .setInterpolator(OvershootInterpolator(2.8f))
            .start()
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
