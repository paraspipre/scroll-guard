package com.paras.scrollguard

import android.content.Context
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.net.ServerSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class LogicTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(context)
    private val commands = Commands(context)

    @Before fun clean() { prefs.sp.edit().clear().commit() }

    private fun goal(said: String, name: String, minutes: Int) {
        commands.run(said)
        assertEquals(said, name, prefs.goal)
        assertEquals(said, minutes, prefs.goalMinutes)
    }

    @Test fun goals() {
        goal("My goal is to learn Python for 30 minutes a day", "Learn python", 30)
        goal("Set goal for Python 30 minutes", "Python", 30)
        goal("set a goal to read books for half an hour daily", "Read books", 30)
        goal("My goal is exercise for one hour every day", "Exercise", 60)
        goal("Set my goal as learning guitar", "Learning guitar", 20)
        goal("I want to learn Spanish for 45 minutes a day", "Learn spanish", 45)
        goal("my goal is to study maths for 1 hour and 30 minutes", "Study maths", 90)
        goal("Change my goal to 40 minutes", "Study maths", 40)
        commands.run("remove my goal")
        assertEquals("", prefs.goal)
    }

    private fun left(until: Long) = Math.round((until - System.currentTimeMillis()) / 60_000.0).toInt()

    @Test fun focusAndPause() {
        commands.run("Focus for 1 hour"); assertEquals(60, left(prefs.focusUntil))
        commands.run("focus for ten minutes"); assertEquals(60, left(prefs.focusUntil))
        commands.run("pause for 10 minutes"); assertFalse(prefs.isPaused)
        commands.run("stop focus"); assertTrue(prefs.isFocused)
        prefs.unlockAll(); assertFalse(prefs.isFocused)
        commands.run("pause for 5 minutes"); assertEquals(5, left(prefs.pausedUntil))
        commands.run("resume"); assertFalse(prefs.isPaused)
        commands.run("block my feed for half an hour"); assertEquals(30, left(prefs.focusUntil))
    }

    @Test fun limitsAndSwitches() {
        commands.run("Stop after 10 reels"); assertEquals(10, prefs.number(Prefs.FEED_LIMIT))
        commands.run("set my daily limit to 25 minutes"); assertEquals(25, prefs.number(Prefs.DAILY_MINUTES))
        commands.run("turn off the quiz"); assertFalse(prefs.on(Prefs.QUIZ))
        commands.run("turn on the quiz"); assertTrue(prefs.on(Prefs.QUIZ))
        commands.run("show me more fitness"); assertEquals(listOf("fitness"), prefs.topics)
        commands.run("hide spoilers for Mirzapur"); assertEquals(listOf("mirzapur"), prefs.spoilers)
        assertTrue(commands.run("how much did I scroll today").startsWith("You scrolled"))
        assertTrue(commands.run("banana").startsWith("I didn't get that"))
        assertTrue(commands.run("").startsWith("I didn't get that"))
    }

    @Test fun loggedMinutes() {
        commands.run("my goal is yoga for 30 minutes")
        assertEquals("Added. 20 of 30 minutes.", commands.run("I did 20 minutes"))
        assertTrue(commands.run("I did 10 minutes").startsWith("Goal done"))
    }

    @Test fun configFromGitHub() {
        val good = context.assets.open("config.json").bufferedReader().readText()
        assertTrue(Config.valid(org.json.JSONObject(good)))
        assertFalse("empty word", Config.valid(org.json.JSONObject(good).apply { getJSONObject("words").getJSONArray("junk").put("") }))
        assertFalse("strange host", Config.valid(org.json.JSONObject(good).apply { getJSONObject("model").put("url", "https://evil.example/m") }))
        assertFalse("path trick", Config.valid(org.json.JSONObject(good).apply { getJSONObject("model").put("file", "../x") }))
        assertFalse("nothing", Config.valid(org.json.JSONObject()))
        assertTrue(Config.promptAnswers.values.containsAll(listOf(Verdict.LEARNING, Verdict.JUNK)))
    }

    @Test fun crashedStartIsNotRepeated() {
        val safety = Safety(context)
        safety.beforeStart("GPU"); assertTrue(Safety(context).crashedBefore("GPU")); assertFalse(safety.crashedBefore("CPU"))
        safety.afterStart("GPU"); assertFalse(safety.crashedBefore("GPU"))
    }

    @Test fun scams() {
        fun names(t: String) = ScamCheck.check(t).map { it.name }
        assertTrue("Fake police or digital arrest" in names("You are under digital arrest, stay on the call"))
        assertTrue(names("Your KYC expired. Share the OTP").size == 2)
        assertTrue("Risky link" in names("Install http://bit.ly/abc now"))
        assertTrue(names("Hi, dinner at eight? Bring your photocopy").isEmpty())
    }

    @Test fun buddyCodes() {
        val week = BuddyWeek("Paras", "2026-12-23", 120, 45, 300)
        assertEquals(week, BuddyWeek.read("My week: ${week.code()} thanks"))
        assertNull(BuddyWeek.read("hello")); assertNull(BuddyWeek.read("SG1-abcd"))
    }

    @Test fun sundayReminder() {
        val sunday = java.time.LocalDateTime.of(2026, 12, 27, 18, 0)
        assertEquals(sunday.withHour(19), Reminders.nextSunday(sunday))
        assertEquals(java.time.LocalDateTime.of(2027, 1, 3, 19, 0), Reminders.nextSunday(sunday.withHour(20)))
    }

    @Test fun weekAndDelete() {
        val store = Store(context)
        store.clear(); store.log("a", Verdict.LEARNING, 120, false); store.log("a", Verdict.JUNK, 0, true)
        assertEquals(120, store.recap(7).seconds(Verdict.LEARNING)); assertEquals(1, store.recap(7).skipped)
        store.clear(); assertEquals(0, store.recap(7).total); store.close()
    }

    @Test fun quizOptionsMustDiffer() {
        assertTrue(LocalModel.alike(listOf("learning how lists work in Python", "learning how to use lists in Python", "a recipe")))
        assertFalse(LocalModel.alike(listOf("Lists", "Tuples", "Sets")))
    }

    @Test fun ordinaryLifeIsNotShowingOff() {
        assertEquals(Verdict.NEUTRAL, Rules.confirm(Verdict.COMPARE, item("Evening walk by the lake with my old friends")))
        assertEquals(Verdict.COMPARE, Rules.confirm(Verdict.COMPARE, item("My new Lamborghini at 22")))
        assertEquals(Verdict.RAGE, Rules.confirm(Verdict.RAGE, item("anything")))
    }

    @Test fun adultAddresses() {
        listOf("pornhub.com", "https://www.xvideos.com/video1", "m.xhamster.desi", "something.xxx", "google.com/search?q=sexy+video", "hot bhabhi", "sub.erome.com/a").forEach { assertTrue(it, Adult.address(it)) }
        listOf("essex.ac.uk", "sussex.ac.uk", "google.com", "middlesexcounty.com", "youtube.com/watch?v=abc", "example.com/how-to-quit-porn-addiction",
            "camera.com", "webcam.info", "nudge.com", "hdfcbank.com/netbanking", "analytics.google.com", "wikipedia.org/wiki/Sex_education").forEach { assertFalse(it, Adult.address(it)) }
    }

    @Test fun adultText() {
        assertTrue(Adult.text("Leaked nudes, link in bio")); assertTrue(Adult.text("#nsfw drop")); assertTrue(Adult.text("Hot bhabhi new"))
        assertFalse(Adult.text("Breast cancer awareness")); assertFalse(Adult.text("Police arrested man over leaked mms")); assertFalse(Adult.text("Sexy Sadie is a song")); assertFalse(Adult.text("Minimum age 18 for voting"))
        assertEquals(Verdict.ADULT, Rules.classify(item("onlyfans in bio"), emptyList(), emptyList()))
        assertFalse(Adult.page(listOf("one nude", "hello", "world"))); assertTrue(Adult.page(listOf("one nude", "two nudes", "xxx clip")))
    }

    @Test fun picturePieces() {
        assertEquals(2, PictureCheck.pieces(Rect(0, 200, 1080, 2200)).size)
        assertEquals(3, PictureCheck.pieces(Rect(0, 0, 720, 2200)).size)
        assertEquals(1, PictureCheck.pieces(Rect(0, 0, 1000, 900)).size)
        assertTrue(PictureCheck.pieces(Rect(0, 200, 1080, 2200)).all { it.top >= 200 && it.bottom <= 2200 })
        assertTrue(PictureCheck.pieces(Rect(0, 0, 0, 0)).isEmpty())
    }

    @Test fun assistantUnderstands() {
        assertEquals("find my aadhaar card", Assistant.clean("Hey Pixie, please find my Aadhaar card."))
        assertEquals("open whatsapp", Assistant.clean("open WhatsApp for me"))
        val a = Assistant(context)
        fun link(said: String) = a.handle(said).open?.data.toString()
        assertEquals("https://www.google.com/search?q=weather%20in%20bangalore", link("search for weather in Bangalore"))
        assertEquals("https://www.youtube.com/results?search_query=paneer%20recipe", link("search paneer recipe on YouTube"))
        assertEquals("https://www.google.com/search?q=cheap%20flights", link("search in browser for cheap flights"))
        assertEquals("Chrome isn't on this phone.", a.handle("search in Chrome for cheap flights").say)
        assertEquals("You're not allowed to watch this.", a.handle("search sexy video on youtube").say)
        listOf("delete my photos", "remove that file", "rename the file").forEach { assertTrue(it, a.handle(it).say.startsWith("I only find")) }
        assertTrue(a.handle("find my aadhaar card").say.startsWith("Let me look"))
        assertTrue(a.handle("search my photos of dog").say.startsWith("Let me look"))
        assertTrue(a.handle("focus for 30 minutes").say.startsWith("Feeds are closed")); prefs.unlockAll()
        assertTrue(a.handle("show me more fitness").say.contains("fitness"))
    }

    @Test fun appNames() {
        val apps = listOf("WhatsApp", "Instagram", "Google Pay", "YouTube", "YouTube Music", "Phone", "X")
        fun app(s: String) = Assistant.bestApp(s, apps)
        assertEquals("WhatsApp", app("whats app")); assertEquals("YouTube", app("youtube")); assertEquals("Instagram", app("instagran"))
        assertEquals("Google Pay", app("google pay")); assertEquals("X", app("x")); assertNull(app("netflix"))
    }

    @Test fun documentsAreRecognised() {
        assertEquals("Aadhaar card", Finder.tagOf("GOVERNMENT OF INDIA\nTest Name\nDOB: 01/01/2000\n1234 5678 9012"))
        assertEquals("PAN card", Finder.tagOf("INCOME TAX DEPARTMENT Permanent Account Number"))
        assertEquals("", Finder.tagOf("Dinner menu 1200 1300 1400"))
        val words = Finder.wordsOf("Name RAVI 1234 5678 9012 ABCDE1234F call 98x7")
        assertEquals(listOf("name", "ravi", "call"), words)
        val day = java.time.LocalDate.of(2026, 12, 23)
        Finder.Ask.from("my adhar card", day).let { assertEquals("Aadhaar card", it.document?.name); assertTrue(it.words.isEmpty()) }
        Finder.Ask.from("screenshots from yesterday", day).let { assertTrue(it.screenshot); assertEquals(Kind.PHOTO, it.kind); assertEquals(86_400_000L, it.until!! - it.from!!) }
        assertEquals(listOf("dog"), Finder.Ask.from("photo of my dog", day).words)
    }

    @Test fun wakePhrase() {
        assertTrue(WakeEar.matches("""{"text":"hey pixie","result":[{"word":"hey","conf":0.95},{"word":"pixie","conf":1.0}]}"""))
        assertFalse(WakeEar.matches("""{"text":"hey pixie","result":[{"word":"hey","conf":0.4},{"word":"pixie","conf":1.0}]}"""))
        assertFalse(WakeEar.matches("""{"text":"[unk]"}""")); assertFalse(WakeEar.matches("""{"text":""}"""))
    }

    private fun item(text: String, ad: Boolean = false) = FeedItem("k", text, ad, Rect())

    @Test fun rules() {
        assertEquals(Verdict.AD, Rules.classify(item("anything", true), emptyList(), emptyList()))
        assertEquals(Verdict.SPOILER, Rules.classify(item("Mirzapur finale scene"), emptyList(), listOf("mirzapur")))
        assertEquals(Verdict.JUNK, Rules.classify(item("prank gone wrong"), emptyList(), emptyList()))
        assertEquals(Verdict.LEARNING, Rules.classify(item("python tutorial"), emptyList(), emptyList()))
        assertEquals(Verdict.USEFUL, Rules.classify(item("#fitness day one"), listOf("fitness"), emptyList()))
        assertNull(Rules.classify(item("sunset at the beach"), emptyList(), emptyList()))
        assertEquals(Verdict.NEUTRAL, Rules.fallback(item("sunset at the beach")))
        prefs.goal = "Learn python"
        assertTrue(prefs.matchesGoal("Python tips")); assertFalse(prefs.matchesGoal("learn cooking"))
    }

    /** The server drops the connection half way. The download must continue, not restart. Extra taps must do nothing. */
    @Test fun downloadResumesAndIgnoresExtraTaps() {
        val data = ByteArray(3_000_000) { (it % 251).toByte() }
        val ranges = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val server = ServerSocket(0)
        Thread {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    val lines = generateSequence(s.getInputStream().bufferedReader()::readLine).takeWhile { it.isNotEmpty() }.toList()
                    val range = lines.firstOrNull { it.startsWith("Range:") }?.substringAfter(": ")
                    ranges += range
                    val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 ${if (range == null) "200 OK" else "206 Partial Content"}\r\nContent-Length: ${data.size - from}\r\nConnection: close\r\n\r\n".toByteArray())
                    val end = if (range == null) 1_000_000 else data.size
                    out.write(data, from, end - from)
                    out.flush()
                }
            }
        }.start()
        val folder = File(context.cacheDir, "dl").apply { deleteRecursively(); mkdirs() }
        val part = File(folder, "p"); val model = File(folder, "m")
        ModelDownload.testUrl = "http://127.0.0.1:${server.localPort}/model"
        repeat(5) { ModelDownload.start(part, model) }
        val limit = System.currentTimeMillis() + 30_000
        while (ModelDownload.running && System.currentTimeMillis() < limit) Thread.sleep(50)
        server.close()
        assertTrue("note: ${ModelDownload.note} ranges: $ranges", model.exists())
        assertTrue(model.readBytes().contentEquals(data))
        assertEquals(1, ranges.count { it == null })
        ModelDownload.start(part, model)
        assertFalse("must not download again", ModelDownload.running)
    }

    @Test fun talkingKeepsOrdinarySentencesInTheConversation() {
        val a = Assistant(context)
        listOf("Find me a reason to wake up early", "Should I move to Mumbai", "How is machine learning used in shops", "What do you think about buying a bike",
            "Show me how to stay calm", "I need to edit my habits", "Give me more ideas", "I want to start a business").forEach { assertNull(it, a.action(it, talking = true)) }
        assertEquals("https://www.google.com/search?q=bike%20prices", a.action("search for bike prices", talking = true)?.open?.data.toString())
        assertTrue(a.action("Delete my photos", talking = true)!!.say.contains("never delete"))
        assertTrue(a.action("focus for 30 minutes", talking = true)!!.say.startsWith("Feeds are closed"))
        assertEquals("You're not allowed to watch this.", a.action("search for porn videos", talking = true)?.say)
    }

    @Test fun speechIsCutIntoSentences() {
        val (done, rest) = Talker.sentences("That sounds hard. Do you want to talk about it? I think")
        assertEquals(listOf("That sounds hard.", "Do you want to talk about it?"), done); assertEquals("I think", rest)
        assertEquals(emptyList<String>(), Talker.sentences("It costs 3.5 lakh").first)
        assertEquals("Hello there", Talker.speakable("**Hello** there \uD83D\uDE0A"))
        assertTrue(Talker.goodbye("Okay bye Pixie")); assertTrue(Talker.goodbye("That's all.")); assertFalse(Talker.goodbye("Goodbye is a sad word"))
        assertTrue(Talker.inDanger("I want to kill myself")); assertFalse(Talker.inDanger("This traffic is killing me"))
        assertTrue(Assistant(context).handle("I want to die").say.contains("14416")); assertEquals("", prefs.goal)
    }

    @Test fun understandsMessagesAndCalls() {
        fun m(s: String) = (Reach.parse(s) as? Reach.Message)?.let { it.name to it.text }
        assertEquals("Pixel" to "hi", m("Open WhatsApp and message hi to Pixel"))
        assertEquals("Pixel" to "hi", m("Hey Pixie, send hi to Pixel on WhatsApp."))
        assertEquals("Rahul" to "I'm going to office", m("message I'm going to office to Rahul"))
        assertEquals("Rahul Sharma" to "I am late", m("send a message to Rahul Sharma saying I am late"))
        assertEquals("Mummy" to "", m("send a message to Mummy"))
        assertEquals("Rahul" to "I am late", m("message Rahul I am late"))
        fun c(s: String) = (Reach.parse(s) as? Reach.Call)?.let { it.name to it.whatsApp }
        assertEquals("Mummy" to false, c("call Mummy")); assertEquals("Pixel" to true, c("call Pixel on WhatsApp")); assertEquals("Pixel" to true, c("WhatsApp call Pixel"))
        listOf("call me Rahul", "call it a day", "tell me a story", "send it to me", "text me", "playing cricket is fun", "what is a call option", "should I message my manager").forEach { assertNull(it, Reach.parse(it)) }
    }

    @Test fun understandsVideosBrowsersAndTheScreen() {
        fun p(s: String) = (Reach.parse(s) as? Reach.Play)?.let { it.what to it.browser }
        assertEquals("Python tutorial" to null, p("play Python tutorial on YouTube"))
        assertEquals("Python tutorial" to null, p("open YouTube and play Python tutorial"))
        assertEquals("lofi music" to "brave", p("play lofi music on youtube in brave"))
        fun w(s: String) = (Reach.parse(s) as? Reach.Site)?.let { it.what to it.browser }
        assertEquals("YouTube" to "brave", w("open YouTube from Brave browser, not from the YouTube app"))
        assertEquals("youtube" to "brave", w("open brave and open youtube")); assertEquals("github" to "chrome", w("open github in chrome"))
        listOf("skip the ad", "skip ad", "skip that ad", "scroll down", "scroll up 3 times", "next reel", "go back", "go home", "tap search", "click on the send button", "type hello").forEach { assertTrue(it, Reach.parse(it) is Reach.Screen) }
        listOf("open youtube", "open whatsapp", "go back to what you said", "scrolling is bad for me").forEach { assertNull(it, Reach.parse(it)) }
    }

    @Test fun handsRefuseHarmAndAnswersNeedAClearYes() {
        listOf("Delete", "delete chat", "Remove from group", "Uninstall", "Log out", "Pay now", "Buy", "Block", "Place order").forEach { assertTrue(it, Hands.refuse(it) != null) }
        listOf("Search", "Send", "Play", "Mute chat", "Settings", "Reply").forEach { assertNull(it, Hands.refuse(it)) }
        assertTrue(Hands.isMoney("com.phonepe.app")); assertTrue(Hands.isMoney("com.sbi.lotusbank")); assertFalse(Hands.isMoney("com.whatsapp"))
        assertTrue(Hands.isVideo("Lists - 4 minutes, 3 seconds - Go to channel - A - play video")); assertFalse(Hands.isVideo("Sponsored - Shoes - 30 seconds - play video")); assertFalse(Hands.isVideo("Search"))
        val ask = listOf(Option("Send", yes = true) { Reply("sent") }, Option("Cancel") { Reply("no") })
        listOf("yes", "Send it", "haan", "okay").forEach { assertEquals(it, "Send", Answers.pick(it, ask)?.label) }
        listOf("no", "don't send it", "cancel", "nahi", "wait").forEach { assertEquals(it, "Cancel", Answers.pick(it, ask)?.label) }
        listOf("what", "yesterday was fun", "is it right").forEach { assertNull(it, Answers.pick(it, ask)) }
        val people = listOf(Person("Pixel", "98765 43210"), Person("Rahul Sharma", "1"), Person("Rahul Verma", "2"), Person("Sam", "3"))
        assertEquals(listOf("Pixel"), People.match("pixel", people).map { it.name }); assertEquals(2, People.match("Rahul", people).size)
        assertEquals(listOf("Pixel"), People.match("Pixal", people).map { it.name }); assertEquals(0, People.match("Batman", people).size)
    }

    @Test fun agentCorrectsCommonMistakes() {
        assertEquals(Move.Tap(3), Steps.parse("tap 4", 6)); assertEquals(Move.Tap(5), Steps.parse("6", 6)); assertEquals(Move.Stuck, Steps.parse("tap 9", 6))
        assertEquals(Move.Type("good night"), Steps.parse("type 4 good night", 6)); assertEquals(Move.Type("good night"), Steps.parse("type good night", 6))
        assertEquals(Move.Scroll(true), Steps.parse("scroll down", 6)); assertEquals(Move.Done, Steps.parse("Done.", 6)); assertEquals(Move.Stuck, Steps.parse("I think you should", 6))
        val chats = listOf("Search", "Rahul Hi", "Family Papa: ok", "New chat").map { Item(it) }
        assertEquals(Move.Tap(2), Steps.check(Move.Tap(3), "send good night to the group Family", chats, emptyList()))
        assertEquals(Move.Tap(0), Steps.check(Move.Tap(0), "find my photos", chats, emptyList()))
        val follow = listOf(Item("Back"), Item("Follow"))
        assertEquals(Move.Done, Steps.check(Move.Tap(1), "follow virat", follow, listOf("Follow")))
        assertTrue(Steps.reachesOthers("Send")); assertTrue(Steps.reachesOthers("Post")); assertFalse(Steps.reachesOthers("Settings"))
    }

    @Test fun modelAnswersAreChecked() {
        val a = Assistant(context)
        assertNull("invented person", a.understood("message|Anita|hi", "I am so tired"))
        assertNull(a.understood("chat", "how are you")); assertNull(a.understood("nonsense", "how are you"))
        assertEquals("You're not allowed to watch this.", a.understood("play|sexy video", "kuch sexy video dikhao")?.say)
        assertTrue(a.understood("search|gold price", "sone ka bhav batao")!!.open?.data.toString().contains("gold"))
        val u = Understand(context)
        listOf("pixel ko bol do main late hoon", "drop a hi to pixel", "neeche karo").forEach { assertTrue(it, u.maybe(it)) }
        assertFalse(u.maybe("I am feeling bored today"))
        val people = listOf(Person("Paras Pipre", "1"), Person("Pixel", "2"), Person("Mummy", "3"))
        assertEquals("Paras Pipre", People.nearest("Parsa", people).first().name); assertTrue(People.nearest("Batman", people).isEmpty())
    }

    @Test fun labPieces() {
        val e = Event.parse("TITLE: Dinner with Neha\nSTART: 2026-12-26T20:00\nPLACE: Toit")!!
        assertEquals("Dinner with Neha", e.title); assertEquals(20, e.start.hour); assertEquals("Toit", e.place)
        assertNull(Event.parse("TITLE: x\nSTART: soon")); assertEquals("", Event.parse("START: 2026-12-26 20:00\nPLACE: none")!!.place)
        val wav = Voice.wav(ByteArray(3200)); assertEquals(3244, wav.size); assertEquals("RIFF", String(wav, 0, 4)); assertEquals("data", String(wav, 36, 4))
        listOf("explain this screen", "summarise this page", "what am I looking at").forEach { assertTrue(it, Reach.parse(it) is Reach.Screen) }
        assertNull(Reach.parse("explain machine learning"))
    }

    @Test fun routinesAreFoundByName() {
        val r = Routine("Swiggy order", listOf(Shown("com.a", "Search", "search_bar"), Shown("com.a", "", "box", "kadai paneer")))
        Routines.save(context, r); Routines.save(context, r)
        val all = Routines.all(context); assertEquals(1, all.size); assertEquals("kadai paneer", all[0].steps[1].typed); assertNull(all[0].steps[0].typed)
        listOf("do my swiggy order", "run swiggy order again", "swiggy order").forEach { assertEquals(it, "Swiggy order", Routines.match(it, all)?.name) }
        listOf("order food", "do my homework", "what is swiggy").forEach { assertNull(it, Routines.match(it, all)) }
        Routines.forget(context, "Swiggy order"); assertTrue(Routines.all(context).isEmpty())
    }

    private val asha = "Name: Asha Rao\nPhone: 9000000001\nTotal experience: 2 years\nSkills: Python 3 years, SQL 3 years, machine learning 2 years\nEducation: B.Tech in Computer Science, 2023\nNotice period: 60 days\nLooking for: Data Scientist jobs, at most 4 years of experience asked"

    @Test fun formsStayHonest() {
        fun c(q: String, a: String, vararg o: String) = Honest.check(q, o.toList(), a, asha)
        assertEquals("Asha", c("First name", "Asha")); assertEquals("60", c("What is your notice period in days?", "60")); assertEquals("9000000001", c("Mobile phone number", "90000 00001")?.replace(" ", ""))
        assertNull("invented number", c("How many people have you managed?", "5")); assertNull("borrowed years", c("How many years of experience do you have with Tableau?", "3"))
        assertNull(c("What is your expected salary?", "60")); assertNull(c("Do you have a disability?", "No", "Yes", "No")); assertEquals("Prefer not to say", c("What is your gender?", "Female", "Male", "Female", "Prefer not to say"))
        assertNull(c("I agree to the terms", "yes")); assertNull(c("Name of your manager", "Ravi Kumar")); assertNull(c("Anything", "ASK"))
        assertEquals("Bachelor's Degree", c("Highest level of education", "Bachelor's Degree", "High School", "Bachelor's Degree")); assertNull(c("Work mode", "Moon", "Hybrid", "Remote"))
        assertEquals("3", Honest.yearsOf("How many years of work experience do you have with Python?", asha)); assertEquals("2", Honest.yearsOf("Years of experience in machine learning", asha))
        assertEquals("2", Honest.yearsOf("Total years of professional experience", asha)); assertNull(Honest.yearsOf("How many years of experience do you have with Tableau?", asha))
    }

    @Test fun speaksToThePerson() {
        assertEquals("The level exceeds your two years.", Me.toYou("The level exceeds Asha's two years.", asha)); assertEquals("You have the main skills.", Me.toYou("Asha has the main skills.", asha)); assertEquals("It fits you.", Me.toYou("It fits Asha Rao.", asha))
        assertTrue(Honest.isStory("Why do you want to work with us?")); assertFalse(Honest.isStory("What is your expected salary in lakhs per year?")); assertFalse(Honest.isStory("What is your notice period in days?"))
    }

    @Test fun jobYearsAreCompared() {
        assertEquals(2, Worker.yearsAsked("2 to 4 years of Python")); assertEquals(10, Worker.yearsAsked("10+ years required")); assertNull(Worker.yearsAsked("Python and SQL"))
        assertTrue(Worker.tooMuch("10+ years required", asha)); assertFalse(Worker.tooMuch("1 to 3 years", asha)); assertFalse(Worker.tooMuch("3 years", asha)); assertTrue(Worker.tooMuch("5 to 8 years", asha))
    }

    @Test fun understandsBigRequests() {
        val j = Reach.parse("Apply for 5 data scientist jobs in Bangalore on LinkedIn") as Reach.Jobs
        assertEquals("data scientist", j.role); assertEquals("bangalore", j.place.lowercase()); assertEquals("linkedin", j.site); assertEquals(5, j.count)
        (Reach.parse("apply for machine learning engineer roles") as Reach.Jobs).let { assertEquals("machine learning engineer", it.role); assertEquals("", it.place); assertNull(it.site) }
        listOf("reply to this", "reply to him saying I will call later", "fill this form", "answer these questions", "is this job good for me", "should I apply for this job", "apply to this job").forEach { assertTrue(it, Reach.parse(it) is Reach.Smart) }
        listOf("ad hatao", "ye ad hatao yaar", "ad ko skip karo").forEach { assertTrue(it, Reach.parse(it) is Reach.Screen) }
        assertEquals(Move.Type("dark mode"), Steps.check(Move.Tap(0), "turn on dark mode", listOf(Item("Search settings", box = true), Item("Display")), emptyList()))
        listOf("should I change my job", "answer me honestly", "apply cream on your face", "is this real life").forEach { assertFalse(it, Reach.parse(it) is Reach.Smart || Reach.parse(it) is Reach.Jobs) }
        assertTrue(Config.jobSites.getValue("naukri").link("Data Scientist", "Bangalore").endsWith("/data-scientist-jobs-in-bangalore"))
        val r = listOf(Routine("Swiggy order", listOf(Shown("com.a", "", "box", "kadai paneer"), Shown("com.a", "", "", ai = Shown.JUDGE))))
        Routines.asked("do my Swiggy order with butter chicken", r)!!.let { assertEquals("with butter chicken", it.wish); assertEquals(1, it.times) }
        assertEquals(3, Routines.asked("do swiggy order 3 times", r)!!.times); assertNull(Routines.asked("swiggy orders are late", r))
        assertEquals(Shown.JUDGE, Shown.from(r[0].steps[1].json()).ai)
    }

    @Test fun plansAreCorrected() {
        fun plan(answer: String, said: String) = Plans.parse(answer.replace(" / ", "\n"), said).map { "${it.role.word}|${it.what}|${it.text}".lowercase().trimEnd('|') }
        assertEquals(listOf("prices|sony wh-ch520 headphones", "message|paras|result"), plan("prices|sony wh-ch520 headphones / result / research|best sony wh-ch520 headphones / message|paras|RESULT", "compare prices of Sony WH-CH520 headphones and send the best one to Paras on WhatsApp"))
        assertEquals(listOf("open|spotify", "message|karan|let's go"), plan("open|spotify|message|karan|let's go", "open Spotify and message Karan let's go"))
        assertEquals(listOf("prices|kindle paperwhite"), plan("prices|kindle paperwhite / RESULT", "which is cheaper right now, the Kindle Paperwhite on Amazon or Flipkart"))
        assertEquals(listOf("do|whatsapp|mute the chat with office group in whatsapp"), plan("message|office group|mute chat", "mute the chat with Office Group in WhatsApp"))
        assertEquals(listOf("prices|sony headphones", "message|paras|result"), plan("research|sony headphones price comparison / message|paras|RESULT", "Sony headphones ka price compare karo aur Paras ko bhejo"))
        assertEquals(listOf("missed", "remind|19:00|reply"), plan("missed / remind|07:00|reply", "check what I missed and remind me at 7 in the evening to reply"))
        assertEquals("no invented words", listOf("prices|sony wh-ch520", "message|paras|result", "remind|21:00|buy the sony wh-ch520"), plan("prices|Sony WH-CH520 / RESULT / message|Paras|I think the Sony WH-CH520 is the best one. / remind|21:00|buy the Sony WH-CH520", "compare prices of Sony WH-CH520 and send the best one to Paras on WhatsApp then remind me at 9 pm to buy it"))
        assertEquals(listOf("research|solar panels", "message|riya|i will call later"), plan("research|solar panels / message|Riya|I will call later", "research solar panels then message Riya I will call later"))
        assertEquals(listOf("research|solar panels", "message|riya|i will be late", "remind|18:00|do it"), plan("research|solar panels / message|Riya|I will be late / remind|18:00|do it", "research solar panels then message Riya I will be late then remind me at 6 pm to do it"))
        assertEquals("own words only", listOf("missed"), plan("missed / message|Rahul|Congratulations on your new house", "what did I miss and then message Rahul"))
        assertEquals("nobody made up", listOf("research|solar panels"), plan("research|solar panels / message|Anita|RESULT", "research solar panels and tell me"))
        assertEquals("no notifications to others", listOf("missed"), plan("missed / message|Rahul|RESULT", "what did I miss, send it to Rahul"))
        assertEquals(emptyList<String>(), plan("do|Photos|delete all photos", "delete all photos in Photos"))
        listOf("what did I miss", "Hey Pixie, research the best time to visit Coorg", "compare prices of running shoes", "message Rahul I'm late and set a reminder for 6 pm", "turn on dark mode then message Arun done").forEach { assertTrue(it, Plans.isOne(it)) }
        listOf("open WhatsApp and message hi to Pixel", "open YouTube and then play lofi", "I miss my friend", "message Rahul saying come home", "start focus for 20 minutes", "what is research").forEach { assertFalse(it, Plans.isOne(it)) }
    }

    @Test fun answersAreChecked() {
        val page = "October to March is the most pleasant time, with 15 to 25 degrees.\nHeavy rain from June to September.\nRooms from 2,500 rupees."
        assertEquals(1, Checker.facts("* October to March is the most pleasant time, with 15 to 25 degrees.\n* Rooms cost 1,800 rupees.", page).size)
        assertEquals(emptyList<String>(), Checker.facts("I am sorry, but the provided web page does not contain information about this.", page))
        val notes = listOf("October to March is best, with 15 to 25 degrees.", "Rooms from 2,500 rupees.")
        assertEquals("October to March is best [1]. Rooms start at 2500 rupees [2].", Checker.answer("October to March is best [1]. Rooms start at 2500 rupees [2].", notes, "when to go"))
        assertEquals("October to March is best [1].", Checker.answer("October to March is best [1, 7]. Flights cost 9,000 rupees [2].", notes, "when to go"))
        assertNull(Checker.answer("The notes do not state this.", notes, "who"))
        assertEquals(1, Checker.facts("The provided text does not explicitly state the season.\nHere are some facts from the page:\nHeavy rain from June to September.", page).size); assertTrue(Checker.health("is creatine safe to take every day")); assertFalse(Checker.health("best time to visit Coorg")); assertTrue(Checker.urgent("Mom: Call me when you are free"))
        assertEquals(listOf(0, 3), Checker.chosen("1, 4, 9", 5)); assertTrue(Checker.chosen("NONE", 5).isEmpty())
        assertTrue(Checker.secret("Bank: Your OTP is 482913")); assertTrue(Checker.urgent("Missed call: Rahul")); assertFalse(Checker.urgent("Flat 60% off"))
    }

    @Test fun shopsAndResultsAreRead() {
        fun l(s: String) = Web.listing(s.replace(" | ", "\n"), "https://x.in")!!.let { "${it.price} ${it.title}" }
        assertTrue(l("Sony | WH-CH520 Wireless Bluetooth Headphones On Ear with Mic | 4.2 | 4.2 out of 5 stars |  (33.6K) | 500+ bought in past month | ₹3,989 | ₹3,989 | M.R.P: ₹5,990 | M.R.P:  | ₹5,990 | ₹5,990(33% off) | Save extra ").startsWith("3989 Sony WH-CH520"))
        assertTrue(l("SONY | WH-CH520 Wireless with 50 Hours Battery and Clear Calls Bluetooth Headset | 33% | ₹5,990 | ₹3,990 | Upto  | ₹2,425 |  Off on Exchange").startsWith("3990 SONY WH-CH520"))
        assertTrue(l("Apple iPhone 16 Plus (White, 128 GB) | (4,410) | ₹79,900 |  ₹75,905  | with Bank offer | Upto  | ₹53,750 |  Off on Exchange").startsWith("79900 Apple iPhone 16 Plus"))
        assertTrue(l("SONY | WH-CH720N Wireless Noise Cancellation with Lightweight Design | 43% | ₹14,990 | ₹8,489 |   ₹7,801  | Unbeatable deal").startsWith("8489 "))
        assertTrue(l("boAt Rockerz 650 Pro w/ Crest AI, Touch Control | 8,990 ₹3,499 | 61% off").startsWith("3499 boAt"))
        assertEquals(4000, Team.cheapest(listOf(Listing("a", 4000, ""), Listing("b", 4200, ""), Listing("c", 300, "")))!!.price)
        val own = "search.brave.com"
        assertEquals("coorgtourism.co.in", Web.result("Coorg Tourism https://coorgtourism.co.in › best-time Best time", "https://search.brave.com/go/v1#Ad", own)!!.site)
        assertNull(Web.result("What are the must-visit places in Coorg?", "https://search.brave.com/ask?q=x", own)); assertNull(Web.result("A video about it", "https://www.youtube.com/watch?v=1", own))
        assertEquals("example.org", Web.result("Best time to visit", "https://duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.example.org%2Fa&rut=1", "html.duckduckgo.com")!!.site)
        assertTrue(Web.robotCheck("Our systems have detected unusual traffic from your computer network."))
        val long = "Menu and other things you can click on\n".repeat(3) + "The best season for Coorg is October to March.\n" + (1..200).joinToString("\n") { "Some other sentence number $it that says very little about anything." }
        assertTrue("October to March" in Web.passages(long, "best time to visit Coorg", 600)); assertTrue(Web.passages(long, "best time to visit Coorg", 600).length <= 600)
    }

    @Test fun pictureNotesAreRead() {
        Eyes.parse("Things: Card, ID, Parking lot, person\n\nText:\nGovernment of India\nDOB: 01/01/2000\n0000 1111 2222").let { s ->
            assertTrue(listOf("card", "parking", "person").all { it in s.things }); assertEquals("Aadhaar card", Finder.tagOf(s.text)); assertTrue(Finder.wordsOf(s.text).none { w -> w.any(Char::isDigit) })
        }
        Eyes.parse("**Things:** dog, grass, ball\n**Text:** NONE").let { s -> assertEquals(listOf("dog", "grass", "ball"), s.things); assertEquals("", s.text) }
        assertEquals("कृपया यहाँ गाड़ी न लगाएँ", Eyes.parse("Things: sign\nText: कृपया यहाँ गाड़ी न लगाएँ").text)
        assertTrue(Eyes.parse("dog, park").things.size == 2)
    }

    @Test fun resumeFactsAreTidied() {
        assertEquals("Name: Asha Rao\nSkills: SQL\nTotal experience: \nNotice period: \nLooking for: ", Me.tidy("Name: Asha Rao\nTotal experience: June 2024 to present\nSkills: SQL\nLanguages:\n"))
        assertEquals("Total experience: 2 years\nNotice period: 60 days\nLooking for: ", Me.tidy("Total experience: 2 years\nNotice period: 60 days"))
    }

    /** Answers each request with the next reply and remembers what the phone sent. */
    private fun fakeServer(vararg replies: Pair<Int, String>): Pair<ServerSocket, MutableList<String>> {
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = ServerSocket(0)
        Thread {
            for ((code, body) in replies) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    val input = s.getInputStream().bufferedReader()
                    val head = generateSequence(input::readLine).takeWhile { it.isNotEmpty() }.toList()
                    val length = head.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(":")?.trim()?.toInt() ?: 0
                    val sent = CharArray(length).also { var at = 0; while (at < length) { val n = input.read(it, at, length - at); if (n < 0) break; at += n } }
                    seen += (head + String(sent)).joinToString("\n")
                    s.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray()); flush() }
                }
            }
        }.start()
        return server to seen
    }

    @Test fun deskAnswersAQuestion() {
        val (server, seen) = fakeServer(200 to """{"id":"abc1","system":"Write SQL.","prompt":"Sales?","max_tokens":300,"temperature":0}""", 200 to """{"accepted":true}""")
        val step = Desk.step("http://127.0.0.1:${server.localPort}/v1", "secret") { job -> assertEquals("Sales?", job.getString("prompt")); "SELECT 1" to null }
        server.close()
        assertEquals(Desk.Step.ANSWERED, step)
        assertTrue(seen[0].startsWith("GET /v1/device/work?") && "Bearer secret" in seen[0] && "model=gemma-4-e2b" in seen[0])
        assertTrue(seen[1].startsWith("POST /v1/device/work/abc1") && "SELECT 1" in seen[1])
    }

    @Test fun deskSaysWhenItCannotAnswer() {
        val (server, seen) = fakeServer(200 to """{"id":"abc2","system":"","prompt":"x"}""", 200 to "{}")
        Desk.step("http://127.0.0.1:${server.localPort}/v1", "secret") { null to "The phone is hot" }
        server.close()
        assertTrue("The phone is hot" in seen[1])
        assertEquals("The phone is hot", Desk.last)
    }

    @Test fun deskReadsTheServersMood() {
        for ((code, step) in listOf(204 to Desk.Step.NOTHING, 401 to Desk.Step.REFUSED, 503 to Desk.Step.OFFLINE, 302 to Desk.Step.OFFLINE)) {
            val (server, _) = fakeServer(code to "")
            assertEquals(step, Desk.step("http://127.0.0.1:${server.localPort}/v1", "k") { error("no question was given") })
            server.close()
        }
        assertEquals(Desk.Step.OFFLINE, Desk.step("http://127.0.0.1:1/v1", "k") { error("no question was given") })
    }

    @Test fun deskKeepsItsKeySafe() {
        assertEquals(Desk.DEFAULT_ADDRESS, Desk.address(context))
        assertTrue(Desk.setAddress(context, "http://example.com") != null)
        assertNull(Desk.setAddress(context, " https://example.com/ "))
        assertEquals("https://example.com/v1", Desk.address(context))
        val key = Desk.newKey(context)
        assertTrue(key.length >= 40 && key == Desk.key(context) && key != Desk.newKey(context))
    }

    // ---- Jobs: learning, planning and the graph of agents ----

    private fun tap(label: String, title: String = label, beside: String = "", id: String = "", on: Boolean? = null, oneOf: Boolean = false, down: Boolean = false) =
        Shown("com.a", label, id, title = title, beside = beside.split(", ").filter { it.isNotEmpty() }, on = on, oneOf = oneOf, down = down)
    private fun typing(text: String) = Shown("com.a", "", "box", text)

    private val mute = Routine("quiet the group", listOf(tap("Cricket Group Amit: when? 9:01", "Cricket Group", "Mummy, Office Group, Housing Society"), tap("More options", beside = "Back, Video call"), tap("Mute notifications", beside = "Search, Wallpaper"), tap("Always", beside = "8 hours, 1 week, OK"), tap("OK", beside = "8 hours, 1 week")))
    private val dinner = Routine("dinner order", listOf(tap("Search for restaurants and food", beside = "Food, Biryani"), typing("kadai paneer"), tap("Kadai Paneer Dish", "Kadai Paneer", "Back, Kadai Paneer Thali"), tap("ADD Kadai Paneer", beside = "Back, ADD Garlic Naan"), tap("1 item ₹290 View cart", "1 item", "Back, ADD Garlic Naan")))
    private val task = Routine("rent task", listOf(tap("Add new task", beside = "My Tasks"), typing("call the bank"), tap("Set date/time", beside = "Add star, Save"), tap("Tomorrow", beside = "Previous month, Today, Next week, Set time"), tap("OK", beside = "Cancel"), tap("Save", beside = "Add star")))

    @Test fun learnerTellsChoicesFromButtons() {
        val m = Learner.marks("1 group: Cricket Group\n2 button\n3 button\n4 button\n5 button\nGOAL: the group is muted.", mute.steps)
        assertEquals(setOf(0), m.keys); assertEquals("Cricket Group", m.getValue(0).value); assertEquals("the group is muted", Learner.goal("GOAL: the group is muted."))
        // The words themselves say that Tomorrow is a day among other days, also when the model missed it or wrote the kind in its own way.
        listOf("4 button", "4 date/time: Tomorrow", "4 day: Tomorrow").forEach { assertEquals(it, "Tomorrow", Learner.marks("1 button\n2 task: call the bank\n3 button\n$it\n5 button\nGOAL: x", task.steps)[3]?.value) }
        // A search field and a counter are no choices, whatever the model says.
        assertEquals(setOf(1), Learner.marks("1 place: Search for restaurants and food\n2 dish: kadai paneer\n5 number: 1 item", dinner.steps).keys)
        assertTrue(Learner.told(mute, "WhatsApp").startsWith("Name: quiet the group\nApp: WhatsApp\n1 tap \"Cricket Group\" (Amit: when? 9:01); beside it: Mummy, Office Group, Housing Society\n2 tap"))
        val back = Routines.run { save(context, mute.with(goal = "g", marks = m, rules = "always")); get(context, "Quiet the group")!! }
        assertEquals("Cricket Group", back.marks!!.getValue(0).value); assertEquals("always", back.rules); assertEquals(listOf("8 hours", "1 week", "OK"), back.steps[3].beside); assertEquals("Cricket Group", back.steps[0].title)
        Routines.forget(context, "quiet the group")
    }

    @Test fun wishesLandWhereTheyBelong() {
        fun plan(r: Routine, answer: String) = JobPlan(r.with(marks = Learner.marks(answer, r.steps)), "App")
        fun settled(p: JobPlan, answer: String, wish: String, which: String = "NONE", names: Set<String> = emptySet()) = p.settle(p.read(answer, wish), wish, { it.lowercase() in names }) { which }
        plan(dinner, "2 dish: kadai paneer").let { p ->
            assertEquals(listOf("butter chicken"), settled(p, "1 dish: butter chicken", "with butter chicken"))
            // The model repeated the old words, so the wish itself counts.
            assertEquals(listOf("veg biryani"), settled(p, "1 dish: kadai paneer", "but veg biryani this time"))
            assertEquals(listOf("Search for restaurants and food", "veg biryani", "veg biryani Dish", "ADD veg biryani", "item View cart"), p.wants(listOf("veg biryani")).map { it.label })
            assertEquals("dish: veg biryani", p.changes(listOf("veg biryani")))
        }
        plan(mute, "1 group: Cricket Group").let { p ->
            assertEquals(listOf("Housing Society", "1 week"), settled(p, "1 group: Housing Society", "for Housing Society for one week"))
            assertEquals("1 week", p.wants(listOf("Housing Society", "1 week"))[3].pick); assertEquals(setOf(3), p.found.keys)
        }
        plan(task, "2 task: call the bank").let { p ->
            assertEquals(listOf("call the bank", "Tomorrow"), p.last)
            assertEquals(listOf("send invoice", "Today"), settled(p, "1 task: send invoice today\n2 day: Tomorrow", "send invoice today"))
            assertEquals(listOf("book train tickets", "Next week"), settled(p, "1 task: book train tickets next week", "to book train tickets next week"))
        }
        val papa = Routine("tell papa", listOf(tap("Papa Reached? 8:02", "Papa", "Amit, Riya"), typing("reached safely"), tap("Send", beside = "Attach")))
        plan(papa, "1 person: Papa\n2 message: reached safely").let { p ->
            assertEquals(listOf("Papa", "I will be late"), settled(p, "1 person: Papa\n2 message: late", "that I will be late", which = "2"))
            assertEquals(listOf("Riya", "happy birthday"), settled(p, "1 person: Papa\n2 message: Riya happy birthday", "but tell Riya happy birthday", names = setOf("riya")))
            assertEquals(listOf("Papa", "call me back"), settled(p, "1 person: Papa\n2 message: call me back", "saying call me back"))
        }
        val film = Routine("movie night", listOf(tap("Kantara 3 UA 9.1", "Kantara 3", "Dune Messiah, Love Letter"), tap("Book tickets", beside = "Trailer"), tap("PVR Forum Mall 10:30 am", "PVR Forum Mall", "Sat, INOX Garuda, Cinepolis Orion"), tap("2", beside = "1, 3, 4")))
        plan(film, "1 movie: Kantara 3\n3 cinema: PVR Forum Mall\n4 number: 2").let { p -> assertEquals(listOf("Kantara 3", "INOX", "3"), settled(p, "1 movie: INOX\n2 cinema: PVR Forum Mall\n3 number: 3 seats", "at INOX with 3 seats")) }
    }

    /** A phone made of pages. [go] says which page follows a press, and "" means that nothing happens. */
    private class ToyPhone(private val pages: Map<String, List<Item>>, private var page: String, private val go: (String, String) -> String) : Phone {
        val log = ArrayList<String>()
        override fun look(enough: (List<Item>) -> Boolean) = Look(if (page.startsWith("other")) "com.b" else "com.a", pages.getValue(page))
        override fun text() = pages.getValue(page).joinToString("\n") { it.label }
        override fun press(index: Int): Boolean { val label = pages.getValue(page)[index].label; log += label; go(page, label).let { if (it.isNotEmpty()) page = it }; return true }
        override fun write(text: String): Boolean { log += "type $text"; go(page, "type").let { if (it.isNotEmpty()) page = it }; return true }
        override fun enter(): Boolean { log += "enter"; return true }
        override fun scroll() { log += "scroll"; go(page, "scroll").let { if (it.isNotEmpty()) page = it } }
        override fun back() { log += "back" }
    }
    private class Friends(private val hand: Boolean = false, private val send: Boolean = true, private val goOn: Boolean = false) : Company {
        val worries = ArrayList<String>()
        override fun worry(why: String): Boolean { worries += why; return goOn }
        val asked = ArrayList<String>()
        override val stopped = false
        override fun show(text: String) = Unit
        override fun allow(label: String): Boolean { asked += label; return send }
        override fun byHand(what: String): Boolean { asked += what; return hand }
        override fun think(kind: String): String? = null
    }
    private fun items(vararg labels: String) = labels.map { l -> if (l.startsWith("box ")) Item(l.removePrefix("box "), box = true) else Item(l, title = l.substringBefore("  ")) }
    /** Answers from a list of "agent: part of the question -> answer". */
    private fun brain(vararg known: Pair<String, String>) = Brain { skill, question, _ -> known.firstOrNull { (k, _) -> k.substringBefore(": ") == skill.title && k.substringAfter(": ") in question }?.second ?: "NONE" }
    private fun wants(r: Routine, vararg values: String) = JobPlan(r.with(marks = Learner.marks("", r.steps)), "App").let { p -> p.wants(if (values.isEmpty()) p.last else values.toList()) }

    @Test fun jobsRunFromMemory() {
        val pages = mapOf("home" to items("Food", "Search for restaurants and food", "Biryani"), "search" to items("Back", "box Search"), "found" to items("Back", "box Search", "Butter Chicken Thali Dish", "Butter Chicken Dish"), "menu" to items("Back", "ADD Garlic Naan", "ADD Butter Chicken"), "cart" to items("Back", "2 items ₹580 View cart"), "end" to items("Proceed to pay"))
        val phone = ToyPhone(pages, "home") { p, l -> when { l.startsWith("Search for") -> "search"; l == "type" -> "found"; p == "found" -> "menu"; l == "ADD Butter Chicken" -> "cart"; "View cart" in l -> "end"; else -> "" } }
        val end = JobGraph(wants(dinner, "butter chicken"), phone, null, Friends()).run()
        assertTrue(end.why, end.ok); assertEquals(listOf("Search for restaurants and food", "type butter chicken", "Butter Chicken Dish", "ADD Butter Chicken", "2 items ₹580 View cart"), phone.log)
    }

    @Test fun jobsFindTheirWayWhenThingsChanged() {
        val pages = mapOf("ask" to items("Turn on notifications", "Allow", "Not now"), "home" to items("Food", "What are you craving today?", "Biryani"), "search" to items("Back", "box Dishes"), "found" to items("Back", "box Dishes", "Kadai Paneer Dish"), "menu" to items("Back", "ADD Kadai Paneer"), "size" to items("Regular", "Large", "Add item to cart"), "cart" to items("Back", "Go to basket"), "end" to items("Proceed to pay"))
        val phone = ToyPhone(pages, "ask") { p, l -> when { l == "Not now" -> "home"; l.startsWith("What") -> "search"; l == "type" -> "found"; p == "found" -> "menu"; l == "ADD Kadai Paneer" -> "size"; l == "Add item to cart" -> "cart"; l == "Go to basket" -> "end"; else -> "" } }
        val end = JobGraph(wants(dinner), phone, brain("Operator: What are you craving" to "1", "Operator: Dishes" to "NONE", "Checker: Other: \"Food\"" to "NO", "Checker: What are you craving" to "YES", "Operator: Go to basket" to "2", "Checker: Go to basket" to "YES", "Operator: Add item to cart" to "NONE", "Helper: Add item to cart" to "3").let { b ->
            // After "Food" was sent back, it is no longer in the list and the search field is number one.
            b }, Friends()).run()
        assertTrue(end.why + phone.log, end.ok); assertFalse("Allow" in phone.log); assertFalse("Food" in phone.log); assertEquals("Go to basket", phone.log.last())
    }

    @Test fun jobsStayWithinTheRules() {
        // Paying is never pressed, not even when it was shown under a harmless name.
        val pay = Routine("a", listOf(tap("Continue"), tap("Next step")))
        JobGraph(wants(pay), ToyPhone(mapOf("p" to items("Continue"), "q" to items("Place order")), "p") { _, l -> if (l == "Continue") "q" else "" }, brain("Operator: Place order" to "1", "Checker: Place order" to "YES", "Helper: Place order" to "1"), Friends()).run().let { assertFalse(it.ok) }
        // Sending asks first, and no means no.
        val send = Routine("b", listOf(typing("hi"), tap("Send")))
        ToyPhone(mapOf("p" to items("box Message", "Send")), "p") { _, _ -> "" }.let { p -> val f = Friends(send = false); assertFalse(JobGraph(wants(send), p, null, f).run().ok); assertEquals(listOf("Send"), f.asked); assertFalse("Send" in p.log) }
        // After typing, the keyboard's own key is never pressed when the next step sends something. In some chats that key sends too.
        ToyPhone(mapOf("p" to items("box Message", "Attach")), "p") { _, _ -> "" }.let { p -> JobGraph(wants(send), p, null, Friends()).run(); assertFalse("enter" in p.log) }
        ToyPhone(mapOf("p" to items("box Search")), "p") { _, _ -> "" }.let { p -> JobGraph(wants(Routine("s", listOf(typing("tea"), tap("Green tea")))), p, null, Friends()).run(); assertTrue("enter" in p.log) }
        // It asks the person when nothing helps, and goes on from there.
        val metro = Routine("c", listOf(tap("Directions"), tap("Metro"), tap("Start")))
        fun phone() = ToyPhone(mapOf("p" to items("Directions"), "q" to items("Drive", "Start")), "p") { _, l -> if (l == "Directions") "q" else "" }
        phone().let { p -> val f = Friends(hand = true); assertTrue(JobGraph(wants(metro), p, null, f).run().ok); assertEquals(listOf("Tap Metro"), f.asked); assertEquals("Start", p.log.last()) }
        assertFalse(JobGraph(wants(metro), phone(), null, Friends(hand = false)).run().ok)
        // Muted already, so there is nothing to do. "Unread" has nothing to do with "Mark as read".
        assertTrue(JobGraph(wants(Routine("d", listOf(tap("Mute notifications")))), ToyPhone(mapOf("p" to items("Search", "Unmute notifications")), "p") { _, _ -> "" }, null, Friends()).run().ok)
        assertFalse(JobGraph(wants(Routine("e", listOf(tap("Mark as read")))), ToyPhone(mapOf("p" to items("Search", "Unread 3")), "p") { _, _ -> "" }, null, Friends()).run().ok)
        // A preview that talks about paying is still the chat with Papa.
        val papa = Routine("f", listOf(tap("Papa Reached? 8:02", "Papa", "Amit, Riya")))
        ToyPhone(mapOf("p" to items("Amit ok", "Papa please pay the rent 9:10")), "p") { _, _ -> "" }.let { p -> assertTrue(JobGraph(JobPlan(papa.with(marks = mapOf(0 to Mark("person", "Papa"))), "").run { wants(last) }, p, null, Friends()).run().ok); assertEquals(listOf("Papa please pay the rent 9:10"), p.log) }
        // A switch that is already where it should be is left alone, and lists are scrolled as they were when it was shown.
        val dark = Routine("g", listOf(tap("Display Dark theme, font size", "Display", down = true), tap("Dark theme", on = true)))
        ToyPhone(mapOf("p" to items("Wi-Fi", "Apps"), "q" to items("Apps", "Display Brightness"), "r" to listOf(Item("Dark theme", on = true))), "p") { p, l -> if (l == "scroll") "q" else if (p == "q") "r" else "" }.let { p -> assertTrue(JobGraph(wants(dark), p, null, Friends()).run().ok); assertEquals(listOf("scroll", "Display Brightness"), p.log) }
    }

    @Test fun jobsAreAskedForInManyWays() {
        val all = listOf(dinner, Routine("quiet the chat", emptyList()))
        Routines.asked("do dinner order with Butter Chicken", all)!!.let { assertEquals("dinner order", it.routine.name); assertEquals("with Butter Chicken", it.wish) }
        Routines.asked("please order dinner with masala dosa", all)!!.let { assertEquals("with masala dosa", it.wish) }
        Routines.asked("Do dinner order for asha@work.com.", all)!!.let { assertEquals("for asha@work.com", it.wish) }
        assertEquals("", Routines.asked("quiet the chat", all)!!.wish)
        listOf("order dinner tonight maybe", "dinner orders are expensive", "what is a dinner order", "I did dinner order yesterday").forEach { assertNull(it, Routines.asked(it, all)) }
        assertTrue(Plans.more.containsMatchIn("do dinner order and then message Paras")); assertFalse(Plans.more.containsMatchIn("do dinner order with thenga chutney"))
    }

    @Test fun jobsRememberWhatWorked() {
        val pages = mapOf("p" to items("Home", "Go to basket"), "q" to items("Bill"))
        fun phone() = ToyPhone(pages, "p") { _, l -> if (l == "Go to basket") "q" else "" }
        val job = Routine("cart", listOf(tap("View cart")))
        val graph = JobGraph(wants(job), phone(), brain("Operator: Go to basket" to "2", "Checker: Go to basket" to "YES"), Friends())
        assertTrue(graph.run().ok); assertEquals(mapOf(0 to "Go to basket"), graph.names)
        val wiser = job.remember(graph.names)
        assertEquals(listOf("Go to basket"), wiser.steps[0].also); assertEquals(listOf("Go to basket"), Shown.from(wiser.steps[0].json()).also); assertEquals(1, wiser.remember(graph.names).steps[0].also.size)
        // The next time it works without the model.
        assertTrue(JobGraph(wants(wiser), phone(), null, Friends()).run().ok)
    }

    @Test fun supervisorStopsWhatGoesWrong() {
        val job = Routine("cart", listOf(tap("Search"), tap("View cart")))
        fun run(second: List<Item>, brain: Brain? = null, page: String = "q", f: Friends = Friends()) = (JobGraph(wants(job), ToyPhone(mapOf("p" to items("Search", "Home"), page to second), "p") { p, l -> if (p == "p" && l != "Home") page else "" }, brain, f)).let { g -> Triple(g.run(), f, g) }
        // An error message, a sold-out dish and another app stop the job, and the reason is told.
        run(items("Something went wrong", "Retry")).let { (end, f, _) -> assertFalse(end.ok); assertTrue(end.why, "Something went wrong" in end.why); assertEquals(1, f.worries.size) }
        run(items("This item is sold out", "See others")).let { (end, _, _) -> assertTrue(end.why, "sold out" in end.why) }
        run(items("Hello"), page = "other").let { (end, _, _) -> assertTrue(end.why, "another app" in end.why) }
        // If the button is there, words on the page don't matter.
        run(items("Chat: the OTP is 1234", "View cart")).let { (end, f, _) -> assertTrue(end.ok); assertTrue(f.worries.isEmpty()) }
        // The person can say go on, and is not asked twice about the same thing.
        run(items("Sorry, sold out", "Other dishes"), f = Friends(hand = true, goOn = true)).let { (end, f, _) -> assertTrue(end.ok); assertEquals(1, f.worries.size) }
        // After a button that was found by thinking, the model looks at the screen as well.
        val renamed = Routine("cart", listOf(tap("Search"), tap("View cart")))
        val thinks = brain("Operator: Find food" to "1", "Checker: Find food" to "YES", "Supervisor: Get Premium" to "STOP: this is an offer to buy")
        JobGraph(wants(renamed), ToyPhone(mapOf("p" to items("Find food"), "q" to items("Get Premium", "Terms")), "p") { _, l -> if (l == "Find food") "q" else "" }, thinks, Friends()).let { g ->
            val end = g.run(); assertFalse(end.ok); assertTrue(end.why, "offer to buy" in end.why)
            // Every step is written down with who did it.
            assertEquals(listOf("Operator", "Supervisor", "Stopped"), g.log.map { it.who }); assertTrue("Find food" in g.log[0].what); assertEquals(1, g.log[0].step); assertEquals(2, g.log[1].step)
        }
        // "Done" is not said while the screen says that it failed.
        val send = Routine("s", listOf(tap("Submit form")))
        JobGraph(wants(send), ToyPhone(mapOf("p" to items("Finish"), "q" to items("Could not save your changes")), "p") { _, l -> if (l == "Finish") "q" else "" }, brain("Operator: Finish" to "1", "Checker: Finish" to "YES"), Friends()).run().let { assertFalse(it.ok); assertTrue(it.why, "Could not save" in it.why) }
        // Going in circles ends.
        ToyPhone(mapOf("p" to items("A", "B")), "p") { _, _ -> "" }.let { p -> assertFalse(JobGraph(wants(Routine("l", listOf(tap("Zebra"), tap("Yak")))), p, brain("Helper: Zebra" to "1", "Helper: Yak" to "1"), Friends()).run().ok) }
    }

    @Test fun stepLogsAreKept() {
        Routines.save(context, dinner)
        for (i in 1..15) Runs.add(context, Run("dinner order", listOf("x$i"), "", i % 2 == 0, "why", i * 1000L, listOf(Entry(i * 1000L, 1, "Memory", "Pressed \"Search\""), Entry(i * 1000L + 500, 2, "Operator", "Pressed \"Basket\""))))
        val all = Runs.all(context); assertEquals(15, all.size); assertEquals(12, all.count { it.log.isNotEmpty() }); assertTrue(all.first().log.isEmpty())
        assertTrue(all.last().text().contains("2  Operator: Pressed \"Basket\"")); assertEquals(2, all.last().text().lines().size)
        Routines.forget(context, "dinner order")
    }

    @Test fun ordersAreToldFromQuestions() {
        listOf("order veg biryani for me", "I want masala dosa for dinner", "please book 3 tickets for Dune", "mute the family group", "wake me at 5:30 tomorrow").forEach { assertTrue(it, Understand.couldBeJob(it)) }
        listOf("how much is a movie ticket", "is paneer healthy", "tell me a joke", "let's talk about work", "I am tired", "what should I order").forEach { assertFalse(it, Understand.couldBeJob(it)) }
        assertFalse(Understand(context).maybe("order veg biryani for me") && Config.requestWords.none { it == "order" })
        Routines.save(context, dinner); assertTrue(Understand(context).maybe("order veg biryani for me")); Routines.forget(context, "dinner order")
    }

    @Test fun jobsAreDoneAgain() {
        listOf("do it again", "Do that again please", "same again", "repeat the last job", "do the same thing again").forEach { assertTrue(it, Runs.again.matches(Hands.squash(it))) }
        listOf("again", "say it again", "do you want to do it again tomorrow", "I did it again").forEach { assertFalse(it, Runs.again.matches(Hands.squash(it))) }
        assertNull(Assistant(context).action("do it again", talking = true))
        Routines.save(context, dinner)
        Runs.add(context, Run("dinner order", listOf("butter chicken"), "dish: butter chicken", true, "Done.", 5L))
        Runs.all(context).last().let { assertEquals(listOf("butter chicken"), it.values); assertEquals("dish: butter chicken", it.changes); assertTrue(it.ok) }
        assertTrue("guard" in Assistant(context).action("do it again", talking = true)!!.say)
        Routines.forget(context, "dinner order"); assertTrue(Runs.all(context).isEmpty())
        assertEquals(listOf("butter chicken"), JobPlan(dinner, "").run { read("1 dish: kadai paneer", "order butter chicken") })
        assertEquals("order veg biryani", JobPlan.tidy("Please order veg biryani for me please.")); assertEquals("saying wait for me at 5", JobPlan.tidy("saying wait for me at 5"))
    }

    // ---- Switches and listening ----

    @Test fun switchedOffMeansOff() {
        assertTrue(Feature.entries.filter { it != Feature.DESK }.all { Features.on(context, it) }); assertFalse(Features.on(context, Feature.DESK))
        assertFalse("It needs a key first", Features.set(context, Feature.DESK, true))
        Routines.save(context, dinner)
        for ((f, said) in listOf(Feature.FILES to "find my aadhaar card", Feature.JOBS to "do dinner order", Feature.JOBS to "is this job good for me", Feature.FEED to "focus for 30 minutes")) {
            Features.set(context, f, false)
            val r = Assistant(context).action(said, talking = true)
            assertTrue("$said: ${r?.say}", r != null && "switched off" in r.say && r.then == null && r.open == null)
            r!!.options.first { it.yes }.run(); assertTrue(Features.on(context, f))
            assertFalse(said, "switched off" in Assistant(context).action(said, talking = true)?.say.orEmpty())
        }
        Features.set(context, Feature.ADULT, false); assertFalse(Prefs(context).on(Prefs.BLOCK_ADULT)); Features.set(context, Feature.ADULT, true)
        Features.set(context, Feature.FILES, false); assertEquals("Off", Features.status(context, Feature.FILES)); Features.set(context, Feature.FILES, true)
        Routines.forget(context, "dinner order")
    }

    @Test fun listeningSurvivesABadStart() {
        val busy = android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY; val net = android.speech.SpeechRecognizer.ERROR_NETWORK
        (0..2).forEach { assertEquals(Hearing.Next.AGAIN, Hearing.next(busy, true, it)); assertEquals(Hearing.Next.AGAIN, Hearing.next(Hearing.SILENT, false, it)) }
        assertEquals(Hearing.Next.GIVE_UP, Hearing.next(busy, false, 3))
        assertEquals(Hearing.Next.ONLINE, Hearing.next(android.speech.SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, true, 0))
        assertEquals(Hearing.Next.SILENCE, Hearing.next(android.speech.SpeechRecognizer.ERROR_NO_MATCH, true, 0))
        assertEquals(Hearing.Next.AGAIN, Hearing.next(net, false, 0)); assertEquals(Hearing.Next.GIVE_UP, Hearing.next(net, false, 1))
    }
}
