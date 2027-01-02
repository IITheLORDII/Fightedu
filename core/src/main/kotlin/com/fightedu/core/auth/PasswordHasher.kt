package com.fightedu.core.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Cihazda saklanan şifre: PBKDF2 özeti, tuzu (Base64) ve özetin üretildiği iterasyon sayısı.
 * Şifrenin kendisi hiçbir yerde tutulmaz.
 */
data class StoredPassword(val hash: String, val salt: String, val iterations: Int = PasswordHasher.LEGACY_ITERATIONS)

/**
 * PBKDF2-HMAC-SHA256 ile şifre özeti; doğrulama sabit zamanlı karşılaştırmayla yapılır.
 * Yeni özetler [ITERATIONS] ile üretilir (OWASP 2023 önerisi); eski (daha zayıf) özetler ilk başarılı
 * girişte [needsRehash] ile yenilenir.
 */
object PasswordHasher {
    const val ITERATIONS = 600_000

    /** 1.1 ve öncesinde kullanılan iterasyon sayısı (eski kayıtlar). */
    const val LEGACY_ITERATIONS = 60_000

    /** Bozuk/oynanmış kayıtlarla aşırı uzun hesaplamaya girilmesin. */
    private const val MAX_ITERATIONS = 5_000_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"

    private val random = SecureRandom()

    fun create(password: String, iterations: Int = ITERATIONS): StoredPassword {
        require(iterations in 1..MAX_ITERATIONS) { "geçersiz iterasyon: $iterations" }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        return StoredPassword(encode(derive(password, salt, iterations)), encode(salt), iterations)
    }

    fun verify(password: String, stored: StoredPassword): Boolean {
        if (stored.iterations !in 1..MAX_ITERATIONS) return false
        val salt = runCatching { decode(stored.salt) }.getOrNull() ?: return false
        val expected = runCatching { decode(stored.hash) }.getOrNull() ?: return false
        if (salt.isEmpty() || expected.isEmpty()) return false
        return MessageDigest.isEqual(derive(password, salt, stored.iterations), expected)
    }

    /** Özet güncel güçte değilse true (başarılı girişten sonra yeniden özetlenmeli). */
    fun needsRehash(stored: StoredPassword): Boolean = stored.iterations < ITERATIONS

    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)
}
