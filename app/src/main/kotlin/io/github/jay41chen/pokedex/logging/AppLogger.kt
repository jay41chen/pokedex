package io.github.jay41chen.pokedex.logging

import android.util.Log

private const val TAG = "PokedexApp"
private const val SYNC_TAG = "PokedexSync"

/** :app 的 log 介面；VM 透過它記錄錯誤，JVM 測試換成 fake。形式同 :data 的 DataLogger（該介面是 :data internal，不能共用）。 */
fun interface AppLogger {
    fun warn(message: String, cause: Throwable?)

    /** sync 詳細 log；只有真的會印的 logger 才會呼叫 lambda。 */
    fun info(message: () -> String) {}
}

object AndroidAppLogger : AppLogger {
    override fun warn(message: String, cause: Throwable?) {
        Log.w(TAG, message, cause)
    }

    override fun info(message: () -> String) {
        Log.i(SYNC_TAG, message())
    }
}

/** SYNC_LOG 關閉時用：只印 warn，不會執行 info 的 lambda。 */
object WarnOnlyAppLogger : AppLogger {
    override fun warn(message: String, cause: Throwable?) {
        Log.w(TAG, message, cause)
    }
}
