package io.github.jay41chen.pokedex.data.di

import okhttp3.Interceptor

/** Debug-only fault injection hooks. Release always gets two empty lists. */
internal data class FaultInterceptors(
    val application: List<Interceptor>,
    val network: List<Interceptor>,
)
