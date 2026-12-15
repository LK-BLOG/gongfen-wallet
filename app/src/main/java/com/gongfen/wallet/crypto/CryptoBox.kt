package com.gongfen.wallet.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.gongfen.wallet.data.Envelope
import com.gongfen.wallet.data.EnvelopeHeader
import com.gongfen.wallet.data.EnvelopePayload
import com.gongfen.wallet.data.IdentityData
import com.gongfen.wallet.data.InvitePayload
import com.gongfen.wallet.data.JsonCodec
import com.gongfen.wallet.data.ProfileRecord
import kotlinx.serialization.encodeToString
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 只把私钥用 Android Keystore 包一层；明文永远不进 SharedPreferences。 */
object KeystoreBox {
    private const val ALIAS = "gongfen_wallet_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val body = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val all = cipher.iv + body
        return java.util.Base64.getEncoder().encodeToString(all)
    }

    fun decrypt(value: String): String? = runCatching {
        val all = java.util.Base64.getDecoder().decode(value)
        val iv = all.copyOfRange(0, 12)
        val body = all.copyOfRange(12, all.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(body), StandardCharsets.UTF_8)
    }.getOrNull()

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(false)
                    .build()
            )
        }.generateKey()
    }
}

/**
 * P-256 + ECDH + HKDF-SHA256 + AES-256-GCM + ECDSA-SHA256。
 * 发送端每次使用临时密钥，具备前向保密；Worker 只接触密文。
 */
object CryptoBox {
    private const val CURVE = "secp256r1"
    private const val HKDF_INFO = "gongfen-e2e-v1"

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also { SecureRandom().nextBytes(it) }

