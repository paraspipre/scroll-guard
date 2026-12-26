package com.paras.scrollguard

import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

/**
 * Runs outside the app, started by Shizuku with the rights of a computer that is connected for testing. Android lets only
 * such a program make a second screen that other apps may open on. It makes that screen, moves its app to the person when asked, and takes
 * the screen away. It can do nothing else.
 */
class ScreenHelper(private val context: Context) : IScreen.Stub() {
    private val worker = HandlerThread("hidden-screen").apply { start() }
    private val timer = Handler(worker.looper)
    private var screen: VirtualDisplay? = null
    private var pixels: ImageReader? = null

    /** Android checks that the name fits the rights, and these are the rights of the shell. */
    private class Shell(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = NAME
        override fun getOpPackageName() = NAME
        override fun getApplicationContext(): Context = this
        override fun getAttributionSource(): AttributionSource = AttributionSource.Builder(android.os.Process.SHELL_UID).setPackageName(NAME).build()
        private companion object { const val NAME = "com.android.shell" }
    }

    override fun open(owner: IBinder, width: Int, height: Int, dpi: Int): Int {
        close()
        // If the app ends for any reason, its screen goes with it.
        owner.linkToDeath({ close() }, 0)
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        // The pictures are thrown away at once and never looked at. Without that, apps on this screen would stop drawing.
        reader.setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.close() } }, timer)
        val manager = DisplayManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(Shell(context))
        val made = manager.createVirtualDisplay("pixie-hidden", width, height, dpi, reader.surface, FLAGS) ?: return 0
        synchronized(this) { screen = made; pixels = reader }
        timer.postDelayed({ close() }, HiddenScreen.LIMIT)
        return made.display.displayId
    }

    @Synchronized override fun close() {
        timer.removeCallbacksAndMessages(null)
        screen?.release(); screen = null
        pixels?.close(); pixels = null
    }

    /** Opening the app again would send many apps back to their first page, so Android moves it instead. */
    override fun show(): Boolean {
        val from = synchronized(this) { screen?.display?.displayId } ?: return false
        val tasks = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        val number = Int::class.javaPrimitiveType
        val there = tasks.javaClass.getMethod("getAllRootTaskInfosOnDisplay", number).invoke(tasks, from) as List<*>
        val app = there.firstOrNull { it != null && (it as android.app.TaskInfo).topActivity != null } as android.app.TaskInfo? ?: return false
        tasks.javaClass.getMethod("moveRootTaskToDisplay", number, number).invoke(tasks, app.taskId, 0)
        return true
    }

    override fun destroy() { close(); System.exit(0) }

    private companion object {
        /** Public, for presentations, only its own content, touch, its content ends with it, trusted, a group of its own, never locked, no touch sounds, its own focus. */
        const val FLAGS = 1 or 2 or 8 or (1 shl 6) or (1 shl 8) or (1 shl 10) or (1 shl 11) or (1 shl 12) or (1 shl 13) or (1 shl 14)
    }
}

/** A second screen nobody sees, on which taught jobs can run while the person uses the phone. Off until it is switched on in the Lab. */
object HiddenScreen {
    const val APP = "moe.shizuku.privileged.api"
    const val PREF = "hidden_screen"
    const val LIMIT = 10 * 60_000L

    enum class State(val say: String) {
        MISSING("Get the free app Shizuku first."),
        ASLEEP("Shizuku is installed but not running. Android stops it at every restart of the phone."),
        ASK("Shizuku is running. Allow Pixie to use it."),
        READY("Everything is ready."),
    }

    fun on(context: Context) = Features.on(context, Feature.LAB) && Prefs(context).sp.getBoolean(PREF, false)
    fun state(context: Context): State = when {
        runCatching { context.packageManager.getPackageInfo(APP, 0) }.isFailure -> State.MISSING
        !runCatching { Shizuku.pingBinder() && !Shizuku.isPreV11() }.getOrDefault(false) -> State.ASLEEP
        runCatching { Shizuku.checkSelfPermission() }.getOrNull() != PackageManager.PERMISSION_GRANTED -> State.ASK
        else -> State.READY
    }

    /** The number of the hidden screen, or 0 while there is none. */
    @Volatile var id = 0
        private set
    private var helper: IScreen? = null
    private var link: ServiceConnection? = null
    private val owner = Binder()

    private fun args(context: Context) = Shizuku.UserServiceArgs(ComponentName(context.packageName, ScreenHelper::class.java.name))
        .daemon(false).processNameSuffix("screen").version(context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt())

