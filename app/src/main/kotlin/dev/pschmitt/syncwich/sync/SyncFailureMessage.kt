package dev.pschmitt.syncwich.sync

import java.io.IOException
import retrofit2.HttpException

/** Says only that there is no connection to the server; everything saved still works. */
internal const val UNREACHABLE_MESSAGE = "Couldn't reach the server."

/**
 * One readable sentence for a pass that did not finish. The most useful cause wins, not the first
 * one: a rejected sign-in needs the user, a missing connection explains every other failure.
 */
internal fun syncFailureMessage(failures: List<Throwable>): String {
    val serverError =
        failures.filterIsInstance<HttpException>().firstOrNull { it.code() in 500..599 }
    return when {
        failures.any { it.isSignedOut() } -> "Your sign-in is no longer valid. Sign in again."
        failures.any { it is IOException } -> UNREACHABLE_MESSAGE
        serverError != null -> "The server reported an error (${serverError.code()})."
        else -> "Some data couldn't be synced."
    }
}

/** Only the user can fix a rejected sign-in, so repeating the pass would just fail again. */
internal fun isWorthRetrying(failures: List<Throwable>): Boolean = failures.none {
    it.isSignedOut()
}

private fun Throwable.isSignedOut(): Boolean = this is HttpException && code() == 401
