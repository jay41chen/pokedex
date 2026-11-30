package io.github.jay41chen.pokedex.data.remote

import io.github.jay41chen.pokedex.data.logging.DataLogger
import java.io.IOException
import kotlin.random.Random
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Application interceptor shared by Retrofit and Coil.
 *
 * Retrofit cancellation only calls `call.cancel()` and does not interrupt the thread, so a worker
 * that is already sleeping sleeps to the end (up to about 6 seconds). The cancel check at the
 * top of the next attempt then stops it, so it never sends the next request.
 */
internal class RetryInterceptor(
    private val sleeper: Sleeper,
    private val logger: DataLogger,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        var attempt = 1
        val url = chain.request().url.toString()
        while (true) {
            checkCanceled(chain)
            val response = try {
                chain.proceed(chain.request())
            } catch (e: IOException) {
                if (chain.call().isCanceled()) throw e
                if (attempt >= MAX_ATTEMPTS) {
                    logger.info { "retry exhausted url=$url attempts=$MAX_ATTEMPTS error=${e.javaClass.simpleName}" }
                    throw e
                }
                val waitMs = backoffMillis(attempt)
                logger.info { "retry url=$url attempt=${attempt + 1} error=${e.javaClass.simpleName} waitMs=$waitMs" }
                wait(chain, waitMs)
                attempt++
                continue
            }

            val code = response.code
            val retryable = isRetryableHttpCode(code)
            if (!retryable) return response
            if (attempt >= MAX_ATTEMPTS) {
                logger.info { "retry exhausted url=$url attempts=$MAX_ATTEMPTS status=$code" }
                return response
            }

            val waitMillis = if (code == 429) {
                val seconds = response.header("Retry-After")?.toLongOrNull()?.takeIf { it >= 0 }
                when {
                    seconds == null -> {
                        // Missing, non-integer or negative Retry-After: fall back to the normal backoff.
                        backoffMillis(attempt).also { ms ->
                            logger.info { "retry url=$url attempt=${attempt + 1} status=$code waitMs=$ms" }
                        }
                    }
                    seconds > MAX_RETRY_AFTER_SECONDS -> {
                        logger.info { "retry giveup url=$url status=429 retryAfterS=$seconds" }
                        return response
                    }
                    else -> {
                        logger.info { "retry url=$url attempt=${attempt + 1} status=429 retryAfterS=$seconds" }
                        seconds * 1000
                    }
                }
            } else {
                backoffMillis(attempt).also { ms ->
                    logger.info { "retry url=$url attempt=${attempt + 1} status=$code waitMs=$ms" }
                }
            }
            response.close()
            wait(chain, waitMillis)
            attempt++
        }
    }

    private fun backoffMillis(retryNumber: Int): Long =
        (BACKOFF_MS[retryNumber - 1] * Random.Default.nextDouble(0.5, 1.5)).toLong()

    private fun wait(chain: Interceptor.Chain, millis: Long) {
        checkCanceled(chain)
        sleeper.sleep(millis)
    }

    private fun checkCanceled(chain: Interceptor.Chain) {
        if (chain.call().isCanceled()) throw IOException("Canceled")
    }

    internal companion object {
        const val MAX_ATTEMPTS = 4
        val BACKOFF_MS = longArrayOf(1000, 2000, 4000)
        const val MAX_RETRY_AFTER_SECONDS = 5
    }
}
