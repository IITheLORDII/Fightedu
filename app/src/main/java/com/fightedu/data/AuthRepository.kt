package com.fightedu.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.fightedu.core.auth.AccountRules
import com.fightedu.core.auth.LoginThrottle
import com.fightedu.core.auth.PasswordHasher
import com.fightedu.core.auth.StoredPassword
import com.fightedu.data.db.AppDatabase
import com.fightedu.data.db.UserEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/** Oturumdaki kullanıcı (arayüz için; şifre bilgisi taşımaz). */
data class User(val id: Long, val name: String, val email: String?, val isGuest: Boolean) {
    val initials: String get() = AccountRules.initials(name)
}

/** Kayıt/giriş sonucu; hata varsa hangi alana ait olduğu. */
sealed interface AuthResult {
    data class Success(val user: User) : AuthResult

    data class Failure(val field: Field, val message: String) : AuthResult

    enum class Field { NAME, EMAIL, PASSWORD, GENERAL }
}

/** Hatalı giriş sayaçları (e-postanın özetiyle; e-posta düz metin tutulmaz). Uygulama kapansa da sürer. */
class LoginAttemptStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("auth_throttle", Context.MODE_PRIVATE)

    fun get(email: String): LoginThrottle.State? = LoginThrottle.State.decode(prefs.getString(key(email), null))

    fun put(email: String, state: LoginThrottle.State) {
        prefs.edit().putString(key(email), state.encode()).apply()
    }

    fun clear(email: String) {
        prefs.edit().remove(key(email)).apply()
    }

    private fun key(email: String): String = MessageDigest.getInstance("SHA-256")
        .digest(email.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

/**
 * Cihazdaki yerel hesaplar: kayıt, giriş, misafir, misafiri hesaba çevirme ve çıkış.
 * Hesaplar yalnızca bu telefonda tutulur (sunucu yok); şifreler PBKDF2 ile özetlenir.
 * Art arda hatalı girişler artan sürelerle kilitlenir ([LoginThrottle]).
 */
class AuthRepository(
    private val db: AppDatabase,
    private val session: SessionStore,
    private val attempts: LoginAttemptStore,
    private val throttle: LoginThrottle = LoginThrottle(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val users = db.userDao()

    @OptIn(ExperimentalCoroutinesApi::class)
    val currentUser: Flow<User?> = session.userId.flatMapLatest { id ->
        if (id == null) flowOf(null) else users.observe(id).map { it?.toUser() }
    }

    suspend fun register(name: String, email: String, password: String): AuthResult {
        val cleanName = AccountRules.normalizeName(name)
        val cleanEmail = AccountRules.normalizeEmail(email)
        AccountRules.nameError(cleanName)?.let { return AuthResult.Failure(AuthResult.Field.NAME, it) }
        AccountRules.emailError(cleanEmail)?.let { return AuthResult.Failure(AuthResult.Field.EMAIL, it) }
        AccountRules.passwordError(password, cleanEmail)?.let { return AuthResult.Failure(AuthResult.Field.PASSWORD, it) }
        if (users.findByEmail(cleanEmail) != null) {
            return AuthResult.Failure(AuthResult.Field.EMAIL, EMAIL_TAKEN)
        }
        val stored = withContext(Dispatchers.Default) { PasswordHasher.create(password) }
        val guest = session.current?.let { users.get(it) }?.takeIf { it.isGuest }
        return try {
            val user = if (guest != null) {
                // misafir hesaba dönüşür: ilerlemesi ve dal seçimi korunur
                guest.copy(
                    name = cleanName, email = cleanEmail, passwordHash = stored.hash, passwordSalt = stored.salt,
                    passwordIterations = stored.iterations, isGuest = false,
                ).also { users.update(it) }
            } else {
                val entity = UserEntity(
                    name = cleanName, email = cleanEmail, passwordHash = stored.hash, passwordSalt = stored.salt,
                    passwordIterations = stored.iterations, isGuest = false, createdAt = clock(),
                )
                entity.copy(id = users.insert(entity))
            }
            session.set(user.id)
            AuthResult.Success(user.toUser())
        } catch (_: SQLiteConstraintException) {
            AuthResult.Failure(AuthResult.Field.EMAIL, EMAIL_TAKEN)
        }
    }

    suspend fun login(email: String, password: String): AuthResult {
        val cleanEmail = AccountRules.normalizeEmail(email)
        AccountRules.emailError(cleanEmail)?.let { return AuthResult.Failure(AuthResult.Field.EMAIL, it) }
        AccountRules.loginPasswordError(password)?.let { return AuthResult.Failure(AuthResult.Field.PASSWORD, it) }

        val locked = throttle.remainingLockMs(attempts.get(cleanEmail), clock())
        if (locked > 0) {
            return AuthResult.Failure(
                AuthResult.Field.GENERAL,
                "Çok fazla hatalı deneme. ${LoginThrottle.formatWait(locked)} sonra tekrar dene.",
            )
        }

        val user = users.findByEmail(cleanEmail)
        val stored = user?.let { u ->
            val hash = u.passwordHash ?: return@let null
            val salt = u.passwordSalt ?: return@let null
            StoredPassword(hash, salt, u.passwordIterations)
        }
        val ok = withContext(Dispatchers.Default) {
            if (stored != null) {
                PasswordHasher.verify(password, stored)
            } else {
                // hesap yoksa da aynı süre harcansın: yanıt süresinden e-postanın kayıtlı olup olmadığı anlaşılmasın
                PasswordHasher.verify(password, DUMMY)
                false
            }
        }
        if (user == null || !ok) {
            attempts.put(cleanEmail, throttle.onFailure(attempts.get(cleanEmail), clock()))
            return AuthResult.Failure(AuthResult.Field.GENERAL, "E-posta ya da şifre hatalı.")
        }
        attempts.clear(cleanEmail)
        if (stored != null && PasswordHasher.needsRehash(stored)) {
            // eski (zayıf) özet: doğru şifreyle girildiği anda güncel güçte yeniden özetlenir
            val fresh = withContext(Dispatchers.Default) { PasswordHasher.create(password) }
            users.update(user.copy(passwordHash = fresh.hash, passwordSalt = fresh.salt, passwordIterations = fresh.iterations))
        }
        dropGuest()
        session.set(user.id)
        return AuthResult.Success(user.toUser())
    }

    suspend fun continueAsGuest(): User {
        session.current?.let { id -> users.get(id)?.takeIf { it.isGuest }?.let { return it.toUser() } }
        val entity = UserEntity(name = "Sporcu", email = null, passwordHash = null, passwordSalt = null,
            isGuest = true, createdAt = clock())
        val id = users.insert(entity)
        session.set(id)
        return entity.copy(id = id).toUser()
    }

    suspend fun rename(name: String): String? {
        val id = session.current ?: return "Oturum yok."
        AccountRules.nameError(name)?.let { return it }
        val user = users.get(id) ?: return "Hesap bulunamadı."
        users.update(user.copy(name = AccountRules.normalizeName(name)))
        return null
    }

    /** Oturumdaki kullanıcı misafir mi (girişte misafir ilerlemesinin silineceğini uyarmak için)? */
    suspend fun isGuestSession(): Boolean = session.current?.let { users.get(it)?.isGuest } == true

    /** Çıkış; misafirin cihazdaki verisi silinir (geri dönüş yolu olmadığı için). */
    suspend fun logout() {
        dropGuest()
        session.clear()
    }

    private suspend fun dropGuest() {
        val id = session.current ?: return
        val user = users.get(id) ?: return
        if (!user.isGuest) return
        db.withTransaction {
            db.progressDao().clearUser(id)
            db.activityDao().clearUser(id)
            db.workoutDao().clearUser(id)
            db.planDao().delete(id)
            users.delete(id)
        }
    }

    private fun UserEntity.toUser() = User(id, name, email, isGuest)

    private companion object {
        const val EMAIL_TAKEN = "Bu e-posta ile zaten bir hesap var. Giriş yapmayı dene."

        /** Var olmayan hesaplar için sahte özet (yalnızca süre eşitlemek için; hiçbir şifreyle eşleşmez). */
        val DUMMY = StoredPassword(
            hash = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            salt = "AAAAAAAAAAAAAAAAAAAAAA==",
            iterations = PasswordHasher.ITERATIONS,
        )
    }
}
