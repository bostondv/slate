package com.slate.tv.core

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals

class KtorUrlTest {
    /** Stream addresses carry credentials already escaped; Ktor must not escape them again or undo it. */
    @Test
    fun escapedAddressesReachOkHttpUnchanged() = runBlocking {
        val echo = Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(chain.request().url.toString().toResponseBody()).build()
        }
        val client = OkHttpClient.Builder().addInterceptor(echo).build().asKtor()
        val url = "http://host.example:8080/live/a%40b/p%23%2F+w/1.ts?username=a%26b&password=c+d%20e"
        assertEquals(url, client.get(url).bodyAsText())
    }
}
