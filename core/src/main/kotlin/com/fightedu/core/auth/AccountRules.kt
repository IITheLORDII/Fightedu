package com.fightedu.core.auth

import java.util.Locale

/** Kayıt/giriş formu kuralları; hata yoksa ilgili alan null. */
data class RegisterErrors(
    val name: String? = null,
    val email: String? = null,
    val password: String? = null,
    val confirm: String? = null,
) {
    val isValid: Boolean get() = name == null && email == null && password == null && confirm == null
}

object AccountRules {
    /** NIST SP 800-63B: en az 8 karakter; karmaşıklık kuralı yerine yaygın şifreler engellenir. */
    const val MIN_PASSWORD = 8
    const val MAX_PASSWORD = 128
    const val MAX_NAME = 40
    const val MAX_EMAIL = 254

    /** En sık kullanılan / tahmin edilmesi en kolay şifreler (küçük harfe çevrilerek karşılaştırılır). */
    private val COMMON_PASSWORDS = setOf(
        "12345678", "123456789", "1234567890", "12341234", "11111111", "00000000", "87654321", "12121212",
        "password", "password1", "passw0rd", "qwertyui", "qwerty123", "qwertyuiop", "1q2w3e4r", "1qaz2wsx",
        "abc12345", "abcd1234", "iloveyou", "sunshine", "football", "baseball", "superman", "trustno1",
        "asdfghjk", "zxcvbnm1", "aaaaaaaa", "sifre123", "şifre123", "sifresifre", "parola123", "galatasaray",
        "fenerbahce", "besiktas", "fightedu", "fightedu1", "boks1234", "boxing123",
    )
    private val EMAIL = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$")

    fun normalizeEmail(email: String): String = email.trim().lowercase(Locale.ROOT)

    fun normalizeName(name: String): String = name.trim().replace(Regex("\\s+"), " ")

    fun nameError(name: String): String? {
        val n = normalizeName(name)
        return when {
            n.isEmpty() -> "Adını yaz."
            n.length > MAX_NAME -> "Ad en fazla $MAX_NAME karakter olabilir."
            else -> null
        }
    }

    fun emailError(email: String): String? {
        val e = normalizeEmail(email)
        return when {
            e.isEmpty() -> "E-posta adresini yaz."
            e.length > MAX_EMAIL || !EMAIL.matches(e) -> "Geçerli bir e-posta adresi yaz (ör. ad@ornek.com)."
            else -> null
        }
    }

    /** Yeni şifre kuralları (kayıt). Girişte yalnızca boş olmaması aranır; eski hesapların şifreleri geçerli kalır. */
    fun passwordError(password: String, email: String? = null): String? = when {
        password.isEmpty() -> "Şifre belirle."
        password.isBlank() -> "Şifre yalnızca boşluktan oluşamaz."
        password.length < MIN_PASSWORD -> "Şifre en az $MIN_PASSWORD karakter olmalı."
        password.length > MAX_PASSWORD -> "Şifre en fazla $MAX_PASSWORD karakter olabilir."
        password.lowercase(Locale.ROOT) in COMMON_PASSWORDS || password.toSet().size == 1 ->
            "Bu şifre çok kolay tahmin edilir; daha özgün bir şifre seç."
        email != null && password.equals(normalizeEmail(email), ignoreCase = true) -> "Şifren e-postanla aynı olamaz."
        email != null && password.equals(normalizeEmail(email).substringBefore("@"), ignoreCase = true) ->
            "Şifren e-postanın bir parçası olamaz."
        else -> null
    }

    /** Giriş formunda şifre alanı (boş ya da aşırı uzun olamaz). */
    fun loginPasswordError(password: String): String? = when {
        password.isEmpty() -> "Şifreni yaz."
        password.length > MAX_PASSWORD -> "E-posta ya da şifre hatalı."
        else -> null
    }

    fun confirmError(password: String, confirm: String): String? =
        if (confirm != password) "Şifreler aynı değil." else null

    fun validateRegister(name: String, email: String, password: String, confirm: String) = RegisterErrors(
        name = nameError(name),
        email = emailError(email),
        password = passwordError(password, email),
        confirm = confirmError(password, confirm),
    )

    /** Ad soyadın baş harfleri (avatar için), ör. "Ali Veli" -> "AV". */
    fun initials(name: String): String {
        val parts = normalizeName(name).split(" ").filter { it.isNotEmpty() }
        return parts.take(2).joinToString("") { it.first().uppercase(Locale.forLanguageTag("tr-TR")) }.ifEmpty { "?" }
    }
}
