package com.paras.scrollguard

import java.net.URI

/** Decides from text and addresses whether something is adult content. Pictures are checked in [PictureCheck]. */
object Adult {
    private fun count(text: String, words: List<String>): Int =
        words.count { Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])").containsMatchIn(text) }

    /** A search or title. Looking for help, health or news about the subject stays allowed. */
    fun text(value: String): Boolean {
        val lower = value.lowercase().replace('#', ' ').replace('_', ' ')
        return count(lower, Config.adultList("words")) > 0 && count(lower, Config.adultList("safe_words")) == 0
    }

    /** An address as the browser shows it, with or without https and a path. */
    fun address(shown: String): Boolean {
        val clean = shown.trim().lowercase()
        if (clean.isEmpty() || ' ' in clean) return text(clean)
        val host = runCatching { URI(if ("://" in clean) clean else "https://$clean").host }.getOrNull()
            ?: clean.substringBefore('/').substringBefore('?')
        if ('.' !in host) return text(clean)
        if (Config.adultList("site_parts").any { it in host } || Config.adultList("site_endings").any { host.endsWith(it) }) return true
        // The rest of the address, such as a search for something.
        val rest = clean.substringAfter(host, "").replace(Regex("%20|[+/?&=._-]"), " ")
        return text(rest)
    }

    /** A web page. One mention can be innocent, so several separate ones are needed. */
    fun page(texts: List<String>): Boolean = texts.distinct().count { it.length < 300 && text(it) } >= 3
}
