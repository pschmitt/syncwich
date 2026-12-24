package dev.pschmitt.syncwich.sync

import android.content.Context
import android.net.ConnectivityManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Whether the active network is free to use (Wi-Fi, usually). */
fun interface NetworkMeter {
    fun isUnmetered(): Boolean
}

@Singleton
class ActiveNetworkMeter @Inject constructor(@ApplicationContext private val context: Context) :
    NetworkMeter {
    override fun isUnmetered(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false
}
