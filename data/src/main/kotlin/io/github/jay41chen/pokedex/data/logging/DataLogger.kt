package io.github.jay41chen.pokedex.data.logging

import android.util.Log

internal fun interface DataLogger {
    fun warn(message: String, cause: Throwable?)

    /** Verbose sync trace. The lambda is only invoked by loggers that actually print it. */
    fun info(message: () -> String) {}
}

private const val TAG = "PokedexSync"

internal object AndroidDataLogger : DataLogger {
    override fun warn(message: String, cause: Throwable?) {
        Log.w(TAG, message, cause)
    }

    override fun info(message: () -> String) {
        Log.i(TAG, message())
    }
}

/** Used when SYNC_LOG is off: warnings only, info lambdas are never evaluated. */
internal object WarnOnlyDataLogger : DataLogger {
    override fun warn(message: String, cause: Throwable?) {
        Log.w(TAG, message, cause)
    }
}
