package com.copydeep.deepkey.ime

import android.content.Context
import android.os.Handler
import android.util.Log
import com.copydeep.deepkey.ime.chinese.ChineseSchema
import com.copydeep.deepkey.ime.chinese.ComposingState
import com.copydeep.deepkey.ime.chinese.RimeAssets
import com.copydeep.deepkey.ime.chinese.RimeChineseEngine
import com.copydeep.deepkey.ime.chinese.RimeNative
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Owns the librime lifecycle on a dedicated single-thread executor: prebuilt
 * asset extraction, background startup, userdb reset, and ordered teardown.
 *
 * Isolating librime on its own executor keeps Chinese startup independent of
 * English lexicon parsing and emoji glyph probing, and serializes every
 * global [RimeNative.nativeStart] / [RimeNative.nativeStop] transition so a
 * stale startup can never tear down a newly started instance.
 */
internal class RimeController(
    context: Context,
    private val handler: Handler,
    private val appVersionName: () -> String,
    private val isActive: () -> Boolean,
    private val onAsyncStateUpdated: (ComposingState) -> Unit = {},
    private val onReady: (RimeChineseEngine) -> Unit,
    /** Displays an initialization error; returns true when shown so retries can notify once visible. */
    private val onError: (RimeAssets.Error) -> Boolean,
) {

    private val appContext = context.applicationContext
    private var executor: ExecutorService? = null

    var engine: RimeChineseEngine? = null
        private set

    private var preparing = false
    private var everPrepared = false
    private var errorShown = false
    private val generation = AtomicInteger(0)

    private fun requireExecutor(): ExecutorService {
        executor?.let { return it }
        return Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "rime-engine").apply { isDaemon = true }
        }.also { executor = it }
    }

    /** Extracts the prebuilt rime tree so the first Chinese switch is quick. */
    fun ensureAssets() {
        if (!isActive()) return
        RimeAssets.ensure(
            appContext,
            onReady = {},
            onError = { error -> Log.w(TAG, "prebuilt rime unavailable: $error") },
        )
    }

    /** Starts librime if it is not running and no start is in flight. */
    fun prepare(
        initialSchema: ChineseSchema = ChineseSchema.QWERTY,
        initialFuzzyPinyin: Boolean = true,
        initialPinyinCorrection: Boolean = true,
    ) {
        if (!isActive() || engine != null || preparing) return
        preparing = true
        everPrepared = true
        val token = generation.get()
        RimeChineseEngine.prepare(
            context = appContext,
            version = appVersionName(),
            executor = requireExecutor(),
            mainExecutor = handler::post,
            initialSchema = initialSchema,
            initialFuzzyPinyin = initialFuzzyPinyin,
            initialPinyinCorrection = initialPinyinCorrection,
            shouldContinue = { token == generation.get() && isActive() },
            onAsyncStateUpdated = { state ->
                if (token == generation.get() && isActive()) {
                    onAsyncStateUpdated(state)
                }
            },
            onReady = { ready ->
                handler.post {
                    if (token != generation.get()) {
                        // A newer generation already queued nativeStop(), which
                        // finalized the runtime owning this stale session. Mark
                        // it closed locally without risking a nativeDestroySession
                        // call against a recycled session handle after restart.
                        ready.markClosedLocally()
                        return@post
                    }
                    if (!isActive()) {
                        destroySessionAsync(ready)
                        return@post
                    }
                    preparing = false
                    errorShown = false
                    engine = ready
                    onReady(ready)
                }
            },
            onError = { error ->
                handler.post {
                    if (token != generation.get()) return@post
                    preparing = false
                    Log.w(TAG, "librime unavailable: $error")
                    if (isActive() && !errorShown && onError(error)) {
                        errorShown = true
                    }
                }
            },
        )
    }

    /**
     * Invalidates any in-flight [prepare] so a stale engine cannot be delivered
     * after the caller begins resetting or replacing Chinese state.
     */
    fun cancelPending() {
        generation.incrementAndGet()
        preparing = false
    }

    /**
     * Safely stops librime on the dedicated Rime executor before deleting
     * [userDbDir], preventing LevelDB lock races with any in-flight [prepare].
     * Restarts librime afterward when [restartAfter] is true.
     */
    fun resetUserDb(
        userDbDir: File,
        restartAfter: Boolean,
        restartSchema: ChineseSchema = ChineseSchema.QWERTY,
        restartFuzzyPinyin: Boolean = true,
        restartPinyinCorrection: Boolean = true,
        onComplete: (Boolean) -> Unit,
    ) {
        val token = generation.incrementAndGet()
        preparing = false
        val previous = engine
        engine = null
        previous?.markClosing()
        if (!everPrepared) {
            UserDataManager.runIo(
                task = { !userDbDir.exists() || userDbDir.deleteRecursively() },
                onComplete = { deleted ->
                    onComplete(deleted)
                    if (token == generation.get() && restartAfter && isActive()) {
                        prepare(restartSchema, restartFuzzyPinyin, restartPinyinCorrection)
                    }
                },
            )
            return
        }
        val activeExecutor = executor
        if (activeExecutor == null || activeExecutor.isShutdown) {
            UserDataManager.runIo(
                task = { !userDbDir.exists() || userDbDir.deleteRecursively() },
                onComplete = onComplete,
            )
            return
        }
        try {
            activeExecutor.execute {
                previous?.close()
                if (RimeNative.available) RimeNative.nativeStop()
                val deleted = !userDbDir.exists() || userDbDir.deleteRecursively()
                UserDataManager.postMain {
                    onComplete(deleted)
                    if (token == generation.get() && restartAfter && isActive()) {
                        prepare(restartSchema, restartFuzzyPinyin, restartPinyinCorrection)
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            // Executor was shut down concurrently by close(), which already
            // queued nativeStop() on the Rime thread. Never race on main thread.
            UserDataManager.postMain { onComplete(false) }
        }
    }

    fun clearError() {
        errorShown = false
    }

    /**
     * Schedules ordered teardown on the Rime executor without blocking the
     * main thread. Any in-flight [prepare] finishes before [nativeStop] runs.
     */
    fun close() {
        generation.incrementAndGet()
        val previous = engine
        engine = null
        preparing = false
        previous?.markClosing()
        val activeExecutor = executor ?: return
        try {
            activeExecutor.execute {
                previous?.close()
                if (everPrepared && RimeNative.available) RimeNative.nativeStop()
            }
        } catch (_: RejectedExecutionException) {
            previous?.close()
            if (everPrepared && RimeNative.available) RimeNative.nativeStop()
        } finally {
            activeExecutor.shutdown()
        }
    }

    private fun destroySessionAsync(stale: RimeChineseEngine) {
        stale.markClosing()
        val activeExecutor = executor
        if (activeExecutor == null) {
            stale.close()
            return
        }
        try {
            activeExecutor.execute { stale.close() }
        } catch (_: RejectedExecutionException) {
            stale.close()
        }
    }

    private companion object {
        const val TAG = "RimeController"
    }
}
