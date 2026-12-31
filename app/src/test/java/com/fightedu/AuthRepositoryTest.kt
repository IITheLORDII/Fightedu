package com.fightedu

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fightedu.core.auth.LoginThrottle
import com.fightedu.core.auth.PasswordHasher
import com.fightedu.data.AuthRepository
import com.fightedu.data.AuthResult
import com.fightedu.data.LoginAttemptStore
import com.fightedu.data.SessionStore
import com.fightedu.data.db.AppDatabase
import com.fightedu.data.db.CompletedSessionEntity
import com.fightedu.data.db.UserEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var session: SessionStore
    private lateinit var auth: AuthRepository
    private var now = 1_000_000L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        session = SessionStore(context)
        session.clear()
        auth = AuthRepository(
            db, session, LoginAttemptStore(context),
            throttle = LoginThrottle(freeAttempts = 5, baseLockMs = 30_000, maxLockMs = 15 * 60_000),
            clock = { now },
        )
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `kayıt ve giriş, şifre düz metin saklanmaz`() = runBlocking {
        val r = auth.register("Ali Veli", "Ali@Ornek.com", "sol direk sag krose")
        assertTrue(r is AuthResult.Success)
        val row = requireNotNull(db.userDao().findByEmail("ali@ornek.com"))
        assertEquals(PasswordHasher.ITERATIONS, row.passwordIterations)
        assertFalse(row.passwordHash!!.contains("sol direk"))
        auth.logout()
        assertNull(session.current)
        assertTrue(auth.login("ali@ornek.com", "sol direk sag krose") is AuthResult.Success)
        assertEquals(row.id, session.current)
    }

    @Test
    fun `zayıf şifreyle kayıt reddedilir`() = runBlocking {
        val r = auth.register("Ali", "ali@ornek.com", "12345678")
        assertTrue(r is AuthResult.Failure && r.field == AuthResult.Field.PASSWORD)
        assertNull(db.userDao().findByEmail("ali@ornek.com"))
    }

    @Test
    fun `art arda hatalı girişler kilitlenir, doğru şifre de kilit bitene kadar beklemeli`() = runBlocking {
        auth.register("Ali", "ali@ornek.com", "sol direk sag krose")
        auth.logout()
        repeat(5) { assertTrue(auth.login("ali@ornek.com", "yanlis-sifre-$it") is AuthResult.Failure) }
        // 6. hata kilidi başlatır
        auth.login("ali@ornek.com", "yanlis-sifre-6")
        val locked = auth.login("ali@ornek.com", "sol direk sag krose")
        assertTrue(locked is AuthResult.Failure && locked.message.contains("Çok fazla"))
        now += 30_000
        assertTrue(auth.login("ali@ornek.com", "sol direk sag krose") is AuthResult.Success)
        // başarılı giriş sayacı sıfırlar
        auth.logout()
        assertTrue(auth.login("ali@ornek.com", "yanlis") is AuthResult.Failure)
        assertTrue(auth.login("ali@ornek.com", "sol direk sag krose") is AuthResult.Success)
    }

    @Test
    fun `var olmayan hesapla aynı genel hata döner`() = runBlocking {
        val r = auth.login("yok@ornek.com", "herhangi-bir-sifre")
        assertTrue(r is AuthResult.Failure && r.field == AuthResult.Field.GENERAL && r.message == "E-posta ya da şifre hatalı.")
    }

    @Test
    fun `eski (60 000 iterasyonlu) özet ilk girişte güçlendirilir`() = runBlocking {
        val legacy = PasswordHasher.create("eskisifre", PasswordHasher.LEGACY_ITERATIONS)
        val id = db.userDao().insert(
            UserEntity(name = "Eski", email = "eski@ornek.com", passwordHash = legacy.hash, passwordSalt = legacy.salt,
                isGuest = false, createdAt = 1, passwordIterations = legacy.iterations),
        )
        // eski kurallarla (6 karakter) belirlenmiş şifreler hâlâ geçerli
        assertTrue(auth.login("eski@ornek.com", "eskisifre") is AuthResult.Success)
        val row = requireNotNull(db.userDao().get(id))
        assertEquals(PasswordHasher.ITERATIONS, row.passwordIterations)
        assertNotEquals(legacy.hash, row.passwordHash)
        auth.logout()
        assertTrue(auth.login("eski@ornek.com", "eskisifre") is AuthResult.Success)
    }

    @Test
    fun `misafir hesaba dönüşünce ilerlemesi korunur`() = runBlocking {
        val guest = auth.continueAsGuest()
        db.progressDao().insert(CompletedSessionEntity(guest.id, "boxing", "day_1", 1))
        val r = auth.register("Ali", "ali@ornek.com", "sol direk sag krose")
        assertTrue(r is AuthResult.Success)
        assertEquals(guest.id, (r as AuthResult.Success).user.id)
        assertFalse(r.user.isGuest)
        assertEquals(listOf("day_1"), db.progressDao().keys(guest.id, "boxing"))
    }

    @Test
    fun `misafir çıkış yapınca verisi silinir`() = runBlocking {
        val guest = auth.continueAsGuest()
        db.progressDao().insert(CompletedSessionEntity(guest.id, "boxing", "day_1", 1))
        auth.logout()
        assertNull(db.userDao().get(guest.id))
        assertTrue(db.progressDao().keys(guest.id, "boxing").isEmpty())
    }
}
