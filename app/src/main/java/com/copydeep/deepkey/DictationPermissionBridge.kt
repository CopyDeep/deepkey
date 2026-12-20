package com.copydeep.deepkey

/** Process-local callback between the microphone permission activity and the IME service. */
object DictationPermissionBridge {
    var pending: ((Boolean) -> Unit)? = null

    fun deliver(granted: Boolean) {
        val callback = pending
        pending = null
        callback?.invoke(granted)
    }
}
