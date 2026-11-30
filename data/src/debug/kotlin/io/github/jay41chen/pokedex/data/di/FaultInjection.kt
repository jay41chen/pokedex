package io.github.jay41chen.pokedex.data.di

import android.content.Context
import io.github.jay41chen.pokedex.data.remote.FaultInjectionInterceptor
import io.github.jay41chen.pokedex.data.remote.StatusFaultInterceptor
import java.io.File

// Usage: files/fault_urls.txt, one rule per line: `<full URL> [CODE[:RETRY_AFTER_SECONDS]]`
//   https://pokeapi.co/api/v2/pokemon/25       body replaced with `{}` (network interceptor)
//   https://pokeapi.co/api/v2/pokemon/25 503   every request gets a fake 503
//   https://pokeapi.co/api/v2/pokemon/7 429:3  fake 429 with `Retry-After: 3`
// Malformed lines are ignored. The file is re-read on every request (toggle via adb run-as).
//
// Status faults are an APPLICATION interceptor placed inside RetryInterceptor, so every retry
// attempt passes through it. They cannot be network interceptors: those are skipped on a fresh
// cache hit (PokeAPI sends max-age=86400) and must call proceed() exactly once, which would hit
// the real API on every attempt.
internal fun faultInjectionInterceptors(context: Context): FaultInterceptors {
    val file = File(context.filesDir, "fault_urls.txt")
    return FaultInterceptors(
        application = listOf(StatusFaultInterceptor(file)),
        network = listOf(FaultInjectionInterceptor(file)),
    )
}
