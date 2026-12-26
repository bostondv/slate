package com.slate.tv.data.cloud

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The server of PROTOCOL.md in memory, plus the phone page's half of linking. */
class FakeCloud {
    var now = 1_800_000_000_000L
    var limitsEnforced = false
    var premium = true
    var trialDays: Int? = 14
    var offline = false
    var pageSize = 500
    val household = CloudCrypto.randomBytes(16)
    val revokedTokens = HashSet<String>()
    val freeChecks = ArrayList<JSONObject>()
    var activeElsewhere = false
    /** The phone answers with a key the TV cannot open. */
    var garbleKey = false
    var syncPosts = 0

    private class Stored(val c: String, val id: String, val t: Long, val d: Boolean, val b: String, val r: Long)

    private val records = LinkedHashMap<String, Stored>()
    private var rev = 0L
    private var forgottenUpTo = 0L
    private val links = HashMap<String, Pair<ByteArray, String?>>() // poll token to (TV key, code if approved)
    private val codes = HashMap<String, String>()
    private var devices = 0

    private val signingKey = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    val publicKeys = mapOf("fake-1" to Base64.getEncoder().encodeToString(signingKey.public.encoded))

    val recordCount get() = records.size

    fun recordsIn(collection: String) = records.values.count { it.c == collection && !it.d }

    /** The server's data is gone, as after a fault. */
    fun loseEverything() {
        records.clear()
        rev = 0
        forgottenUpTo = 0
    }

    /** Drops deletion records, as the server does after 180 days. */
    fun forgetDeletions() {
        forgottenUpTo = rev
        records.values.removeAll { it.d }
    }

    /** What the phone does when the person confirms. */
    fun approve(code: String) {
        val pollToken = codes.getValue(code.replace("-", ""))
        links[pollToken] = links.getValue(pollToken).first to code.replace("-", "")
    }

    fun transport() = CloudTransport { method, path, token, body ->
        if (offline) throw IOException("offline")
        handle(method, path, token, body ?: JSONObject()).copy(serverTimeMs = now)
    }

    private fun error(status: Int, code: String) = CloudResponse(status, JSONObject().put("error", code))
    private fun ok(body: JSONObject) = CloudResponse(200, body)

    private fun entitlement(deviceId: String): String {
        fun part(text: String) = CloudCrypto.b64(text.toByteArray())
        val head = part("""{"alg":"ES256","kid":"fake-1"}""")
        val payload = part(
            JSONObject().put("v", 1).put("sub", "acct").put("dev", deviceId)
                .put("plan", if (premium) "premium" else "free")
                .put("max_devices", if (premium || !limitsEnforced) 5 else 1)
                .put("max_playlists", if (premium || !limitsEnforced) 0 else 1)
                .put("premium_until", 0).put("iat", now).put("exp", now + 45L * 86_400_000).toString(),
        )
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(signingKey.private)
        signer.update("$head.$payload".toByteArray())
        return "$head.$payload.${CloudCrypto.b64(derToRaw(signer.sign()))}"
    }

    private fun derToRaw(der: ByteArray): ByteArray {
        var i = 2
        fun integer(): ByteArray {
            val length = der[i + 1].toInt()
            val bytes = der.copyOfRange(i + 2, i + 2 + length)
            i += 2 + length
            val trimmed = bytes.dropWhile { it == 0.toByte() }.toByteArray()
            return ByteArray(32 - trimmed.size) + trimmed
        }
        return integer() + integer()
    }

    private fun wrap(tvKey: ByteArray, code: String): ByteArray {
        val page = CloudCrypto.newKeyPair()
        val pagePublic = CloudCrypto.encodePublicKey(page.public)
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(page.private)
        agreement.doPhase(CloudCrypto.decodePublicKey(tvKey), true)
        val key = CloudCrypto.hkdf(agreement.generateSecret(), "slate-link-v1", CloudCrypto.sha256(tvKey + pagePublic))
        val nonce = CloudCrypto.randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(code.toByteArray())
        return pagePublic + nonce + cipher.doFinal(household)
    }

