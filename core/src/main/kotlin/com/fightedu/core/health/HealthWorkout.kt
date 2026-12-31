package com.fightedu.core.health

/**
 * Sağlık platformuna (Android'de Health Connect; Samsung Health oradan okur) yazılacak egzersiz türü.
 * Platforma özgü sabitlere uygulama modülünde çevrilir.
 */
enum class HealthActivity { BOXING, MARTIAL_ARTS, HIGH_INTENSITY_INTERVAL_TRAINING, STRETCHING }

/** Tamamlanmış bir antrenmanın sağlık uygulamasına aktarılacak özeti. */
data class HealthWorkout(
    /** Kayıt kimliği: aynı antrenman ikinci kez yazılırsa kopya oluşmaz, kayıt güncellenir. */
    val clientId: String,
    val activity: HealthActivity,
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val zoneOffsetSeconds: Int,
) {
    init {
        require(endEpochMs > startEpochMs) { "bitiş başlangıçtan sonra olmalı" }
    }

    val durationSeconds: Long get() = (endEpochMs - startEpochMs) / 1000
}

object HealthMapping {
    /** Bundan kısa seanslar (ör. adımları atlayarak bitirilen) sağlık verisine yazılmaz. */
    const val MIN_ACTIVE_SECONDS = 60

    fun activityFor(sportId: String, restDay: Boolean): HealthActivity = when {
        restDay -> HealthActivity.STRETCHING
        sportId == "boxing" -> HealthActivity.BOXING
        sportId in MARTIAL_ARTS -> HealthActivity.MARTIAL_ARTS
        else -> HealthActivity.HIGH_INTENSITY_INTERVAL_TRAINING
    }

    fun shouldRecord(activeSeconds: Int): Boolean = activeSeconds >= MIN_ACTIVE_SECONDS

    /** Sağlık uygulamasında görünen başlık, ör. "FightEdu · Boks · Gün 3/30". */
    fun title(sportName: String, label: String): String = listOf("FightEdu", sportName, label)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
        .take(MAX_TITLE)

    private val MARTIAL_ARTS = setOf("kickboxing", "wrestling", "taekwondo")
    private const val MAX_TITLE = 100
}
