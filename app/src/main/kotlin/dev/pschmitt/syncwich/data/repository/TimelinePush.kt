package dev.pschmitt.syncwich.data.repository

/** Sends queued "I made this" entries in the background once the network settings allow it. */
fun interface TimelinePush {
    fun schedule()
}