    /** Makes the screen and returns its number, or 0 if that isn't possible now. Call it off the main thread. */
    @Synchronized fun open(context: Context): Int {
        if (!on(context) || state(context) != State.READY) return 0
        end(context)
        val ready = CountDownLatch(1)
        val mine = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder?) { helper = binder?.takeIf { it.pingBinder() }?.let(IScreen.Stub::asInterface); ready.countDown() }
            override fun onServiceDisconnected(name: ComponentName) { if (link === this) { helper = null; id = 0 } }
        }
        link = mine
        return runCatching {
            Shizuku.bindUserService(args(context), mine)
            ready.await(12, TimeUnit.SECONDS)
            val size = context.resources.displayMetrics
            id = helper?.open(owner, size.widthPixels, size.heightPixels, size.densityDpi) ?: 0
            id
        }.onFailure { Trace.log("hidden screen failed: ${it.javaClass.simpleName} ${it.message?.take(300)}") }.getOrDefault(0).also { Trace.log("hidden screen $it"); if (it == 0) end(context) }
    }

    /** Takes screen [which] away and ends the helper. An old job that ends late must not take the screen of a new one. */
    @Synchronized fun close(context: Context, which: Int = id) { if (which == id) end(context) }

    private fun end(context: Context) {
        val old = link ?: return
        link = null
        if (id != 0) Trace.log("hidden screen gone")
        id = 0
        runCatching { helper?.close() }
        helper = null
        runCatching { Shizuku.unbindUserService(args(context), old, true) }
    }

    /** Why a job there must end now, or null. */
    fun trouble(context: Context, mine: Int): String? = if (id != mine || context.getSystemService(DisplayManager::class.java).getDisplay(mine) == null) "The hidden screen was closed." else Safety(context).background()?.let { "$it, so I stopped the job in the background." }

    /** Brings the app to the screen the person sees, just as it is. */
    fun toFront(context: Context, app: String) {
        val moved = runCatching { helper?.show() == true }.onFailure { Trace.log("hidden screen: move failed ${it.javaClass.simpleName} ${it.message?.take(200)}") }.getOrDefault(false)
        Trace.log("hidden screen: to the front moved=$moved")
        if (moved) return
        val open = context.packageManager.getLaunchIntentForPackage(app) ?: return
        runCatching { context.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), android.app.ActivityOptions.makeBasic().setLaunchDisplayId(0).toBundle()) }
    }
}

/** Setting up and stopping the hidden screen. */
class HiddenActivity : PageActivity() {
    private val asked = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { if (!isDestroyed) refresh() } }
    private val handler = Handler(android.os.Looper.getMainLooper())
    private var shown = 0
    private val tick = object : Runnable { override fun run() { if (HiddenScreen.id != shown) refresh(); handler.postDelayed(this, 1000) } }

    override fun onResume() { super.onResume(); runCatching { Shizuku.addRequestPermissionResultListener(asked) }; handler.postDelayed(tick, 1000) }
    override fun onPause() { runCatching { Shizuku.removeRequestPermissionResultListener(asked) }; handler.removeCallbacks(tick); super.onPause() }

    override fun build() {
        heading("Hidden screen", "Jobs you showed me can run on a second screen that nobody sees, so you keep your phone while I work.")
        shown = HiddenScreen.id
        if (shown != 0) card("A job is running there").apply {
            note("It ends by itself when the job is done, after ten minutes, when your phone gets hot or when the battery is low.")
            action("Stop it now", true) { stop() }
        }
        val state = HiddenScreen.state(this)
        card(if (state == HiddenScreen.State.READY) "Ready" else "Set it up").apply {
            note(state.say, if (state == HiddenScreen.State.READY) Ui.USEFUL else Ui.TEXT)
            when (state) {
                HiddenScreen.State.MISSING -> {
                    note("Android lets only this kind of helper make a hidden screen. It works with Wireless debugging, and your phone is not rooted.")
                    action("Get Shizuku", true) { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))) }
                }
                HiddenScreen.State.ASLEEP -> {
                    note("In Shizuku, choose \"Start via Wireless debugging\" and follow its steps.")
                    action("Open Shizuku", true) { packageManager.getLaunchIntentForPackage(HiddenScreen.APP)?.let(::open) }
                }
                HiddenScreen.State.ASK -> action("Allow", true) { runCatching { Shizuku.requestPermission(1) }.onFailure { say("Shizuku didn't answer. Open it once and try again.") } }
                HiddenScreen.State.READY -> addView(Ui.switch(context, HiddenScreen.on(context)) { prefs.sp.edit().putBoolean(HiddenScreen.PREF, it).apply(); if (!it) stop() }.apply { text = "Run taught jobs there" }, Ui.full(context, 8))
            }
        }
        card("What I can do with it").apply {
            note("My helper knows three commands: make the hidden screen, bring its app to you, and take the screen away. There is no command to delete, uninstall, clear or format, and the AI can't write commands of its own.", Ui.TEXT)
            note("Taps and typing work as in every other job. I still ask before sending, and I never delete, pay or type passwords.")
        }
        card("Good to know").apply {
            note("Shizuku itself is powerful: an app you allow there could do much more than I do. Allow only apps you trust.")
            note("Some banking apps refuse to open while Developer options are on. You can switch those off again any time, and then this stops working.")
            note("Some apps may not like a second screen. Then the job runs on your normal screen.")
        }
    }

    private fun stop() {
        GuardService.current?.stopJobs()
        val context = applicationContext
        Thread { HiddenScreen.close(context); runOnUiThread { if (!isDestroyed) refresh() } }.start()
    }
}
