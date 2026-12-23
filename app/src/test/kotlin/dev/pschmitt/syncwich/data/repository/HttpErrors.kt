package dev.pschmitt.syncwich.data.repository

import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response

/** What Retrofit throws when the server answers with an error status. */
internal fun httpError(code: Int): HttpException =
    HttpException(Response.error<Unit>(code, "".toResponseBody()))
