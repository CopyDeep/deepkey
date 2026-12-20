package com.copydeep.deepkey.ime.clipboard

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.SystemClock
import com.copydeep.deepkey.ime.StoragePaths
import com.copydeep.deepkey.ime.UserDataManager
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings
import java.util.concurrent.Executor

/**
 * Owns system clipboard listening, local recent + favorites persistence, and
 * clipboard-page management actions.
 */
internal class ClipboardCoordinator(
    private val context: Context,
    private val handler: Handler,
    private val ioExecutor: Executor,
    private val viewProvider: () -> KeyboardView?,
    private val isKeyboardShown: () -> Boolean,
    private val isCapsuleEnabled: () -> Boolean = { true },
    private val onNewClip: (String) -> Unit = {},
    private val onCapsuleInvalidated: () -> Unit = {},
) {

    private val clipboardManager: ClipboardManager? =
        context.getSystemService(ClipboardManager::class.java)

    private data class SystemClip(val text: String, val timestamp: Long)

    private var lastClipText: String? = null
    private var lastClipTimestamp: Long = 0L
    private var storeHydrated = false
    private var pendingInitialSync = false
    private val capsuleState = ClipboardCapsuleState(
        nowElapsedMs = SystemClock::elapsedRealtime,
        nowWallMs = System::currentTimeMillis,
    )
    @Volatile
    private var closed = false

    private val store: ClipboardHistoryStore = ClipboardHistoryStore.loadAsync(
        file = StoragePaths.clipboardHistoryFile(context),
        executor = ioExecutor,
        onLoaded = {
            handler.post {
                if (closed) return@post
                storeHydrated = true
                if (lastClipText == null) {
                    val persisted = store.mostRecentText()
                    if (persisted != null) {
                        lastClipText = persisted
                        lastClipTimestamp = TIMESTAMP_HYDRATED_UNKNOWN
                    }
                }
                val view = viewProvider()
                if (view != null && view.isClipboardPageActive) {
                    syncEntriesToView()
                }
                if (pendingInitialSync) {
                    pendingInitialSync = false
                    syncFromSystem(fromListener = false, notifyIfCaptured = true)
                }
            }
        },
    )

    private val listener =
        ClipboardManager.OnPrimaryClipChangedListener { syncFromSystem(fromListener = true) }

    private var attached = false

    fun attach() {
        if (attached) return
        clipboardManager?.addPrimaryClipChangedListener(listener)
        attached = true
    }

    fun close(async: Boolean = false) {
        closed = true
        if (attached) {
            clipboardManager?.removePrimaryClipChangedListener(listener)
            attached = false
        }
        store.close(async = async)
    }

    /** Pushes stored recent and favorite lists to the clipboard page. */
    fun syncEntriesToView() {
        val view = viewProvider() ?: return
        val recent = store.recentEntries()
        val favorites = store.favoriteEntries()
        view.setClipboardEntries(
            recent = recent.map { it.text },
            favorites = favorites.map { it.text },
            recentTimestamps = recent.map { it.timestamp },
            favoriteTimestamps = favorites.map { it.timestamp },
        )
    }

    /**
     * Reads the current system clipboard and records any new copy. Invoked both
     * by the process-level clipboard listener (including while hidden) and on
     * input-view start to catch copies made while the IME process was not alive.
     */
    fun syncFromSystem(
        fromListener: Boolean = false,
        notifyIfCaptured: Boolean = fromListener,
    ) {
        if (closed) return
        if (!fromListener && !storeHydrated) {
            pendingInitialSync = true
            return
        }
        val clip = readClipboard()
        if (clip == null) {
            // Sensitive, non-text, oversized, or cleared clip replaced the system
            // clipboard; reset dedup state so re-copying an earlier text is captured,
            // and drop any stale pending quick-paste capsule.
            lastClipText = null
            lastClipTimestamp = 0L
            invalidatePendingCapsule()
            return
        }
        val alreadySeen = clip.text == lastClipText && (
            clip.timestamp == 0L ||
                clip.timestamp == lastClipTimestamp ||
                (!fromListener && lastClipTimestamp == TIMESTAMP_HYDRATED_UNKNOWN)
            )
        if (alreadySeen) {
            if (clip.timestamp != 0L && lastClipTimestamp == TIMESTAMP_HYDRATED_UNKNOWN) {
                lastClipTimestamp = clip.timestamp
            }
            return
        }
        lastClipText = clip.text
        lastClipTimestamp = clip.timestamp
        store.record(clip.text)
        if (capsuleState.onClipCaptured(
                text = clip.text,
                clipTimestampMs = clip.timestamp,
                fromListener = fromListener,
                enabled = isCapsuleEnabled(),
            ) && notifyIfCaptured
        ) {
            onNewClip(clip.text)
        }
        val view = viewProvider()
        if (isKeyboardShown() && view != null && view.isClipboardPageActive) {
            syncEntriesToView()
        }
    }

    /** Returns the latest unconsumed fresh clip eligible for the floating capsule. */
    fun pendingCapsuleText(): String? = capsuleState.pendingText(enabled = isCapsuleEnabled())

    /** Marks the active capsule clip consumed (tapped to paste or dismissed via `x`). */
    fun consumePendingCapsule() {
        capsuleState.consume()
    }

    /** Marks the active capsule clip consumed when the user pasted the exact same text from the clipboard page. */
    fun consumePendingCapsuleIfMatches(text: String) {
        if (capsuleState.consumeIfMatches(text)) {
            onCapsuleInvalidated()
        }
    }

    /** Clears any active/pending capsule immediately when the user turns Quick Paste off. */
    fun onCapsuleSettingChanged(enabled: Boolean) {
        if (!enabled) {
            invalidatePendingCapsule()
        }
    }

    private fun invalidatePendingCapsule() {
        if (capsuleState.invalidate()) {
            onCapsuleInvalidated()
        }
    }

    fun entriesSnapshot(): List<ClipboardEntry> = store.allEntries()

    /**
     * Clears every stored clipboard record (both recent and favorites) from the
     * app settings screen. Keeps [lastClipText] aligned with the current system
     * clipboard so the cleared text is not immediately re-imported on next focus.
     */
    fun clearAllAsync(onComplete: (Boolean) -> Unit) {
        ioExecutor.execute {
            val cleared = store.clearAll()
            UserDataManager.postMain {
                if (!closed) onClearedAllOnMain()
                onComplete(cleared)
            }
        }
    }

    /** Clears all stored clipboard records synchronously on a background thread. */
    fun clearAllSync(): Boolean = store.clearAll()

    /** Syncs in-memory clipboard state and view on the main thread after [clearAllSync]. */
    fun onClearedAllOnMain() {
        if (closed) return
        val current = readClipboard()
        lastClipText = current?.text
        lastClipTimestamp = current?.timestamp ?: 0L
        invalidatePendingCapsule()
        syncEntriesToView()
    }

    fun clearTab(tab: ClipboardTab) {
        val removed = when (tab) {
            ClipboardTab.RECENT -> store.clearRecent()
            ClipboardTab.FAVORITES -> store.clearFavorites()
        }
        if (removed > 0) {
            if (tab == ClipboardTab.RECENT) {
                invalidatePendingCapsule()
            }
            syncEntriesToView()
            showToast { KeyboardStrings.clipboardToastCleared(it) }
        }
    }

    fun deleteItem(tab: ClipboardTab, text: String) {
        val removed = when (tab) {
            ClipboardTab.RECENT -> store.deleteRecent(text)
            ClipboardTab.FAVORITES -> store.deleteFavorite(text)
        }
        if (removed) {
            if (tab == ClipboardTab.RECENT) {
                consumePendingCapsuleIfMatches(text)
            }
            syncEntriesToView()
            showToast { KeyboardStrings.clipboardToastDeleted(it) }
        }
    }

    fun removeFavorite(text: String) {
        if (store.deleteFavorite(text)) {
            syncEntriesToView()
            showToast { KeyboardStrings.clipboardToastRemovedFavorite(it) }
        }
    }

    fun addFavorite(text: String) {
        val result = store.addFavorite(text)
        if (result == FavoriteAddResult.ADDED) syncEntriesToView()
        when (result) {
            FavoriteAddResult.ADDED -> showToast { KeyboardStrings.clipboardToastFavorited(it) }
            FavoriteAddResult.ALREADY_EXISTS -> showToast { KeyboardStrings.clipboardToastAlreadyFavorited(it) }
            FavoriteAddResult.LIMIT_REACHED -> showToast {
                KeyboardStrings.clipboardToastFavoritesFull(it, ClipboardHistoryStore.MAX_FAVORITES)
            }
            FavoriteAddResult.IGNORED -> Unit
        }
    }

    private fun showToast(message: (chinese: Boolean) -> String) {
        val view = viewProvider() ?: return
        view.showToast(message(view.inputMode.isChinese))
    }

    fun moveFavorite(text: String, delta: Int) {
        if (store.moveFavorite(text, delta)) {
            syncEntriesToView()
        }
    }

    private fun readClipboard(): SystemClip? = runCatching {
        val manager = clipboardManager ?: return@runCatching null
        // Cheap pre-filter avoids pulling large non-text/sensitive ClipData over Binder.
        val peekDescription = manager.primaryClipDescription ?: return@runCatching null
        if (!isAllowedTextDescription(peekDescription)) return@runCatching null
        val clip = manager.primaryClip ?: return@runCatching null
        // Re-verify sensitivity, MIME type, and timestamp directly on the fetched
        // ClipData to close the TOCTOU window between the two Binder IPCs.
        val description = clip.description ?: return@runCatching null
        if (!isAllowedTextDescription(description)) return@runCatching null
        if (clip.itemCount == 0) return@runCatching null
        val item = clip.getItemAt(0)
        val text = item.text?.toString()
            ?: if (item.uri == null) item.coerceToText(context)?.toString() else null
        if (text.isNullOrBlank() || text.length > ClipboardHistoryStore.MAX_TEXT_LENGTH) {
            return@runCatching null
        }
        SystemClip(text = text, timestamp = description.timestamp)
    }.getOrNull()

    private fun isAllowedTextDescription(description: ClipDescription): Boolean {
        if (description.extras?.getBoolean(EXTRA_IS_SENSITIVE, false) == true) {
            return false
        }
        return description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
            description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
    }

    private companion object {
        // Matches ClipDescription.EXTRA_IS_SENSITIVE (API 33+) and the
        // de-facto convention used by password managers on API 28..32.
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
        /** Sentinel marking `lastClipText` hydrated from disk without a system clip timestamp. */
        const val TIMESTAMP_HYDRATED_UNKNOWN = -1L
    }
}
