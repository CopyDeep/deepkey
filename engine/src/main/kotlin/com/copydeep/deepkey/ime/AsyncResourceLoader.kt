package com.copydeep.deepkey.ime

import android.content.Context
import android.os.Handler
import android.util.Log
import java.util.concurrent.Executor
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
class AsyncResourceLoader<T : Any>(
    private val postMain: (Runnable) -> Unit,
    private val executor: () -> Executor,
    private val isActive: () -> Boolean,
    private val logTag: String,
    private val cacheResult: Boolean = false,
    private val shouldCache: (T) -> Boolean = { true },
    private val onDiscard: (T) -> Unit = {},
    private val onError: (String, Throwable) -> Unit = { tag, error ->
        Log.w(tag, "failed to load async resource", error)
    },
    private val load: () -> T,
) {
    constructor(
        context: Context,
        handler: Handler,
        executor: () -> Executor,
        isActive: () -> Boolean,
        logTag: String,
        cacheResult: Boolean = false,
        shouldCache: (T) -> Boolean = { true },
        onDiscard: (T) -> Unit = {},
        load: (Context) -> T,
    ) : this(
        postMain = handler::post,
        executor = executor,
        isActive = isActive,
        logTag = logTag,
        cacheResult = cacheResult,
        shouldCache = shouldCache,
        onDiscard = onDiscard,
        load = context.applicationContext.let { appContext ->
            { load(appContext) }
        },
    )

    private var loading = false
    private var cached: T? = null
    private val waiters = ArrayList<(T) -> Unit>()

    fun ensureLoaded(onReady: (T) -> Unit) {
        if (cacheResult) {
            cached?.let {
                onReady(it)
                return
            }
        }
        if (!isActive()) return
        waiters.add(onReady)
        if (loading) return
        loading = true
        try {
            executor().execute {
                var value: T? = null
                try {
                    if (isActive()) {
                        value = load()
                    }
                } catch (error: Throwable) {
                    onError(logTag, error)
                }
                val loaded = value
                if (loaded != null && !isActive()) {
                    onDiscard(loaded)
                    postMain(Runnable {
                        loading = false
                        waiters.clear()
                    })
                    return@execute
                }
                postMain(Runnable {
                    loading = false
                    val pending = waiters.toList()
                    waiters.clear()
                    if (loaded == null) return@Runnable
                    if (!isActive()) {
                        onDiscard(loaded)
                        return@Runnable
                    }
                    if (cacheResult && shouldCache(loaded)) {
                        cached = loaded
                    }
                    for (waiter in pending) {
                        if (!isActive()) break
                        waiter(loaded)
                    }
                })
            }
        } catch (_: RejectedExecutionException) {
            loading = false
            waiters.clear()
        }
    }
}
