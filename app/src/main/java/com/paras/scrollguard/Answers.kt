package com.paras.scrollguard

/** Understands a spoken answer to a question with buttons. */
object Answers {
    private val yes = Regex("^(yes|yeah|yep|yup|ya|sure|ok|okay|do it|go ahead|send|send it|call|correct|right|confirm|haan|ha|han|ji|haan ji|bhej do|kar do)( (please|pixie|send it|send|call|do it))*$")
    private val no = Regex("^(no|nope|nah|cancel|stop|don't|dont|do not|wait|nahi|nahin|mat karo|rehne do)\\b.*")

    /** The chosen button, or null if something else was said. Doubt never counts as a yes. */
    fun pick(said: String, options: List<Option>): Option? {
        val s = Hands.squash(said.replace("\u2019", "'").replace("'", ""))
        options.firstOrNull { Hands.squash(it.label) == s }?.let { return it }
        if (no.matches(s)) return options.firstOrNull { it.label == "Cancel" } ?: Option("Cancel") { Reply("Okay, I didn't.") }
        if (yes.matches(s)) return options.firstOrNull { it.yes }
        // Several people: a name that fits only one of them, or "the second one".
        listOf("first", "second", "third", "fourth", "fifth").indexOfFirst { it in s.split(' ') }.let { if (it >= 0 && options.none { o -> o.yes }) return options.getOrNull(it) }
        return options.filter { !it.yes && it.label != "Cancel" && s.length > 2 && s in Hands.squash(it.label) }.singleOrNull()
    }
}
