package org.twistcoin.wallet

import org.json.JSONException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

fun connectionMessage(error: Exception): String = when (error) {
    is UnknownHostException, is ConnectException -> "Could not connect to the explorer. Check your internet connection, then tap Refresh."
    is SocketTimeoutException -> "The explorer took too long to respond. Tap Refresh to try again."
    is SSLException -> "Could not establish a secure connection to the explorer. Try again later."
    is JSONException -> "The explorer returned incomplete or unreadable data. Try again later."
    is IOException -> "The connection to the explorer was interrupted. Tap Refresh to try again."
    else -> error.message ?: "Could not update the wallet. Tap Refresh to try again."
}


