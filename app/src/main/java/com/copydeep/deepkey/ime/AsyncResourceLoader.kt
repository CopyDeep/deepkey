package com.copydeep.deepkey.ime

import android.content.Context
import android.os.Handler
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException

/**
 * Generic single-flight background resource loader used by [DeepKeyService]
 * for the English prediction lexicon and the Emoji catalog.
 *
 * Always captures [Context.getApplicationContext] so worker threads never pin
 * a service context, checks [isActive] on the worker thread before posting to
 * the main looper so teardown discards resources immediately even if queued
 * handler callbacks are dropped, and only caches results accepted by
 * [shouldCache] so transient load failures remain retryable.
 */
internal class AsyncResourceLoader<T : Any>(
    context: Context,
    private val handler: Handler,
    private val executor: () -> ExecutorService,
    private val isActive: () -> Boolean,
    private val logTag: String,
    private val cacheResult: Boolean = false,
    private val shouldCache: (T) -> Boolean = { true },
    private val onDiscard: (T) -> Unit = {},
    private val load: (Context) -> T,
) {

    private val appContext = context.applicationContext
    private var loading = false
    private var cached: T? = null

    fun ensureLoaded(onReady: (T) -> Unit) {
        if (cacheResult) {
            cached?.let {
                onReady(it)
                return
            }
        }
        if (!isActive() || loading) return
        loading = true
        try {
            executor().execute {
                var value: T? = null
                try {
                    if (isActive()) {
                        value = load(appContext)
                    }
                } catch (error: Throwable) {
                    Log.w(logTag, "failed to load async resource", error)
                }
                val loaded = value
                if (loaded != null && !isActive()) {
                    onDiscard(loaded)
                    handler.post { loading = false }
                    return@execute
                }
                handler.post {
                    loading = false
                    if (loaded == null) return@post
                    if (!isActive()) {
                        onDiscard(loaded)
                        return@post
                    }
                    if (cacheResult && shouldCache(loaded)) {
                        cached = loaded
                    }
                    onReady(loaded)
                }
            }
        } catch (_: RejectedExecutionException) {
            loading = false
        }
    }
}
