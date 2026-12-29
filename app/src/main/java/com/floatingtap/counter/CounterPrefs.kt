package com.floatingtap.counter

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.widget.ImageView
import androidx.core.graphics.scale
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

object CounterPrefs {
    private const val PREFS_NAME = "floating_tap_counter_prefs"
    const val KEY_COUNT = "tap_count"
    private const val KEY_POS_X = "overlay_pos_x"
    private const val KEY_POS_Y = "overlay_pos_y"
    const val KEY_RUNNING = "overlay_running"
    const val KEY_IMAGE_VERSION = "mascot_image_version"

    // Customizable motion, size & speech settings
    const val KEY_MASCOT_SIZE_DP = "mascot_size_dp"
    const val KEY_JUMP_INTERVAL_SEC = "jump_interval_sec"
    const val KEY_JUMP_HEIGHT_DP = "jump_height_dp"
    const val KEY_PET_INTENSITY = "pet_intensity_percent"
    const val KEY_SPEECH_ENABLED = "speech_enabled"
    const val KEY_SPEECH_LINES = "speech_lines"

    const val MIN_MASCOT_SIZE_DP = 64
    const val MAX_MASCOT_SIZE_DP = 240
    const val DEFAULT_MASCOT_SIZE_DP = 108

    const val MIN_JUMP_INTERVAL_SEC = 1
    const val MAX_JUMP_INTERVAL_SEC = 15
    const val DEFAULT_JUMP_INTERVAL_SEC = 4

    const val MIN_JUMP_HEIGHT_DP = 0
    const val MAX_JUMP_HEIGHT_DP = 60
    const val DEFAULT_JUMP_HEIGHT_DP = 22

    const val MIN_PET_INTENSITY = 20
    const val MAX_PET_INTENSITY = 200
    const val DEFAULT_PET_INTENSITY = 100

    private const val CUSTOM_IMAGE_NAME = "custom_mascot.png"
    private const val MAX_IMAGE_DIM = 512

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getCount(context: Context): Int =
        prefs(context).getInt(KEY_COUNT, 0)

