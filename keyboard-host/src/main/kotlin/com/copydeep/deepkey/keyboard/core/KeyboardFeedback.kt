package com.copydeep.deepkey.keyboard.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.core.content.ContextCompat
import com.copydeep.deepkey.keyboard.style.FeedbackSettings

/**
 * Android key-press feedback coordinator.
 *
 * Delegates policy and lifecycle state to [FeedbackDispatcher], routes haptics
 * through [View.performHapticFeedback], and caches the device ringer mode via
 * a broadcast receiver so hot-path key presses perform zero Binder queries.
 */
class KeyboardFeedback(
    private val view: View,
    private val audioManager: AudioManager?,
    soundPlayer: KeySoundPlayer = KeySoundPlayers.createDefault(view.context, audioManager),
    initialSettings: FeedbackSettings = FeedbackSettings.Default,
) {

    private val appContext = view.context.applicationContext
    private var attached = false
    private var observing = false

    private val dispatcher = FeedbackDispatcher(
        performHaptic = ::performHaptic,
        soundPlayer = soundPlayer,
        initialSettings = initialSettings,
    )

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.RINGER_MODE_CHANGED_ACTION) {
                val mode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)
                val allowsSound = if (mode >= 0) {
                    mode == AudioManager.RINGER_MODE_NORMAL
                } else {
                    readRingerAllowsSound()
                }
                dispatcher.setRingerAllowsSound(allowsSound)
            }
        }
    }

    /** Registers ringer-mode monitoring and lazily prepares sound only when key sound is enabled. */
    fun attach() {
        attached = true
        val soundEnabled = dispatcher.settings.keySoundEnabled
        val allowsSound = if (soundEnabled) readRingerAllowsSound() else true
        dispatcher.attach(allowsSound)
        if (soundEnabled) {
            ensureObservingRinger()
        } else {
            stopObservingRinger()
        }
    }

    /** Unregisters receivers and releases any loaded sound backend resources. */
    fun detach() {
        attached = false
        dispatcher.detach()
        stopObservingRinger()
    }

    /** Applies updated sound/haptic toggles live without triggering view relayout. */
    fun updateSettings(settings: FeedbackSettings) {
        val wasEnabled = dispatcher.settings.keySoundEnabled
        dispatcher.updateSettings(settings)
        if (!attached) return
        if (settings.keySoundEnabled) {
            if (!wasEnabled || !observing) {
                dispatcher.setRingerAllowsSound(readRingerAllowsSound())
            }
            ensureObservingRinger()
        } else {
            stopObservingRinger()
        }
    }

    /** Triggers haptic and/or sound feedback for a semantic [FeedbackEvent]. */
    fun trigger(event: FeedbackEvent) {
        dispatcher.trigger(event)
    }

    private fun ensureObservingRinger() {
        if (observing) return
        observing = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                ringerReceiver,
                IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            true
        }.getOrDefault(false)
    }

    private fun stopObservingRinger() {
        if (!observing) return
        observing = false
        runCatching { appContext.unregisterReceiver(ringerReceiver) }
    }

    private fun performHaptic(style: HapticStyle) {
        val constant = when (style) {
            HapticStyle.KEY_TAP -> HapticFeedbackConstants.KEYBOARD_TAP
            HapticStyle.SELECTION_TICK -> HapticFeedbackConstants.TEXT_HANDLE_MOVE
        }
        view.performHapticFeedback(constant)
    }

    private fun readRingerAllowsSound(): Boolean = runCatching {
        audioManager?.ringerMode == AudioManager.RINGER_MODE_NORMAL
    }.getOrDefault(true)
}
