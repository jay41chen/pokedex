package io.github.jay41chen.pokedex.data.remote

import java.io.File
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Debug only. For URLs listed with a status code in the fault file
 * (`<full URL> CODE[:RETRY_AFTER_SECONDS]`, e.g. `... 503` or `... 429:3`), returns a synthetic
 * response with that code on EVERY request, without calling `chain.proceed()`. Other URLs pass
 * through. See [FaultRules] for the file format; the file is read on every request.
 *
 * Must be an APPLICATION interceptor registered after RetryInterceptor, so every retry attempt
 * goes through it. It cannot be a network interceptor: those are skipped on a fresh cache hit
 * (PokeAPI sends max-age=86400) and must call proceed() exactly once, so each attempt would hit
 * the real API.
 *
 * The synthetic response never reaches CacheInterceptor, so nothing is cached.
 */
internal class StatusFaultInterceptor(private val faultFile: File) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val fault = FaultRules.read(faultFile).statusFaults[request.url.toString()]
            ?: return chain.proceed(request)

        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(fault.code)
            .message("Fault injected")
            .body("".toResponseBody(null))
        fault.retryAfterSeconds?.let { builder.header("Retry-After", it.toString()) }
        return builder.build()
    }
}
