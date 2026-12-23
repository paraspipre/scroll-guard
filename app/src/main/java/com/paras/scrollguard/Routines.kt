package com.paras.scrollguard

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import org.json.JSONArray
import org.json.JSONObject

/** One press or one text, as it was shown to Pixie. */
class Shown(val app: String, val label: String, val id: String, val typed: String? = null) {
    fun line() = if (typed != null) "Type \"${typed.take(30)}\"" else "Tap ${label.ifEmpty { id }.take(40)}"
    fun json(): JSONObject = JSONObject().put("app", app).put("label", label).put("id", id).apply { if (typed != null) put("typed", typed) }

    companion object { fun from(o: JSONObject) = Shown(o.getString("app"), o.optString("label"), o.optString("id"), if (o.has("typed")) o.getString("typed") else null) }
}

class Routine(val name: String, val steps: List<Shown>)

/** Jobs that a person showed once. Kept on this phone only. */
object Routines {
    private const val KEY = "routines"

    fun all(context: Context): List<Routine> = runCatching {
        val a = JSONArray(Prefs(context).sp.getString(KEY, "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { r -> Routine(r.getString("name"), r.getJSONArray("steps").let { s -> (0 until s.length()).map { i -> Shown.from(s.getJSONObject(i)) } }) } }
    }.getOrDefault(emptyList())

    private fun store(context: Context, list: List<Routine>) {
        val a = JSONArray()
        list.forEach { r -> a.put(JSONObject().put("name", r.name).put("steps", JSONArray().apply { r.steps.forEach { put(it.json()) } })) }
        Prefs(context).sp.edit().putString(KEY, a.toString()).apply()
    }

    fun save(context: Context, routine: Routine) = store(context, all(context).filterNot { Hands.squash(it.name) == Hands.squash(routine.name) } + routine)
    fun forget(context: Context, name: String) = store(context, all(context).filterNot { it.name == name })

    /** "Do my Swiggy order", "run Swiggy order" or just the name. */
    fun match(said: String, routines: List<Routine>): Routine? {
        fun bare(s: String) = Hands.squash(s).replace(Regex("^(please )?(do|run|start|repeat|play|open)( the| my)? "), "").replace(Regex("^(my|the) "), "").replace(Regex(" (routine|again|now|please)$"), "").trim()
        val w = bare(said)
        return routines.firstOrNull { bare(it.name) == w }
    }
}

/** Notes what is pressed while a person shows a job. Passwords and payment apps are never noted. */
class Watcher(private val service: GuardService, val name: String) {
    private val steps = ArrayList<Shown>()
    val count: Int get() = steps.size
    var blocked: String? = null
        private set

    fun see(event: AccessibilityEvent) {
        val app = event.packageName?.toString().orEmpty()
        if (app.isEmpty() || app == service.packageName || app == "com.android.systemui") return
        if (Hands.isMoney(app)) { blocked = "I stopped before the payment app."; return }
        if (blocked != null || event.isPassword) return
        val node = event.source
        if (node?.isPassword == true) return
        val id = node?.viewIdResourceName.orEmpty().substringAfter("id/", "")
        val said = event.text.joinToString(" ").trim()
        val label = (said.ifEmpty { event.contentDescription?.toString().orEmpty() }.ifEmpty { node?.contentDescription?.toString().orEmpty() }).replace(Regex("\\s+"), " ").take(80)
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (label.isEmpty() && id.isEmpty()) return
                // A home screen icon only opens an app. The next press says which one.
                if (Regex("launcher|\\.home$").containsMatchIn(app)) return
                Hands.refuse(label)?.let { blocked = "I left out \"${label.take(30)}\" and stopped there."; return }
                steps += Shown(app, label, id)
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val text = node?.text?.toString() ?: said
                if (text.isBlank()) return
                // Every letter is an event. Only the finished text counts.
                val last = steps.lastOrNull()
                if (last?.typed != null && last.app == app && last.id == id) steps.removeAt(steps.size - 1)
                steps += Shown(app, "", id, text)
            }
        }
        Trace.log("watched ${steps.size}: ${steps.lastOrNull()?.line()}")
    }

    fun result() = Routine(name, steps.toList())

    companion object {
        const val EVENTS = AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        fun listen(info: AccessibilityServiceInfo) { info.packageNames = null; info.eventTypes = info.eventTypes or EVENTS }
        fun rest(info: AccessibilityServiceInfo) { info.eventTypes = info.eventTypes and EVENTS.inv() }
    }
}
