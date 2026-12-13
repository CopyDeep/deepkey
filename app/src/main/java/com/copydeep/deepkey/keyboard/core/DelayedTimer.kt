package com.copydeep.deepkey.keyboard.core

import android.os.Handler
import com.copydeep.deepkey.keyboard.KeyboardView

/**
 * Single-slot delayed main-thread timer backed by a shared [Handler] (normally
 * `KeyboardView.handler`). Replaces per-controller `Runnable?` + `postDelayed`
 * + `removeCallbacks` boilerplate and avoids allocating redundant `Handler`
 * instances.
 */
internal class DelayedTimer(private val handler: Handler) {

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
        handler.postDelayed(runnable, delayMs)
    }

    fun cancel() {
        pending?.let(handler::removeCallbacks)
        pending = null
    }
}

/**
 * Delays item press haptic feedback so a quick swipe starting on an emoji tile
 * or clipboard card cancels silently instead of buzzing like a tap, while a
 * quick tap still triggers haptic immediately on release.
 */
internal class DelayedTapFeedback(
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
