package com.slate.tv.data.remote

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** A provider answered with an error status. Deliberately carries no URL. */
class ProviderHttpException(val code: Int) : IOException("Provider request failed ($code)")

/** What to tell a person about a failed provider call. Never includes exception text. */
fun providerErrorMessage(error: Throwable): String = when {
    error is ProviderHttpException && error.code in listOf(401, 403) ->
        "The provider rejected the login details or MAC address."
    error is ProviderHttpException && error.code == 404 ->
        "Nothing was found at that address. Check the server address."
    error is ProviderHttpException && error.code == 429 ->
        "The provider is limiting requests. Try again in a few minutes."
    error is ProviderHttpException && error.code >= 500 ->
        "The provider's server is having problems (error ${error.code}). Try again later."
    error is ProviderHttpException -> "The provider refused the request (error ${error.code})."
    error is UnknownHostException -> "Can't find that server. Check the address and your internet connection."
    error is ConnectException -> "Can't connect to the server. It may be down."
    error is SocketTimeoutException -> "The server took too long to answer. Try again later."
    error is SSLException -> "The server's security certificate was rejected."
    error is IllegalArgumentException -> "That address doesn't look right. Check it and try again."
    error is IOException -> "The connection to the provider was interrupted. Try again."
    else -> "Something went wrong while updating. Try again."
}