    fun b64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)
    fun unb64(value: String): ByteArray = java.util.Base64.getDecoder().decode(value)

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    fun sha256Hex(text: String): String = sha256(text.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun newKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(CURVE), SecureRandom())
        return generator.generateKeyPair()
    }

    fun encodePrivate(key: PrivateKey): String = b64(key.encoded)
    fun encodePublic(key: PublicKey): String = b64(key.encoded)

    fun decodePrivate(value: String): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(unb64(value)))

    fun decodePublic(value: String): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unb64(value)))

    fun sign(privateB64: String, data: ByteArray): String {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(decodePrivate(privateB64))
        signature.update(data)
        return b64(signature.sign())
    }

    fun verify(publicB64: String, data: ByteArray, signatureB64: String): Boolean = runCatching {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initVerify(decodePublic(publicB64))
        signature.update(data)
        signature.verify(unb64(signatureB64))
    }.getOrDefault(false)

    fun hkdf(shared: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt.takeIf { it.isNotEmpty() } ?: ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(shared)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            mac.reset()
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            val take = minOf(previous.size, length - offset)
            System.arraycopy(previous, 0, out, offset, take)
            offset += take
            counter++
        }
        return out
    }

    private fun ecdh(privateKey: PrivateKey, publicKey: PublicKey): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(publicKey, true)
        return agreement.generateSecret()
    }

    fun headerBytes(header: EnvelopeHeader): ByteArray =
        JsonCodec.json.encodeToString(header.copy(sig = "")).toByteArray(StandardCharsets.UTF_8)

    fun seal(
        identity: IdentityData,
        recipientEncPub: String,
        toUserId: String,
        kind: String,
        payloadJson: String
    ): Envelope {
        val id = UUID.randomUUID().toString()
        val ephemeral = newKeyPair()
        val shared = ecdh(ephemeral.private, decodePublic(recipientEncPub))
        val key = hkdf(shared, id.toByteArray(StandardCharsets.UTF_8), HKDF_INFO.toByteArray(StandardCharsets.UTF_8))
        val iv = randomBytes(12)
        val header = EnvelopeHeader(
            v = 1,
            id = id,
            teamId = identity.teamId,
            from = identity.userId,
            to = toUserId,
            kind = kind,
            ephPub = encodePublic(ephemeral.public),
            senderSigPub = identity.sigPub,
            iv = b64(iv),
            ts = System.currentTimeMillis(),
            sig = ""
        )
        val aad = headerBytes(header)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(payloadJson.toByteArray(StandardCharsets.UTF_8))
        val signedData = aad + ciphertext
        val sig = sign(identity.sigPriv, signedData)
        return Envelope(header.copy(sig = sig), b64(ciphertext))
    }

    /** 返回 null 表示验签失败、解密失败或不是发给自己的。 */
    fun open(identity: IdentityData, envelope: Envelope): EnvelopePayload? = runCatching {
        if (envelope.header.to != identity.userId) return null
        val headerForAad = envelope.header.copy(sig = "")
        val aad = headerBytes(headerForAad)
        val ciphertext = unb64(envelope.ciphertext)
        if (!verify(envelope.header.senderSigPub, aad + ciphertext, envelope.header.sig)) return null
        val shared = ecdh(decodePrivate(identity.encPriv), decodePublic(envelope.header.ephPub))
        val key = hkdf(
            shared,
            envelope.header.id.toByteArray(StandardCharsets.UTF_8),
            HKDF_INFO.toByteArray(StandardCharsets.UTF_8)
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, unb64(envelope.header.iv)))
        cipher.updateAAD(aad)
        val plain = cipher.doFinal(ciphertext)
        val payload = JsonCodec.json.decodeFromString<EnvelopePayload>(String(plain, StandardCharsets.UTF_8))
        // 绑定发送者身份：profile 必须与 header.from 一致，且 profile 本身签名有效。
        if (payload.profile != null) {
            if (payload.profile.userId != envelope.header.from) return null
            if (payload.profile.sigPub != envelope.header.senderSigPub) return null
            if (!verifyProfile(payload.profile)) return null
        }
        payload
    }.getOrNull()

    fun signedProfile(identity: IdentityData): ProfileRecord {
        val base = ProfileRecord(
            userId = identity.userId,
            name = identity.name,
            teamId = identity.teamId,
            teamName = identity.teamName,
            role = identity.role,
            encPub = identity.encPub,
            sigPub = identity.sigPub,
            issuedAt = System.currentTimeMillis(),
            joinYear = identity.joinYear,
            joinMonth = identity.joinMonth,
            bio = identity.bio,
            sig = ""
        )
        val data = JsonCodec.json.encodeToString(base).toByteArray(StandardCharsets.UTF_8)
        return base.copy(sig = sign(identity.sigPriv, data))
    }

    fun verifyProfile(profile: ProfileRecord): Boolean {
        val data = JsonCodec.json.encodeToString(profile.copy(sig = "")).toByteArray(StandardCharsets.UTF_8)
        return verify(profile.sigPub, data, profile.sig)
    }

    fun signInvite(identity: IdentityData, catalogJson: String, relayUrl: String, pointsName: String = "", pointsCode: String = ""): InvitePayload {
        val base = InvitePayload(
            teamId = identity.teamId,
            teamName = identity.teamName,
            adminId = identity.userId,
            adminName = identity.name,
            adminEncPub = identity.encPub,
            adminSigPub = identity.sigPub,
            teamKey = identity.teamKey,
            catalogJson = catalogJson,
            relayUrl = relayUrl,
            issuedAt = System.currentTimeMillis(),
            pointsName = pointsName,
            pointsCode = pointsCode,
            sig = ""
        )
        val sig = sign(identity.sigPriv, base.unsignedJson().toByteArray(StandardCharsets.UTF_8))
        return base.copy(sig = sig)
    }

    fun verifyInvite(invite: InvitePayload): Boolean = verify(
        invite.adminSigPub,
        invite.unsignedJson().toByteArray(StandardCharsets.UTF_8),
        invite.sig
    )

    // ---------- 恢复码 ----------

    private const val BASE32 = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    fun newRecoveryCode(): String {
        val random = SecureRandom()
        return buildString {
            repeat(24) { append(BASE32[random.nextInt(BASE32.length)]) }
        }.chunked(4).joinToString("-")
    }

    fun normalizeRecoveryCode(code: String): String = code.uppercase().filter { it in BASE32 }

    fun recoveryHash(code: String): String = sha256Hex(normalizeRecoveryCode(code))

    fun deriveRecoveryKey(code: String, userId: String): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(
            normalizeRecoveryCode(code).toCharArray(),
            userId.toByteArray(StandardCharsets.UTF_8),
            210_000,
            256
        )
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun encryptWithRecoveryCode(code: String, userId: String, plain: String): String {
        val key = deriveRecoveryKey(code, userId)
        val iv = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val body = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        return b64(iv + body)
    }

    fun decryptWithRecoveryCode(code: String, userId: String, blob: String): String? = runCatching {
        val all = unb64(blob)
        val iv = all.copyOfRange(0, 12)
        val body = all.copyOfRange(12, all.size)
        val key = deriveRecoveryKey(code, userId)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        String(cipher.doFinal(body), StandardCharsets.UTF_8)
    }.getOrNull()

    // ---------- 团队目录对称加密 ----------

    fun symmetricSeal(keyB64: String, plain: String, aad: String): String {
        val key = unb64(keyB64)
        val iv = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        val body = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        return b64(iv + body)
    }

    fun symmetricOpen(keyB64: String, blob: String, aad: String): String? = runCatching {
        val all = unb64(blob)
        val iv = all.copyOfRange(0, 12)
        val body = all.copyOfRange(12, all.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(unb64(keyB64), "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        String(cipher.doFinal(body), StandardCharsets.UTF_8)
    }.getOrNull()

    // ---------- 中继认证 ----------

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun authHeaders(tokenB64: String, method: String, path: String, body: String): Map<String, String> {
        val ts = (System.currentTimeMillis() / 1000).toString()
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val bodyHash = sha256Hex(body)
        val canonical = "$ts\n$nonce\n${method.uppercase()}\n$path\n$bodyHash"
        // 服务端只存 token 的 SHA-256，双方都用它当 HMAC key，落库泄露也拿不到原 token。
        val authKey = sha256(tokenB64.toByteArray(StandardCharsets.UTF_8))
        val sig = b64(hmacSha256(authKey, canonical.toByteArray(StandardCharsets.UTF_8)))
        return mapOf(
            "X-GF-Ts" to ts,
            "X-GF-Nonce" to nonce,
            "X-GF-Auth" to sig
        )
    }

    fun fingerprint(publicB64: String): String {
        val digest = sha256(unb64(publicB64))
        return digest.take(4).joinToString("") { "%02x".format(it) }.uppercase()
    }
}

object EnvelopeKinds {
    const val LEDGER = "LEDGER"
    const val RESET = "RESET"
    const val SNAPSHOT = "SNAPSHOT"
    const val PROFILE = "PROFILE"
    const val JOB = "JOB"
    const val RECEIPT = "RECEIPT"
    const val JOIN = "JOIN"
}
