package com.ehgallery.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Lightweight connectivity probe used by the "history & downloads" screen to
 * decide whether an entry should open the gallery detail (online) or go
 * straight to the offline reader (no network, pages on disk).
 *
 * A network only counts as online when Android reports both internet and
 * validated capabilities: a Wi-Fi/cellular link that is connected but has no
 * working upstream (captive portal, dead VPN, etc.) is treated as offline so
 * the user is sent to the offline reader instead of an error page.
 */
object NetworkStatus {
    /**
     * Returns true when the active network can reach the internet. Fails
     * closed (returns false) when the connectivity service is unavailable or
     * throws, so callers never navigate to a network-only screen blindly.
     */
    fun isOnline(context: Context): Boolean {
        return try {
            val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE)
                as? ConnectivityManager ?: return false
            val activeNetwork = connectivityManager.activeNetwork ?: return false
            val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
                ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Exception) {
            false
        }
    }
}
