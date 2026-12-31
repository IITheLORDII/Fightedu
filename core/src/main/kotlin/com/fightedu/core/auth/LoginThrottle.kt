package com.fightedu.core.auth

/**
 * Hatalı giriş denemelerinde artan bekleme (kaba kuvvet denemelerini yavaşlatır).
 * İlk [freeAttempts] hata serbest; sonrasında her hatada bekleme [baseLockMs]'den başlayıp ikiye katlanır,
 * en fazla [maxLockMs]. Başarılı girişte durum silinir. Saf mantık: saklama ve saat dışarıdan verilir.
 */
class LoginThrottle(
    private val freeAttempts: Int = 5,
    private val baseLockMs: Long = 30_000,
    private val maxLockMs: Long = 15 * 60_000,
) {
    /** Bir e-postanın durumu: art arda hatalı deneme sayısı ve kilidin açılacağı an (epoch ms). */
    data class State(val failures: Int = 0, val lockedUntil: Long = 0) {
        fun encode(): String = "$failures:$lockedUntil"

        companion object {
            fun decode(text: String?): State? {
                val parts = text?.split(":") ?: return null
                if (parts.size != 2) return null
                val failures = parts[0].toIntOrNull() ?: return null
                val until = parts[1].toLongOrNull() ?: return null
                return if (failures < 0 || until < 0) null else State(failures, until)
            }
        }
    }

    /** Kilidin bitmesine kalan süre (ms); kilit yoksa 0. Saat geri alınmışsa kilit en fazla [maxLockMs] sürer. */
    fun remainingLockMs(state: State?, now: Long): Long {
        if (state == null) return 0
        return (state.lockedUntil - now).coerceIn(0, maxLockMs)
    }

    fun onFailure(state: State?, now: Long): State {
        val failures = (state?.failures ?: 0) + 1
        val over = failures - freeAttempts
        if (over <= 0) return State(failures, 0)
        val lock = (baseLockMs shl (over - 1).coerceAtMost(20)).coerceAtMost(maxLockMs)
        return State(failures, now + lock)
    }

    companion object {
        /** Kullanıcıya gösterilecek bekleme süresi, ör. "45 sn" ya da "3 dk". */
        fun formatWait(ms: Long): String {
            val sec = ((ms + 999) / 1000).coerceAtLeast(1)
            return if (sec < 60) "$sec sn" else "${(sec + 59) / 60} dk"
        }
    }
}
