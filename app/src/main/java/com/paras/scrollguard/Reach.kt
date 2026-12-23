package com.paras.scrollguard

import android.content.Context
import android.content.Intent
import android.net.Uri

/** A request to use another app, understood from simple patterns so that nothing is guessed. */
sealed interface Reach {
    /** [guessed] if the model worked it out, so it is always checked first. [sure] if only a request can sound like this. [loose] if name and text still have to be told apart. */
    class Message(val name: String, val text: String, val sure: Boolean, val loose: Boolean = false, val guessed: Boolean = false) : Reach
    class Call(val name: String, val whatsApp: Boolean, val sure: Boolean, val guessed: Boolean = false) : Reach
    class Play(val what: String, val browser: String?) : Reach
    class Site(val what: String, val browser: String) : Reach
    class Screen(val say: String, val step: Step) : Reach
    /** Needs the model: reading, judging, filling in or replying on the screen that is open. */
    class Smart(val say: String, val work: Worker.() -> Unit) : Reach
    class Jobs(val role: String, val place: String, val site: String?, val count: Int) : Reach

    companion object {
        private const val WA = "whats ?app"
        private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

        /** Keeps capital letters, because the text of a message should stay as it was said. */
        private fun tidy(spoken: String) = spoken.trim().replace(Regex("\\s+"), " ").trimEnd('.', ' ')
            .replace(rx("^(hey |hi |ok |okay )?(${Regex.escape(Config.assistantName)}|pixi|pixy|picsy)\\b( ai\\b)?[, ]*"), "")
            .replace(rx("^(please|can you|could you|will you)\\s+(please\\s+)?"), "").replace(rx("\\s+(please|for me)$"), "").trim()

        fun parse(spoken: String): Reach? {
            var s = tidy(spoken)
            val opened = rx("^open (the )?$WA( app)?,? (and|then|and then) ").find(s)
            if (opened != null) s = s.substring(opened.range.last + 1)
            val onWhatsApp = opened != null || rx("\\b$WA\\b").containsMatchIn(s)
            return smart(s) ?: call(s, onWhatsApp) ?: message(s, onWhatsApp) ?: watch(s) ?: screen(s)
        }

        private fun smart(said: String): Reach? {
            rx("^(?:reply|answer|respond)(?: to)? (?:to )?(?:this|him|her|them|it|the message|that message)(?: chat| message| one)?(?:,? (?:saying|and say|say|with|that|telling (?:him|her|them)(?: that)?)?:? ?(.+))?$").find(said)?.let { m ->
                if (!Regex("^(questions?|form)").containsMatchIn(m.groupValues[1].lowercase())) { val wish = m.groupValues[1]; return Smart("Let me read the chat.") { reply(wish) } }
            }
            val s = said.lowercase().trimEnd('?')
            return when {
                rx("^(fill|fill in|fill out|complete|answer|do) (this|the|these|all|all the|all these) (form|questions?|application|details|fields)( out| in)?( for me)?$").matches(s) -> Smart("Let me fill it in.") { if (Me.facts(hands.service).isBlank()) needFacts() else if (fill()) hands.say("Filled in. Please check it.") else hands.say("I stopped. You can take over.") }
                rx("^(judge|check|rate) this( job| post| one)?( for me)?$|^(is|does|would) this (job |post |one )?(is |be )?(good|right|ok|fit|a (good )?(fit|match)|suit|suitable|match|worth it)( me| for me)?$|^should i (apply|take this|go for this)( for this| here| to this)?( job| one)?$").matches(s) -> Smart("Let me read it.") { tellVerdict() }
                rx("^apply (to|for|on)? ?(this|it|here)( job| one| post)?( for me)?$").matches(s) -> Smart("Let me read it first.") { applyToThis() }
                else -> jobs(said)
            }
        }

        private fun jobs(said: String): Reach? {
            var s = Commands.normalize(said)
            var site: String? = null
            for (name in Config.jobSites.keys) rx(" (?:on|from|using|through|via|with|in) (?:the )?$name(?: app)?\\b").find(s)?.let { site = name; s = s.removeRange(it.range).trim() }
            val m = rx("^(?:apply|find and apply|search and apply|look for and apply|start applying)(?: to| for| in)? (?:(?:the )?(?:next |first |top )?(\\d+) )?(?:some |all |any |a |an )?(.+?) (?:jobs?|roles?|positions?|openings?|post|posts)(?: (?:in|at|near|around) (.+?))?$").find(s) ?: return null
            return Jobs(m.groupValues[2].trim(), m.groupValues[3].trim(), site, m.groupValues[1].toIntOrNull() ?: 5)
        }

        private fun name(n: String) = n.trim().replace(rx("^(my friend |a person named |the person |person with name |contact )"), "").trim()
        private val nobody = rx("^(me|it|him|her|them|us|you|that|this|everyone|a .*|the .*)$")

        private fun message(said: String, wa: Boolean): Reach? {
            // The place can stand at the end or right after the verb.
            val s = said.replace(rx("\\s+(on|in|from|through|via|using) (the )?$WA( app)?$"), "").replace(rx("^(send|message|text|say|write)\\s+(on|in) $WA\\s+"), "$1 ")
            fun made(n: String, t: String, sure: Boolean): Reach? = name(n).takeIf { it.isNotEmpty() && !nobody.matches(it) }?.let { Message(it, t.trim().trim('"'), sure) }
            // Send a message to Rahul saying I'm late
            rx("^(?:send|write) (?:a |an )?(?:$WA )?(?:message|msg|text)? ?to (.+?) (?:saying|that says|and say|that|:) (.+)$").find(s)?.let { return made(it.groupValues[1], it.groupValues[2], true) }
            rx("^(?:message|text|msg|$WA) (.+?) (?:saying|that says|and say) (.+)$").find(s)?.let { return made(it.groupValues[1], it.groupValues[2], true) }
            // Open or start a chat, without a text
            rx("^(?:send|write) (?:a |an )?(?:$WA )?(?:message|msg|text) to (\\S+(?: \\S+){0,2})$").find(s)?.let { return made(it.groupValues[1], "", true) }
            rx("^(?:open|start) (?:the |a |my )?(?:$WA )?chat (?:of|with|for) (.+)$").find(s)?.let { return made(it.groupValues[1], "", true) }
            // Message hi to Pixel. The last "to" counts, so "going to office to Rahul" works.
            rx("^(?:message|msg|text|$WA) (.+) to (\\S+(?: \\S+){0,2})$").find(s)?.let { return made(it.groupValues[2], it.groupValues[1], true) }
            rx("^(?:send|say) (.+) to (\\S+(?: \\S+){0,2})$").find(s)?.let { return made(it.groupValues[2], it.groupValues[1].replace(rx("^(a |the )?(message|msg|text) "), ""), wa) }
            // Message Rahul I'm late
            rx("^(message|msg|text|$WA|tell) (?:to )?(.+)$").find(s)?.let { m ->
                val rest = name(m.groupValues[2])
                if (nobody.matches(rest) || rx("^(me|us|it)\\b").containsMatchIn(rest)) return null
                val words = rest.split(' ')
                return Message(words[0], words.drop(1).joinToString(" "), sure = !m.groupValues[1].equals("tell", true) || wa, loose = true)
            }
            return null
        }

        private fun call(s: String, wa: Boolean): Reach? {
            val m = rx("^(?:$WA |voice |make a |give a )?(?:call|phone|ring|dial)(?: up)?(?: to)? (.+)$").find(s) ?: return null
            val who = name(m.groupValues[1].replace(rx("\\s+(on|in|from|through|via|using) (the )?$WA( app)?$"), "").replace(rx("\\s+(now|right now|on phone)$"), ""))
            if (who.isEmpty() || nobody.matches(who) || who.split(' ').size > 4 || rx("^(it|me)\\b").containsMatchIn(who)) return null
            return Call(who, wa, sure = true)
        }

        private fun watch(said: String): Reach? {
            // "Not from the YouTube app" only underlines what was already said.
            val s = said.replace(rx(",? (and |but )?not (from|in|on|with|using) .*$"), "").trim()
            val names = Config.browserNames.keys.joinToString("|") { Regex.escape(it) }
            val place = "(?: (?:in|on|from|using|with) (?:the |my )?($names)(?: browser)?(?: app)?)?"
            rx("^open (?:the )?($names)(?: browser)?(?: app)?,? (?:and|then|and then) (.+)$").find(s)?.let { m ->
                val rest = m.groupValues[2]
                rx("^(?:play|watch) (.+?)(?: on youtube)?$").find(rest)?.let { return Play(it.groupValues[1], m.groupValues[1].lowercase()) }
                return Site(rest.replace(rx("^(open|go to|search for|search) "), ""), m.groupValues[1].lowercase())
            }
            rx("^open (?:the )?youtube(?: app)?$place (?:and|then|and then) (?:play|search for|search|open|watch) (.+)$").find(s)?.let { return Play(it.groupValues[2], it.groupValues[1].lowercase().ifEmpty { null }) }
            rx("^(?:play|watch|open|start)(?: the| a)?(?: video)?(?: of)? (.+?)(?: video)? (?:on|in|from) (?:the )?youtube(?: app)?$place$").find(s)?.let { return Play(it.groupValues[1], it.groupValues[2].lowercase().ifEmpty { null }) }
            rx("^(?:open|go to|start) (.+?) (?:in|on|from|using|with) (?:the |my )?($names)(?: browser)?(?: app)?$").find(s)?.let { return Site(it.groupValues[1], it.groupValues[2].lowercase()) }
            rx("^play (?:the |a )?(?:video (?:of )?|song )?(.{3,})$").find(s)?.let { if (!rx("^(with|along|it|that|this|some game|a game)\\b").containsMatchIn(it.groupValues[1])) return Play(it.groupValues[1], null) }
            return null
        }

        private fun screen(said: String): Reach? {
            val s = said.lowercase()
            val times = Commands.normalize(s).let { rx("(\\d+) times?").find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 1
            return when {
                rx("^skip (the |this |that |these )?(youtube )?(ads?|advertisements?|add)( (on|in) youtube| now)?$").matches(s) -> Screen("Skipping the ad.") { skipAd() }
                rx("^(?:(?:arre|yaar|please|ye|yeh|is|iss|this) )*(ad|add|ads|advertisement)( ko)? (hatao|hata|hata do|hatado|skip karo|skip kar do|skip kar|band karo|band kar do)( (yaar|please|na|do|bhai|jaldi))*$").matches(s) -> Screen("Skipping the ad.") { skipAd() }
                rx("^(scroll|swipe|go) (down|up)( a (bit|little))?( \\w+ times?)?$").matches(s) -> { val down = "down" in s; Screen("Scrolling.") { scroll(down, times) } }
                rx("^(explain|summari[sz]e|describe|read) (this|the|my) (screen|page|app|article|post|chat|message)( to me| for me)?$|^what (is|does) (on )?(this|the) (screen|page)( say| mean| about)?$|^(explain|summari[sz]e) this$|^what am i looking at$").matches(s) -> Screen("Let me look.") { explain() }
                rx("^next (reel|video|short|post|page)$").matches(s) -> Screen("Next.") { scroll(true, 1) }
                rx("^(previous|last) (reel|video|short|post|page)$").matches(s) -> Screen("Going back one.") { scroll(false, 1) }
                rx("^(go |press |tap )?back$").matches(s) -> Screen("Going back.") { back() }
                rx("^(go |press |tap |go to )?(the )?home( screen)?$").matches(s) -> Screen("Going home.") { home() }
                rx("^(open|show) (the |my )?recent apps$").matches(s) -> Screen("Here are your recent apps.") { recents() }
                rx("^(open|show) (the |my )?notifications?$").matches(s) -> Screen("Here are your notifications.") { notifications() }
                else -> {
                    rx("^(?:tap|click|press|select)(?: on)?(?: the)? (.+?)(?: button| icon| tab)?$").find(said)?.let { m -> val what = m.groupValues[1]; return Screen("Tapping $what.") { tap(what) } }
                    rx("^type (.+)$").find(said)?.let { m -> val what = m.groupValues[1]; return Screen("Typing.") { type(what) } }
                    null
                }
            }
        }
    }
}

/** Opens a page in one particular browser. */
class Browsing(private val context: Context) {
    fun open(say: String, link: String, browser: String): Reply {
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val app = Config.browserNames[browser].orEmpty().ifEmpty {
            // "Browser" means the usual one. Naming it keeps Android from opening the YouTube app instead.
            context.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE), 0)?.activityInfo?.packageName?.takeIf { it != "android" }.orEmpty()
        }
        if (app.isNotEmpty()) {
            if (context.packageManager.getLaunchIntentForPackage(app) == null) return Reply("${browser.replaceFirstChar { it.uppercase() }} isn't on this phone.")
            open.setPackage(app)
        }
        return Reply(say, open)
    }

    fun site(what: String, browser: String): Reply {
        val w = what.lowercase().trim().removePrefix("the ").removeSuffix(" website").removeSuffix(" site").replace(" dot ", ".")
        val address = Config.sites[w] ?: w.takeIf { Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+").matches(it) }
        if (address != null && Adult.address(address)) return Reply("You're not allowed to watch this.")
        return if (address != null) open("Opening $what in ${browser.replaceFirstChar { it.uppercase() }}.", "https://$address", browser)
        else open("Searching for $what.", "https://www.google.com/search?q=${Uri.encode(what)}", browser)
    }
}