    private fun handle(method: String, path: String, token: String?, body: JSONObject): CloudResponse {
        when (path) {
            "/v1/config" -> return ok(
                JSONObject().put("limits_enforced", limitsEnforced).put("premium_available", true)
                    .put("price", JSONObject().put("monthly", "$3").put("yearly", JSONObject.NULL).put("lifetime", "$40"))
                    .put("trial_days", trialDays ?: JSONObject.NULL)
                    .put("account_url", "https://account.example"),
            )
            "/v1/link/start" -> {
                val code = "ABCD234${2 + links.size}"
                val pollToken = "poll-${links.size}"
                links[pollToken] = CloudCrypto.unb64(body.getString("public_key")) to null
                codes[code] = pollToken
                return ok(
                    JSONObject().put("code", code).put("poll_token", pollToken)
                        .put("expires_at", now + 900_000).put("interval_ms", 1000),
                )
            }
            "/v1/link/poll" -> {
                val (tvKey, code) = links.getValue(body.getString("poll_token"))
                if (code == null) return ok(JSONObject().put("status", "pending"))
                val id = "dev-${++devices}"
                return ok(
                    JSONObject().put("status", "approved").put("device_token", "token-$id").put("device_id", id)
                        .put("wrapped", CloudCrypto.b64(wrap(tvKey, if (garbleKey) "other" else code)))
                        .put("key_id", CloudCrypto.HouseholdKeys(household).keyId)
                        .put("entitlement", entitlement(id))
                        .put("account", JSONObject().put("email_hint", "b***@g***.com")),
                )
            }
            "/v1/free/check" -> {
                freeChecks += body
                return ok(
                    JSONObject().put("status", if (activeElsewhere && !body.getBoolean("move")) "elsewhere" else "active")
                        .put("since", now),
                )
            }
        }
        if (token == null || token in revokedTokens) return error(401, "device_unlinked")
        return when (path) {
            "/v1/me" -> ok(
                JSONObject().put("entitlement", entitlement(token.removePrefix("token-"))).put(
                    "devices",
                    JSONArray().put(JSONObject().put("id", "dev-1").put("name", "Den").put("this_device", true)),
                ),
            )
            "/v1/device/unlink" -> CloudResponse(204).also { revokedTokens += token }
            "/v1/device/rename" -> CloudResponse(204)
            "/v1/sync" -> sync(body)
            else -> error(404, "not_found")
        }
    }

    private fun sync(body: JSONObject): CloudResponse {
        syncPosts++
        if (limitsEnforced && !premium) return error(402, "premium_required")
        val since = body.getLong("since")
        if (since > rev || (since > 0 && since < forgottenUpTo)) return error(410, "resync")
        val incoming = body.getJSONArray("changes")
        val changes = (0 until incoming.length()).map { incoming.getJSONObject(it) }
        if (changes.any { it.getLong("t") > now + 86_400_000 }) return error(409, "clock")
        val stored = HashSet<String>()
        val winners = LinkedHashMap<String, Stored>()
        for (change in changes) {
            val c = change.getString("c")
            val id = change.getString("id")
            val t = change.getLong("t")
            val b = change.getString("b")
            val key = "$c/$id"
            val existing = records[key]
            fun effective(value: Long) = if (value > now + 300_000) now else value
            val wins = existing == null || effective(t) > effective(existing.t) ||
                (effective(t) == effective(existing.t) && compare(CloudCrypto.unb64(b), CloudCrypto.unb64(existing.b)) > 0)
            if (wins) {
                records[key] = Stored(c, id, t, change.getBoolean("d"), b, ++rev)
                stored += key
            } else {
                winners[key] = existing!!
            }
        }
        val newer = records.entries.filter { it.value.r > since && it.key !in stored }.sortedBy { it.value.r }
        val page = newer.take(pageSize)
        val more = newer.size > page.size
        val out = (page.map { it.value } + winners.values).distinct()
        return ok(
            JSONObject().put("rev", if (more) page.last().value.r else rev).put("more", more).put(
                "changes",
                JSONArray(
                    out.map {
                        JSONObject().put("c", it.c).put("id", it.id).put("t", it.t).put("d", it.d)
                            .put("b", it.b).put("r", it.r)
                    },
                ),
            ),
        )
    }

    private fun compare(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val difference = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (difference != 0) return difference
        }
        return a.size - b.size
    }
}
