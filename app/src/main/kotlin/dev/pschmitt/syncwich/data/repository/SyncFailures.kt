package dev.pschmitt.syncwich.data.repository

import java.io.IOException
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException

/**
 * The server understood the request and refused it: sending the same thing again cannot succeed.
 * 401 (a new sign-in fixes it), 408 and 429 are answers to retry, not refusals.
 */
internal fun Throwable.isPermanentRejection(): Boolean =
    this is HttpException && code() in 400..499 && code() !in RETRYABLE_CLIENT_ERRORS

/** Nothing else in the same pass would get through either: offline, signed out or rate limited. */
internal fun Throwable.stopsWholePass(): Boolean =
    this is IOException || (this is HttpException && (code() == 401 || code() == 429))

/** `runCatching` for queued work: a cancelled worker stops instead of recording a failure. */
internal inline fun <T> attempt(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        Result.failure(failure)
    }

/**
 * Sends every queued row on its own, so one bad row cannot hold up the rest. [send] resolves
 * refusals itself; what it still reports as failed stays queued, and the first such failure is
 * returned so the worker retries later.
 */
internal suspend fun <T> sendAll(rows: List<T>, send: suspend (T) -> Result<Unit>): Result<Unit> {
    var firstFailure: Throwable? = null
    for (row in rows) {
        val failure = send(row).exceptionOrNull() ?: continue
        if (firstFailure == null) firstFailure = failure
        if (failure.stopsWholePass()) break
    }
    return firstFailure?.let { Result.failure(it) } ?: Result.success(Unit)
}

private val RETRYABLE_CLIENT_ERRORS = setOf(401, 408, 429)
