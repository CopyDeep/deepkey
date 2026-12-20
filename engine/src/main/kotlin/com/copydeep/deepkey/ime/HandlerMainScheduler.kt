package com.copydeep.deepkey.ime

import android.os.Handler
import com.copydeep.deepkey.core.spi.MainScheduler

/** Android [Handler]-backed [MainScheduler] for production IME controllers. */
class HandlerMainScheduler(
    private val handler: Handler,
) : MainScheduler {
    override fun post(runnable: Runnable) {
        handler.post(runnable)
    }

    override fun postDelayed(runnable: Runnable, delayMs: Long) {
        handler.postDelayed(runnable, delayMs)
    }

    override fun removeCallbacks(runnable: Runnable) {
        handler.removeCallbacks(runnable)
    }
}