    fun setCount(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_COUNT, value.coerceAtLeast(0)).apply()
    }

    fun incrementCount(context: Context): Int {
        val next = getCount(context) + 1
        setCount(context, next)
        return next
    }

    fun getPosition(context: Context): Pair<Int, Int>? {
        val p = prefs(context)
        return if (p.contains(KEY_POS_X) && p.contains(KEY_POS_Y)) {
            p.getInt(KEY_POS_X, 0) to p.getInt(KEY_POS_Y, 0)
        } else {
            null
        }
    }

    fun savePosition(context: Context, x: Int, y: Int) {
        prefs(context).edit()
            .putInt(KEY_POS_X, x)
            .putInt(KEY_POS_Y, y)
            .apply()
    }

    fun isRunning(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RUNNING, false)

    fun setRunning(context: Context, running: Boolean) {
        prefs(context).edit().putBoolean(KEY_RUNNING, running).apply()
    }

    // Size (dp)
    fun getMascotSizeDp(context: Context): Int =
        prefs(context).getInt(KEY_MASCOT_SIZE_DP, DEFAULT_MASCOT_SIZE_DP)
            .coerceIn(MIN_MASCOT_SIZE_DP, MAX_MASCOT_SIZE_DP)

    fun setMascotSizeDp(context: Context, sizeDp: Int) {
        prefs(context).edit()
            .putInt(KEY_MASCOT_SIZE_DP, sizeDp.coerceIn(MIN_MASCOT_SIZE_DP, MAX_MASCOT_SIZE_DP))
            .apply()
    }

    // Jump interval (sec)
    fun getJumpIntervalSec(context: Context): Int =
        prefs(context).getInt(KEY_JUMP_INTERVAL_SEC, DEFAULT_JUMP_INTERVAL_SEC)
            .coerceIn(MIN_JUMP_INTERVAL_SEC, MAX_JUMP_INTERVAL_SEC)

    fun setJumpIntervalSec(context: Context, sec: Int) {
        prefs(context).edit()
            .putInt(KEY_JUMP_INTERVAL_SEC, sec.coerceIn(MIN_JUMP_INTERVAL_SEC, MAX_JUMP_INTERVAL_SEC))
            .apply()
    }

    // Jump height (dp)
    fun getJumpHeightDp(context: Context): Int =
        prefs(context).getInt(KEY_JUMP_HEIGHT_DP, DEFAULT_JUMP_HEIGHT_DP)
            .coerceIn(MIN_JUMP_HEIGHT_DP, MAX_JUMP_HEIGHT_DP)

    fun setJumpHeightDp(context: Context, heightDp: Int) {
        prefs(context).edit()
            .putInt(KEY_JUMP_HEIGHT_DP, heightDp.coerceIn(MIN_JUMP_HEIGHT_DP, MAX_JUMP_HEIGHT_DP))
            .apply()
    }

    // Petting wiggle intensity (%)
    fun getPetIntensity(context: Context): Int =
        prefs(context).getInt(KEY_PET_INTENSITY, DEFAULT_PET_INTENSITY)
            .coerceIn(MIN_PET_INTENSITY, MAX_PET_INTENSITY)

    fun setPetIntensity(context: Context, percent: Int) {
        prefs(context).edit()
            .putInt(KEY_PET_INTENSITY, percent.coerceIn(MIN_PET_INTENSITY, MAX_PET_INTENSITY))
            .apply()
    }

    // Speech bubbles
    fun isSpeechEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SPEECH_ENABLED, true)

    fun setSpeechEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SPEECH_ENABLED, enabled).apply()
    }

    fun getSpeechRawText(context: Context): String =
        prefs(context).getString(KEY_SPEECH_LINES, "") ?: ""

    fun setSpeechRawText(context: Context, text: String) {
        prefs(context).edit().putString(KEY_SPEECH_LINES, text).apply()
    }

    fun getSpeechLines(context: Context): List<String> =
        getSpeechRawText(context)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

    fun customImageFile(context: Context): File =
        File(context.applicationContext.filesDir, CUSTOM_IMAGE_NAME)

    fun hasCustomImage(context: Context): Boolean {
        val f = customImageFile(context)
        return f.exists() && f.length() > 0L
    }

    fun saveCustomImage(context: Context, uri: Uri): Boolean {
        return runCatching {
            val resolver = context.applicationContext.contentResolver
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return false

            var sampleSize = 1
            while (max(boundsOpts.outWidth, boundsOpts.outHeight) / sampleSize > MAX_IMAGE_DIM * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return false

            val rotated = applyExifRotation(resolver, uri, decoded)
            val finalBitmap = scaleDownIfNeeded(rotated, MAX_IMAGE_DIM)

            val outFile = customImageFile(context)
            val tmpFile = File(outFile.parentFile, "$CUSTOM_IMAGE_NAME.tmp")
            FileOutputStream(tmpFile).use { fos ->
                finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                fos.flush()
            }
            if (outFile.exists()) outFile.delete()
            check(tmpFile.renameTo(outFile)) { "Failed to move custom mascot image" }

            if (finalBitmap !== rotated) finalBitmap.recycle()
            if (rotated !== decoded) rotated.recycle()
            decoded.recycle()

            bumpImageVersion(context)
            true
        }.getOrDefault(false)
    }

    fun clearCustomImage(context: Context) {
        val file = customImageFile(context)
        if (file.exists()) {
            file.delete()
        }
        bumpImageVersion(context)
    }

    private fun bumpImageVersion(context: Context) {
        val next = prefs(context).getLong(KEY_IMAGE_VERSION, 0L) + 1L
        prefs(context).edit().putLong(KEY_IMAGE_VERSION, next).apply()
    }

    fun applyMascotImage(context: Context, imageView: ImageView) {
        val file = customImageFile(context)
        if (file.exists() && file.length() > 0L) {
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            if (bitmap != null) {
                imageView.setImageBitmap(bitmap)
                return
            }
        }
        imageView.setImageResource(R.drawable.mascot_character)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val maxSide = max(bitmap.width, bitmap.height)
        if (maxSide <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / maxSide.toFloat()
        val newW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val newH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return bitmap.scale(newW, newH, filter = true)
    }

    private fun applyExifRotation(
        resolver: android.content.ContentResolver,
        uri: Uri,
        bitmap: Bitmap
    ): Bitmap {
        return runCatching {
            val exif = resolver.openInputStream(uri)?.use {
                android.media.ExifInterface(it)
            } ?: return bitmap
            val orientation = exif.getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
            val matrix = Matrix()
            when (orientation) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
                android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
                else -> return bitmap
            }
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }
}
