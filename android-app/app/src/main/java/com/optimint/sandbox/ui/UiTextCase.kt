package com.optimint.sandbox.ui

import java.util.Locale

/**
 * Enforces strict sentence case across Latin-script UI text:
 * lowercases all characters using Locale.ROOT, then uppercases only the first cased letter.
 * Leaves blank strings and non-cased scripts (Tamil, Devanagari, Telugu, Malayalam, Kannada) unchanged.
 */
fun String.toUiSentenceCase(): String {
    if (isBlank()) return this
    var firstCasedLetterIdx = -1
    for (i in indices) {
        val ch = this[i]
        if (Character.isUpperCase(ch) || Character.isLowerCase(ch) || Character.isTitleCase(ch)) {
            firstCasedLetterIdx = i
            break
        }
    }
    if (firstCasedLetterIdx < 0) return this
    val lowered = lowercase(Locale.ROOT)
    val chars = lowered.toCharArray()
    chars[firstCasedLetterIdx] = Character.toTitleCase(chars[firstCasedLetterIdx])
    return String(chars)
}
