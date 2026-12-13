package com.copydeep.deepkey.keyboard.core

import android.media.AudioManager

/**
 * System-backed [KeySoundPlayer] delegating to Android's built-in three-voice
 * [AudioManager] key-press effects so clicks match the host ROM with zero
 * bundled audio assets and zero audio focus disruption.
 */
class SystemKeySoundPlayer(
    private val audioManager: AudioManager?,
) : KeySoundPlayer {

    override fun play(sound: KeySound) {
        val effect = when (sound) {
            KeySound.STANDARD -> AudioManager.FX_KEYPRESS_STANDARD
            KeySound.MODIFIER -> AudioManager.FX_KEYPRESS_SPACEBAR
            KeySound.DELETE -> AudioManager.FX_KEYPRESS_DELETE
        }
        // The two-arg overload with -1f uses the system stream volume while
        // letting the IME's own sound toggle work even when global touch
        // sounds are turned off in Android settings.
        audioManager?.playSoundEffect(effect, DEFAULT_VOLUME)
    }

    private companion object {
        const val DEFAULT_VOLUME = -1.0f
    }
}

/**
 * Single factory point selecting the keyboard's active [KeySoundPlayer].
 */
internal object KeySoundPlayers {

    fun createDefault(audioManager: AudioManager?): KeySoundPlayer =
        SystemKeySoundPlayer(audioManager)
}
