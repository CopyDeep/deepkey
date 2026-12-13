package com.copydeep.deepkey.ime.prediction

import java.util.Locale

/**
 * Small greeting prior for messaging prefixes where high-frequency verbs or
 * pronouns still outrank greetings in general sentence corpora (e.g. "help"
 * over "hello" for "hel").
 */
internal object ConversationalPrior {

    private val weights: Map<String, Double> = mapOf(
        "hello" to 30.0,
        "hi" to 30.0,
        "hey" to 15.0,
        "thanks" to 8.0,
        "yeah" to 8.0,
        "bye" to 5.0,
    )

    fun multiplier(word: String): Double = weights[word.lowercase(Locale.ROOT)] ?: 1.0
}
