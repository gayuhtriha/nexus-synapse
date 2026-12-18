package id.gayuh.nexus.synapse

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class HmacV2VectorTest {

    private fun sha256Hex(raw: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun hmacV2Hex(
        secret: String,
        method: String,
        pathWithQuery: String,
        timestamp: String,
        nonce: String,
        rawBody: String
    ): String {
        val bodyHash = sha256Hex(rawBody)
        val canonical = "v2\n${method.uppercase()}\n$pathWithQuery\n$timestamp\n$nonce\n$bodyHash"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    @Test
    fun matchesSharedHmacV2VectorsIdentically() {
        val stream = javaClass.classLoader!!.getResourceAsStream("hmac_v2_vectors.json")
            ?: throw AssertionError("hmac_v2_vectors.json missing from test resources")
        val doc = JSONObject(stream.bufferedReader(Charsets.UTF_8).readText())
        val secret = doc.getString("secret")
        val vectors = doc.getJSONArray("vectors")
        for (i in 0 until vectors.length()) {
            val v = vectors.getJSONObject(i)
            val id = v.getString("id")
            val bodyHash = sha256Hex(v.getString("rawBody"))
            assertEquals("bodySha256 mismatch for $id", v.getString("bodySha256"), bodyHash)
            val sig = hmacV2Hex(
                secret = secret,
                method = v.getString("method"),
                pathWithQuery = v.getString("pathWithQuery"),
                timestamp = v.getString("timestamp"),
                nonce = v.getString("nonce"),
                rawBody = v.getString("rawBody")
            )
            assertEquals("signature mismatch for $id", v.getString("signature"), sig)
        }
    }
}
