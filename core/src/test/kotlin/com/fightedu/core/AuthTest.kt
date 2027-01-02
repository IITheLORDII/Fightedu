package com.fightedu.core

import com.fightedu.core.auth.AccountRules
import com.fightedu.core.auth.LoginThrottle
import com.fightedu.core.auth.PasswordHasher
import com.fightedu.core.auth.StoredPassword
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthTest {
    @Test
    fun `şifre özeti doğrulanır, yanlış şifre ve bozuk kayıt reddedilir`() {
        val stored = PasswordHasher.create("gizli123", iterations = 1_000)
        assertEquals(1_000, stored.iterations)
        assertTrue(PasswordHasher.verify("gizli123", stored))
        assertFalse(PasswordHasher.verify("gizli124", stored))
        assertFalse(PasswordHasher.verify("gizli123", stored.copy(salt = "!!")))
        assertFalse("iterasyon değiştirilirse eşleşmez", PasswordHasher.verify("gizli123", stored.copy(iterations = 1_001)))
        assertFalse("geçersiz iterasyon", PasswordHasher.verify("gizli123", stored.copy(iterations = 0)))
        assertFalse("aşırı iterasyon reddedilir", PasswordHasher.verify("gizli123", stored.copy(iterations = Int.MAX_VALUE)))
        val other = PasswordHasher.create("gizli123", iterations = 1_000)
        assertNotEquals("tuz her seferinde farklı", stored.salt, other.salt)
        assertNotEquals(stored.hash, other.hash)
        assertFalse(PasswordHasher.verify("x", StoredPassword("", "", 1_000)))
    }

    @Test
    fun `eski iterasyonlu özetler yenilenmeli, yeniler değil`() {
        val legacy = StoredPassword("aGFzaA==", "dHV6", PasswordHasher.LEGACY_ITERATIONS)
        assertTrue(PasswordHasher.needsRehash(legacy))
        assertFalse(PasswordHasher.needsRehash(legacy.copy(iterations = PasswordHasher.ITERATIONS)))
        // varsayılan iterasyon sayısı eski kayıtlarla uyumlu (veritabanındaki eski satırlar)
        assertEquals(PasswordHasher.LEGACY_ITERATIONS, StoredPassword("a", "b").iterations)
    }

    @Test
    fun `kayıt formu kuralları`() {
        assertTrue(AccountRules.validateRegister("Ali Veli", " Ali@Ornek.com ", "Yumruk-2026", "Yumruk-2026").isValid)
        val bad = AccountRules.validateRegister("  ", "ali@", "123", "124")
        assertNotNull(bad.name)
        assertNotNull(bad.email)
        assertNotNull(bad.password)
        assertNotNull(bad.confirm)
        assertNull(AccountRules.emailError("ad.soyad+fight@mail.co.uk"))
        assertNotNull(AccountRules.emailError("ad soyad@mail.com"))
        assertNotNull(AccountRules.emailError("a".repeat(250) + "@mail.com"))
        assertEquals("ali@ornek.com", AccountRules.normalizeEmail(" Ali@Ornek.COM "))
        assertEquals("İA", AccountRules.initials("ilker  akın"))
        assertEquals("?", AccountRules.initials(" "))
    }

    @Test
    fun `zayıf şifreler reddedilir`() {
        assertNotNull("boşluk", AccountRules.passwordError("        "))
        assertNotNull("kısa", AccountRules.passwordError("Ab1-xyz"))
        assertNotNull("çok uzun", AccountRules.passwordError("a1".repeat(65)))
        assertNotNull("yaygın", AccountRules.passwordError("12345678"))
        assertNotNull("yaygın, büyük harfle", AccountRules.passwordError("PASSWORD1"))
        assertNotNull("tek karakter", AccountRules.passwordError("zzzzzzzzzz"))
        assertNotNull("e-postayla aynı", AccountRules.passwordError("ali@ornek.com", "Ali@Ornek.com"))
        assertNotNull("e-postanın adı", AccountRules.passwordError("aliveli42", "aliveli42@ornek.com"))
        assertNull(AccountRules.passwordError("sol direk sağ kroşe"))
        assertNull(AccountRules.passwordError("Yumruk-2026", "ali@ornek.com"))
        // giriş: eski 6 karakterli şifreler hâlâ yazılabilir
        assertNull(AccountRules.loginPasswordError("123456"))
        assertNotNull(AccountRules.loginPasswordError(""))
        assertNotNull(AccountRules.loginPasswordError("x".repeat(AccountRules.MAX_PASSWORD + 1)))
    }

    @Test
    fun `hatalı girişler artan bekleme süresiyle kilitlenir`() {
        val throttle = LoginThrottle(freeAttempts = 3, baseLockMs = 1_000, maxLockMs = 8_000)
        var state: LoginThrottle.State? = null
        val now = 1_000_000L
        repeat(3) {
            state = throttle.onFailure(state, now)
            assertEquals("ilk denemeler serbest", 0, throttle.remainingLockMs(state, now))
        }
        state = throttle.onFailure(state, now)
        assertEquals(1_000, throttle.remainingLockMs(state, now))
        assertEquals(0, throttle.remainingLockMs(state, now + 1_000))
        state = throttle.onFailure(state, now)
        assertEquals("ikiye katlanır", 2_000, throttle.remainingLockMs(state, now))
        repeat(10) { state = throttle.onFailure(state, now) }
        assertEquals("en fazla", 8_000, throttle.remainingLockMs(state, now))
        assertEquals("saat geri alınsa da üst sınır", 8_000, throttle.remainingLockMs(state, now - 1_000_000))
        assertEquals(0, throttle.remainingLockMs(null, now))
    }

    @Test
    fun `kilit durumu saklanıp geri okunur, bozuk veri yok sayılır`() {
        val s = LoginThrottle.State(7, 123_456)
        assertEquals(s, LoginThrottle.State.decode(s.encode()))
        assertNull(LoginThrottle.State.decode(null))
        assertNull(LoginThrottle.State.decode("x:1"))
        assertNull(LoginThrottle.State.decode("-1:5"))
        assertNull(LoginThrottle.State.decode("1:2:3"))
        assertEquals("1 sn", LoginThrottle.formatWait(10))
        assertEquals("30 sn", LoginThrottle.formatWait(30_000))
        assertEquals("2 dk", LoginThrottle.formatWait(61_000))
    }
}
