package com.quickpos.app.lookup

import android.util.Log

internal const val LOOKUP_LOG_TAG = "QuickPOS.Lookup"

internal object LookupLog {
    fun d(msg: String) {
        runCatching { Log.d(LOOKUP_LOG_TAG, msg) }
    }

    fun i(msg: String) {
        runCatching { Log.i(LOOKUP_LOG_TAG, msg) }
    }

    fun w(msg: String, tr: Throwable? = null) {
        runCatching {
            if (tr == null) Log.w(LOOKUP_LOG_TAG, msg) else Log.w(LOOKUP_LOG_TAG, msg, tr)
        }
    }

    fun e(msg: String, tr: Throwable? = null) {
        runCatching {
            if (tr == null) Log.e(LOOKUP_LOG_TAG, msg) else Log.e(LOOKUP_LOG_TAG, msg, tr)
        }
    }
}
