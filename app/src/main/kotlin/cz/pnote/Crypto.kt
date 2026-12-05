package cz.pnote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

private fun pbkdf2(pw: CharArray, salt: ByteArray, iter: Int): ByteArray =
    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(pw, salt, iter, 256)).encoded

/**
 * Šifrování názvu a textu poznámek v databázi – AES-256-GCM.
 * Klíč vzniká a zůstává v úložišti klíčů Androidu (hardwarově chráněném), z telefonu nejde vytáhnout.
 */
object Crypto {
    private const val ALIAS = "pnote_notes_v1"
    private const val PREFIX = "e1:"
    const val BROKEN = "⚠ Poznámku nejde dešifrovat"

    @Volatile private var cached: SecretKey? = null

    private fun key(): SecretKey = cached ?: synchronized(this) {
        cached ?: loadOrCreate().also { cached = it }
    }

    private fun loadOrCreate(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun isEncrypted(s: String) = s.startsWith(PREFIX)

    fun enc(plain: String): String {
        if (plain.isEmpty()) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return PREFIX + b64(c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    /** Nešifrovaný text (starší data) vrací beze změny, nečitelný jako [BROKEN]. */
    fun dec(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        return try {
            val raw = unb64(stored.substring(PREFIX.length))
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
        } catch (e: Exception) {
            BROKEN
        }
    }
}

/** Záloha zašifrovaná heslem: PBKDF2-HMAC-SHA256 → AES-256-GCM. */
object BackupCrypto {
    private const val ITER = 150_000

    fun isEncrypted(json: String): Boolean =
        try { JSONObject(json).has("cipher") } catch (e: Exception) { false }

    fun encrypt(plainJson: String, password: String): String {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(pbkdf2(password.toCharArray(), salt, ITER), "AES"), GCMParameterSpec(128, iv))
        val data = c.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        return JSONObject().apply {
            put("app", "PNote")
            put("format", 2)
            put("cipher", "AES-256-GCM")
            put("kdf", "PBKDF2-HMAC-SHA256")
            put("iter", ITER)
            put("salt", b64(salt))
            put("iv", b64(iv))
            put("data", b64(data))
        }.toString(2)
    }

    fun decrypt(json: String, password: String): String {
        val o = JSONObject(json)
        require(o.optString("app") == "PNote") { "Soubor není záloha PNote" }
        val salt = unb64(o.getString("salt"))
        val iv = unb64(o.getString("iv"))
        val iter = o.optInt("iter", ITER)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(pbkdf2(password.toCharArray(), salt, iter), "AES"), GCMParameterSpec(128, iv))
        return try {
            String(c.doFinal(unb64(o.getString("data"))), Charsets.UTF_8)
        } catch (e: AEADBadTagException) {
            throw IllegalArgumentException("Špatné heslo")
        }
    }
}

/** PIN se neukládá, jen jeho otisk (PBKDF2 se solí). */
object PinHash {
    private const val ITER = 20_000

    fun newSalt(): String = b64(ByteArray(16).also { SecureRandom().nextBytes(it) })

    fun hash(pin: String, salt: String): String = b64(pbkdf2(pin.toCharArray(), unb64(salt), ITER))

    fun matches(pin: String, salt: String, hash: String): Boolean =
        salt.isNotEmpty() && hash.isNotEmpty() &&
            MessageDigest.isEqual(unb64(hash(pin, salt)), unb64(hash))
}
