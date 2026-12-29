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
import kotlin.random.Random

class MascotAnimator(private val target: View) {

    private val handler = Handler(Looper.getMainLooper())
    private var activeJumpSet: AnimatorSet? = null
    private var isActive = true
    private var isPausedForTouch = false

    private val jumpRunnable = object : Runnable {
        override fun run() {
            if (!isActive || isPausedForTouch) return
            playIdleJump()
            val nextDelay = Random.nextLong(JUMP_INTERVAL_MIN_MS, JUMP_INTERVAL_MAX_MS)
            handler.postDelayed(this, nextDelay)
        }
    }

    fun startIdleLoop(initialDelayMs: Long = IDLE_START_DELAY_MS) {
        isActive = true
        isPausedForTouch = false
        handler.removeCallbacks(jumpRunnable)
        handler.postDelayed(jumpRunnable, initialDelayMs)
    }

    fun pauseForInteraction() {
        isPausedForTouch = true
        handler.removeCallbacks(jumpRunnable)
        cancelActiveJump()
        ensureBottomPivot()
    }

    fun resumeAfterInteraction(delayMs: Long = IDLE_START_DELAY_MS) {
        if (!isActive) return
        isPausedForTouch = false
        handler.removeCallbacks(jumpRunnable)
        handler.postDelayed(jumpRunnable, delayMs)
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

    fun updatePetTilt(angleDeg: Float) {
        ensureBottomPivot()
        target.animate().cancel()
        val clamped = angleDeg.coerceIn(-18f, 18f)
        target.rotation = clamped
        val absTilt = kotlin.math.abs(clamped) / 18f
        target.scaleX = 1.0f + 0.06f * absTilt
        target.scaleY = 1.0f - 0.05f * absTilt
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

    private fun playIdleJump() {
        if (!target.isAttachedToWindow) return
        ensureBottomPivot()
        cancelActiveJump()

        val jumpHeight = -22f * density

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

    companion object {
        const val IDLE_START_DELAY_MS = 3800L
        const val JUMP_INTERVAL_MIN_MS = 3400L
        const val JUMP_INTERVAL_MAX_MS = 5200L
    }
}
