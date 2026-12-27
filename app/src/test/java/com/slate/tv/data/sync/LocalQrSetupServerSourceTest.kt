package com.slate.tv.data.sync

import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.remote.LocalQrSetupServer
import com.slate.tv.data.remote.PlaylistSetupSubmission
import com.slate.tv.data.source.MediaSourceAdapter
import com.slate.tv.data.source.MediaSourceRegistry
import com.slate.tv.data.source.SetupField
import com.slate.tv.data.source.SourceCatalog
import com.slate.tv.data.source.SourceProtocol
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class LocalQrSetupServerSourceTest {

    private val httpClient = OkHttpClient()
    private val submissions = mutableListOf<PlaylistSetupSubmission>()

    @Test
    fun `without adapters there are no personal tabs and a personal submission is not taken as Xtream`() {
        serve(emptyList()) { base ->
            assertFalse(page(base).contains("id=\"tab-source-"))
            val code = post(base, "mode" to "PLEX", "host" to "h", "username" to "u", "password" to "p")
            assertEquals(400, code)
            assertTrue(submissions.isEmpty())
        }
    }

    @Test
    fun `adapters get tabs in order ahead of Xtream and their fields are submitted`() {
        val adapters = MediaSourceRegistry(
            listOf(FakeAdapter(SourceProtocol.SMB), FakeAdapter(SourceProtocol.PLEX), FakeAdapter(SourceProtocol.JELLYFIN), FakeAdapter(SourceProtocol.EMBY)),
        ).adapters
        serve(adapters) { base ->
            val html = page(base)
            val tabs = listOf("tab-source-PLEX", "tab-source-JELLYFIN", "tab-source-EMBY", "tab-source-SMB", "tab-xtream", "tab-m3u", "tab-stalker")
                .map { html.indexOf("id=\"$it\"") }
            assertTrue(tabs.all { it >= 0 })
            assertEquals(tabs.sorted(), tabs)
            assertTrue(html.contains("Shared Folder (SMB)"))

            assertEquals(400, post(base, "mode" to "SMB", "name" to "NAS"))
            val code = post(
                base,
                "mode" to "SMB",
                "name" to "NAS",
                "SMB_server" to " nas.local ",
                "SMB_password" to " pass ",
            )
            assertEquals(200, code)
            assertEquals(
                PlaylistSetupSubmission.Source("NAS", "SMB", mapOf("server" to "nas.local", "password" to " pass "), "EN"),
                submissions.single(),
            )
        }
    }

    @Test
    fun `a source that can be tested says how it went without saving`() {
        val tested = object : MediaSourceAdapter by FakeAdapter(SourceProtocol.SMB) {
            override val canTestConnection = true
            override suspend fun testConnection(fields: Map<String, String>): String =
                if (fields["server"] == "nas") "Connected" else throw java.io.IOException("No such share")
        }
        serve(listOf(tested)) { base ->
            assertTrue(page(base).contains("Test Connection"))
            fun test(server: String): String {
                val form = FormBody.Builder().add("mode", "SMB").add("SMB_server", server).add("SMB_password", "p").build()
                return httpClient.newCall(Request.Builder().url("$base/api/source-test").post(form).build())
                    .execute().use { it.body!!.string() }
            }
            assertEquals("""{"ok":true,"message":"Connected"}""", test("nas"))
            assertEquals("""{"ok":false,"message":"No such share"}""", test("other"))
            assertTrue(submissions.isEmpty())
        }
    }

    private fun serve(adapters: List<MediaSourceAdapter>, test: (String) -> Unit) {
        // Free on 127.0.0.1 too: with port 0 the server can share a port with another program
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val server = LocalQrSetupServer(port = port, accessCode = "abc234", sourceAdapters = adapters) { submissions += it }
        server.start()
        try {
            test("http://127.0.0.1:${server.listeningPort}/abc234")
        } finally {
            server.stop()
        }
    }

    private fun page(base: String): String =
        httpClient.newCall(Request.Builder().url("$base/setup").build()).execute().use { it.body!!.string() }

    private fun post(base: String, vararg params: Pair<String, String>): Int {
        val form = FormBody.Builder()
        params.forEach { form.add(it.first, it.second) }
        return httpClient.newCall(Request.Builder().url("$base/setup").post(form.build()).build())
            .execute().use { it.code }
    }

    private class FakeAdapter(override val protocol: String) : MediaSourceAdapter {
        override val setupFields = listOf(
            SetupField("server", "Server"),
            SetupField("password", "Password", type = "password"),
        )
        override fun isSameSource(existing: PlaylistConfigEntity, fields: Map<String, String>) = false
        override suspend fun connect(fields: Map<String, String>): PlaylistConfigEntity = error("unused")
        override suspend fun syncCatalog(source: PlaylistConfigEntity) = SourceCatalog()
        override suspend fun resolvePlayback(source: PlaylistConfigEntity, ref: String) = ref
    }
}
