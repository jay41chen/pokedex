package io.github.jay41chen.pokedex.data.remote

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.jay41chen.pokedex.data.sync.ConnectivityChecker

// Uses INTERNET, not VALIDATED: VALIDATED depends on Android's probe server and can stay false
// on networks where PokéAPI is reachable, which would block sync entirely. Trade-off: behind a
// captive portal a round runs and ends as PartialFailure (or Success with permanent failures)
// instead of Offline, and the app's VALIDATED-triggered retry (which only follows Offline)
// does not fire.
internal class AndroidConnectivityChecker(private val cm: ConnectivityManager) : ConnectivityChecker {
    override fun isOnline(): Boolean =
        cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}
