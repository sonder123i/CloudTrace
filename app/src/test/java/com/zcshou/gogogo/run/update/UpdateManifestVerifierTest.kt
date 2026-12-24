package com.zcshou.gogogo.run.update

import com.zcshou.gogogo.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class UpdateManifestVerifierTest {

    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private val keyId = "test-key"
    private val keys = mapOf(keyId to keyPair.public)

    private fun payload(
        packageName: String = BuildConfig.APPLICATION_ID,
        versionCode: Int = BuildConfig.VERSION_CODE + 1,
        mirrorUrl: String = "https://github.com/example/app/releases/download/v1/app.apk"
    ): JSONObject = JSONObject().apply {
        put("channel", UpdateConfig.CHANNEL)
        put("revision", 100L)
        put("packageName", packageName)
        put("versionCode", versionCode)
        put("versionName", "1.13.0")
        put("minSdk", 27)
        put("abi", "arm64-v8a")
        put("releaseNotes", "修复若干问题\n新增更新功能")
        put("forceUpdate", false)
        put("size", 12_345L)
        put("sha256", "a".repeat(64))
        put("sourceSha", "b".repeat(40))
        put("buildId", "1234567890")
        put("publishedAt", "2026-11-19T00:00:00Z")
        put(
            "mirrors",
            JSONArray().put(
                JSONObject().apply {
                    put("id", "gh")
                    put("name", "GitHub")
                    put("url", mirrorUrl)
                }
            )
        )
    }

    private fun envelope(payload: JSONObject, sign: Boolean = true): String {
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(bytes)
        val signature = if (sign) signer.sign() else bytes
        return JSONObject().apply {
            put("schemaVersion", 2)
            put("keyId", keyId)
            put("payload", Base64.getEncoder().encodeToString(bytes))
            put("signature", Base64.getEncoder().encodeToString(signature))
        }.toString()
    }

    @Test
    fun signedManifestRoundTrips() {
        val manifest = UpdateManifestVerifier.verify(
            envelope(payload()), keys, UpdateConfig.CHANNEL
        )
        assertEquals(BuildConfig.APPLICATION_ID, manifest.packageName)
        assertEquals("1.13.0", manifest.versionName)
        assertEquals("arm64-v8a", manifest.abi)
        assertEquals(1, manifest.mirrors.size)
        assertTrue(manifest.isInstallCandidate(BuildConfig.VERSION_CODE, 33))
    }

    @Test
    fun tamperedPayloadIsRejected() {
        val original = envelope(payload())
        val obj = JSONObject(original)
        val decoded = String(
            Base64.getDecoder().decode(obj.getString("payload")),
            Charsets.UTF_8
        )
        val tampered = JSONObject(decoded).put("versionName", "9.9.9")
        obj.put(
            "payload",
            Base64.getEncoder().encodeToString(
                tampered.toString().toByteArray(Charsets.UTF_8)
            )
        )
        assertFailure("MANIFEST_SIGNATURE") {
            UpdateManifestVerifier.verify(obj.toString(), keys, UpdateConfig.CHANNEL)
        }
    }

    @Test
    fun eachEditionAcceptsOnlyItsOwnSignedUpdates() {
        val lab = BuildConfig.FLAVOR == "lab"
        val standardId = "com.zcshou.gogogo"
        val labId = "$standardId.lab"
        assertEquals(if (lab) labId else standardId, BuildConfig.APPLICATION_ID)
        assertEquals(if (lab) "lab" else "stable", UpdateConfig.CHANNEL)
        val otherChannel = if (lab) "stable" else "lab"
        val otherId = if (lab) standardId else labId
        assertTrue(UpdateConfig.sources.isNotEmpty())
        assertTrue(UpdateConfig.sources.none { it.endsWith("/$otherChannel.json") })
        val same = UpdateManifestVerifier.verify(envelope(payload()), keys)
        assertEquals(UpdateConfig.CHANNEL, same.channel)
        assertFailure("MANIFEST_CHANNEL") {
            UpdateManifestVerifier.verify(envelope(payload().put("channel", otherChannel)), keys)
        }
        assertFailure("MANIFEST_PACKAGE") {
            UpdateManifestVerifier.verify(envelope(payload(packageName = otherId)), keys)
        }
        assertFailure("MANIFEST_CHANNEL") {
            UpdateManifestVerifier.verify(envelope(payload(packageName = otherId)
                .put("channel", otherChannel)), keys)
        }
    }

    @Test
    fun wrongPackageIsRejected() {
        assertFailure("MANIFEST_PACKAGE") {
            UpdateManifestVerifier.verify(
                envelope(payload(packageName = "com.other.app")), keys, UpdateConfig.CHANNEL
            )
        }
    }

    @Test
    fun privateMirrorIsRejected() {
        assertFailure("MANIFEST_URL") {
            UpdateManifestVerifier.verify(
                envelope(payload(mirrorUrl = "https://127.0.0.1/app.apk")),
                keys,
                UpdateConfig.CHANNEL
            )
        }
    }

    @Test
    fun httpMirrorIsRejected() {
        assertFailure("MANIFEST_URL") {
            UpdateManifestVerifier.verify(
                envelope(payload(mirrorUrl = "http://github.com/app.apk")),
                keys,
                UpdateConfig.CHANNEL
            )
        }
    }

    @Test
    fun olderVersionIsNotInstallCandidate() {
        val manifest = UpdateManifestVerifier.verify(
            envelope(payload(versionCode = BuildConfig.VERSION_CODE)), keys, UpdateConfig.CHANNEL
        )
        assertFalse(manifest.isInstallCandidate(BuildConfig.VERSION_CODE, 33))
    }

    @Test
    fun unknownSignatureKeyIsRejected() {
        assertFailure("MANIFEST_SIGNATURE") {
            UpdateManifestVerifier.verify(
                envelope(payload()), emptyMap(), UpdateConfig.CHANNEL
            )
        }
    }

    @Test
    fun highestVersionWinsWhenBothSourcesReturn() {
        val low = UpdateManifestVerifier.verify(
            envelope(payload(versionCode = BuildConfig.VERSION_CODE + 1)), keys, UpdateConfig.CHANNEL
        )
        val high = UpdateManifestVerifier.verify(
            envelope(payload(versionCode = BuildConfig.VERSION_CODE + 2)), keys, UpdateConfig.CHANNEL
        )
        assertNotNull(UpdateManifestVerifier.choose(listOf(low, high)))
        assertEquals(
            BuildConfig.VERSION_CODE + 2,
            UpdateManifestVerifier.choose(listOf(low, high))!!.versionCode
        )
    }

    private fun assertFailure(code: String, block: () -> Unit) {
        try {
            block()
            fail("expected UpdateFailure($code)")
        } catch (e: UpdateFailure) {
            assertEquals(code, e.code)
        }
    }
}
