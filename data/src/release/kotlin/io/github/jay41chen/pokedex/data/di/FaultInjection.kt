package io.github.jay41chen.pokedex.data.di

import android.content.Context

// Release ships no fault injection.
internal fun faultInjectionInterceptors(context: Context): FaultInterceptors =
    FaultInterceptors(application = emptyList(), network = emptyList())
