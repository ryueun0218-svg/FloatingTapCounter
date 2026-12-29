package com.floatingtap.counter

import android.content.Context
import android.content.SharedPreferences

object CounterPrefs {
    private const val PREFS_NAME = "floating_tap_counter_prefs"
    const val KEY_COUNT = "tap_count"
    private const val KEY_POS_X = "overlay_pos_x"
    private const val KEY_POS_Y = "overlay_pos_y"
    const val KEY_RUNNING = "overlay_running"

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
}
