package com.floatingtap.counter

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.abs
import kotlin.random.Random

class MascotAnimator(private val target: View) {

    private val handler = Handler(Looper.getMainLooper())
    private var activeJumpSet: AnimatorSet? = null
    private var isActive = true
    private var isPausedForTouch = false

    var jumpIntervalSec: Int = CounterPrefs.DEFAULT_JUMP_INTERVAL_SEC
    var jumpHeightDp: Int = CounterPrefs.DEFAULT_JUMP_HEIGHT_DP
    var petIntensityPercent: Int = CounterPrefs.DEFAULT_PET_INTENSITY

    private val jumpRunnable = object : Runnable {
        override fun run() {
            if (!isActive || isPausedForTouch) return
            if (jumpHeightDp > 0) {
                playIdleJump()
            }
            handler.postDelayed(this, nextJumpDelayMs())
        }
    }

    fun applyConfigFromPrefs() {
        val ctx = target.context
        jumpIntervalSec = CounterPrefs.getJumpIntervalSec(ctx)
        jumpHeightDp = CounterPrefs.getJumpHeightDp(ctx)
        petIntensityPercent = CounterPrefs.getPetIntensity(ctx)
    }

    fun startIdleLoop(initialDelayMs: Long = nextJumpDelayMs()) {
        isActive = true
        isPausedForTouch = false
        handler.removeCallbacks(jumpRunnable)
        handler.postDelayed(jumpRunnable, initialDelayMs.coerceAtLeast(600L))
    }

    fun rescheduleIdleLoop() {
        if (!isActive || isPausedForTouch) return
        handler.removeCallbacks(jumpRunnable)
        handler.postDelayed(jumpRunnable, nextJumpDelayMs())
    }

    fun pauseForInteraction() {
        isPausedForTouch = true
        handler.removeCallbacks(jumpRunnable)
        cancelActiveJump()
        ensureBottomPivot()
    }

    fun resumeAfterInteraction() {
        if (!isActive) return
        isPausedForTouch = false
        handler.removeCallbacks(jumpRunnable)
        handler.postDelayed(jumpRunnable, nextJumpDelayMs())
    }

    fun release() {
        isActive = false
        handler.removeCallbacksAndMessages(null)
        cancelActiveJump()
        target.animate().cancel()
    }

    fun animatePressDown() {
        ensureBottomPivot()
        target.animate().cancel()
        target.animate()
            .scaleX(1.07f)
            .scaleY(0.84f)
            .translationY(4f * density)
            .rotation(0f)
            .setDuration(75L)
            .start()
    }

    fun animateReleaseSoft() {
        ensureBottomPivot()
        target.animate().cancel()
        target.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .translationY(0f)
            .rotation(0f)
            .setDuration(150L)
            .setInterpolator(OvershootInterpolator(1.8f))
            .start()
    }

    fun animateTapBounce() {
        ensureBottomPivot()
        target.animate().cancel()
        target.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .translationY(0f)
            .rotation(0f)
            .setDuration(250L)
            .setInterpolator(OvershootInterpolator(3.0f))
            .start()
    }

    fun updatePetTilt(baseAngleDeg: Float) {
        ensureBottomPivot()
        target.animate().cancel()
        val intensity = petIntensityPercent / 100f
        val maxAngle = (18f * intensity).coerceAtMost(38f)
        val clamped = (baseAngleDeg * intensity).coerceIn(-maxAngle, maxAngle)
        target.rotation = clamped
        val normalized = if (maxAngle > 0f) abs(clamped) / maxAngle else 0f
        target.scaleX = 1.0f + (0.06f * intensity).coerceAtMost(0.14f) * normalized
        target.scaleY = 1.0f - (0.05f * intensity).coerceAtMost(0.12f) * normalized
        target.translationY = 0f
    }

    fun animatePetRelease() {
        ensureBottomPivot()
        target.animate().cancel()
        target.animate()
            .rotation(0f)
            .scaleX(1.0f)
            .scaleY(1.0f)
            .translationY(0f)
            .setDuration(320L)
            .setInterpolator(OvershootInterpolator(2.8f))
            .start()
    }

    private fun nextJumpDelayMs(): Long {
        val baseMs = (jumpIntervalSec.coerceAtLeast(1) * 1000L)
        val jitter = (baseMs * 0.18f).toLong()
        if (jitter <= 0L) return baseMs
        return Random.nextLong((baseMs - jitter).coerceAtLeast(700L), baseMs + jitter + 1L)
    }

    private fun playIdleJump() {
        if (!target.isAttachedToWindow) return
        ensureBottomPivot()
        cancelActiveJump()

        val jumpHeight = -jumpHeightDp.toFloat() * density

        val crouchSet = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(target, View.SCALE_X, target.scaleX, 1.08f),
                ObjectAnimator.ofFloat(target, View.SCALE_Y, target.scaleY, 0.87f),
                ObjectAnimator.ofFloat(target, View.TRANSLATION_Y, target.translationY, 2f * density)
            )
            duration = 95L
            interpolator = DecelerateInterpolator()
        }

        val riseSet = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(target, View.SCALE_X, 1.08f, 0.93f),
                ObjectAnimator.ofFloat(target, View.SCALE_Y, 0.87f, 1.10f),
                ObjectAnimator.ofFloat(target, View.TRANSLATION_Y, 2f * density, jumpHeight)
            )
            duration = 190L
            interpolator = DecelerateInterpolator()
        }

        val fallSet = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(target, View.SCALE_X, 0.93f, 1.04f),
                ObjectAnimator.ofFloat(target, View.SCALE_Y, 1.10f, 0.94f),
                ObjectAnimator.ofFloat(target, View.TRANSLATION_Y, jumpHeight, 0f)
            )
            duration = 175L
            interpolator = AccelerateInterpolator()
        }

        val settleSet = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(target, View.SCALE_X, 1.04f, 1.0f),
                ObjectAnimator.ofFloat(target, View.SCALE_Y, 0.94f, 1.0f),
                ObjectAnimator.ofFloat(target, View.TRANSLATION_Y, 0f, 0f)
            )
            duration = 200L
            interpolator = OvershootInterpolator(2.2f)
        }

        val fullJump = AnimatorSet().apply {
            playSequentially(crouchSet, riseSet, fallSet, settleSet)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (activeJumpSet === animation) {
                        activeJumpSet = null
                    }
                }
            })
        }

        activeJumpSet = fullJump
        fullJump.start()
    }

    private fun cancelActiveJump() {
        activeJumpSet?.cancel()
        activeJumpSet = null
    }

    private fun ensureBottomPivot() {
        if (target.width > 0 && target.height > 0) {
            target.pivotX = target.width * 0.5f
            target.pivotY = target.height * 0.92f
        }
    }

    private val density: Float
        get() = target.resources.displayMetrics.density
}
