package com.copydeep.deepkey.keyboard.core

import android.os.Handler
import com.copydeep.deepkey.core.spi.TimerScheduler

/**
 * Single-slot delayed timer backed by a [TimerScheduler] (normally wrapping
 * `KeyboardView.handler` via the [Handler] secondary constructor). Replaces
 * per-controller `Runnable?` + `postDelayed` + `removeCallbacks` boilerplate.
 */
class DelayedTimer(private val scheduler: TimerScheduler) {

    constructor(handler: Handler) : this(
        object : TimerScheduler {
            override fun postDelayed(runnable: Runnable, delayMs: Long) {
                handler.postDelayed(runnable, delayMs)
            }

            override fun removeCallbacks(runnable: Runnable) {
                handler.removeCallbacks(runnable)
            }
        },
    )

    private var pending: Runnable? = null

    fun schedule(delayMs: Long, action: () -> Unit) {
        cancel()
        val runnable = object : Runnable {
            override fun run() {
                if (pending !== this) return
                pending = null
                action()
            }
        }
        pending = runnable
        scheduler.postDelayed(runnable, delayMs)
    }

    fun cancel() {
        pending?.let(scheduler::removeCallbacks)
        pending = null
    }
}

/**
 * Delays item press haptic feedback so a quick swipe starting on an emoji tile
 * or clipboard card cancels silently instead of buzzing like a tap, while a
 * quick tap still triggers haptic immediately on release.
 */
class DelayedTapFeedback(
    handler: Handler,
    private val delayMs: Long,
    private val onTrigger: () -> Unit,
) {
    private val timer = DelayedTimer(handler)
    private var fired = false

    fun schedule(isStillValid: () -> Boolean) {
        fired = false
        timer.schedule(delayMs) {
            if (isStillValid()) {
                fired = true
                onTrigger()
            }
        }
    }

    fun markHandled() {
        timer.cancel()
        fired = true
    }

    fun triggerIfNeeded() {
        timer.cancel()
        if (!fired) {
            fired = true
            onTrigger()
        }
    }

    fun cancel() {
        timer.cancel()
        fired = false
    }
}
