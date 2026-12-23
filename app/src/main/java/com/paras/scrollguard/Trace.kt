package com.paras.scrollguard

import android.util.Log

/** Test log. Silent unless testing is switched on in Rules, and it never contains post text. */
object Trace {
    @Volatile var on = false
    fun log(message: String) { if (on) Log.i("GuardTrace", message) }
}
