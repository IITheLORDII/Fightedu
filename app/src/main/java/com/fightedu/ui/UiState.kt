package com.fightedu.ui

import com.fightedu.coach.CoachVoice
import com.fightedu.core.content.ContentLibrary
import com.fightedu.core.domain.ChallengeProgress
import com.fightedu.core.domain.Maintenance
import com.fightedu.core.domain.ProgressTracker
import com.fightedu.core.domain.TrainingPlanner
import com.fightedu.core.model.Sport
import com.fightedu.core.model.TrainingDay
import com.fightedu.core.model.TrainingProgram
import com.fightedu.core.voice.VoiceScript
import com.fightedu.data.CoachSettings
import com.fightedu.data.ReminderSettings
import com.fightedu.data.TrainingRepository
import com.fightedu.data.User
import com.fightedu.health.HealthAvailability
import java.time.LocalDate

/** Sağlık bağlantısı (Health Connect → Samsung Health vb.) arayüz durumu. */
data class HealthUi(
    val availability: HealthAvailability = HealthAvailability.UNSUPPORTED,
    /** Kullanıcı aktarımı açtı. */
    val enabled: Boolean = false,
    /** Health Connect'te yazma izni var. */
    val permitted: Boolean = false,
    val pending: Int = 0,
    /** Son izin isteği reddedildi. */
    val denied: Boolean = false,
) {
    /** Antrenmanlar şu anda otomatik aktarılıyor. */
    val active: Boolean get() = availability == HealthAvailability.AVAILABLE && enabled && permitted
}

data class UiState(
    val isLoading: Boolean = true,
    val content: ContentLibrary? = null,
    val planner: TrainingPlanner? = null,
    val user: User? = null,
    val sportId: String? = null,
    val completedKeys: Set<String> = emptySet(),
    val activityDays: Set<Long> = emptySet(),
    /** Dal -> tamamlanan meydan okuma günü (dal seçim kartlarında). */
    val sportProgress: Map<String, Int> = emptyMap(),
    val reminder: ReminderSettings = ReminderSettings(false, TrainingRepository.DEFAULT_REMINDER_HOUR),
    val coach: CoachSettings = CoachSettings(),
    val health: HealthUi = HealthUi(),
    val voice: VoiceScript? = null,
    val recordedClips: Set<String> = emptySet(),
    val error: String? = null,
) {
    /** Antrenman gününün ([day] = programın gün numarası) ses planı. */
    fun workoutVoice(day: Int): CoachVoice? {
        val v = voice ?: return null
        val cues = sportId?.let { v.workout(it, day) } ?: return null
        return CoachVoice(v.manifest, cues, recordedClips)
    }

    /** Meydan okumanın [challengeDay]. günündeki (dinlenme) esneme seansının ses planı. */
    fun restVoice(challengeDay: Int): CoachVoice? {
        val v = voice ?: return null
        val cues = sportId?.let { v.restDay(it, challengeDay) } ?: return null
        return CoachVoice(v.manifest, cues, recordedClips)
    }

    val sport: Sport? get() = sportId?.let { content?.sport(it) }
    val program: TrainingProgram? get() = sportId?.let { content?.program(it) }
    val completedDays: Set<Int> get() = ProgressTracker.daysFromKeys(completedKeys)
    val challenge: ChallengeProgress? by lazy {
        program?.let { ChallengeProgress(it, completedKeys, activityDays, LocalDate.now()) }
    }

    /** Bakım modu (30 gün bittiyse): sıradaki antrenman ve haftalık durum. */
    val maintenance: MaintenanceUi? by lazy {
        val p = program ?: return@lazy null
        if (challenge?.isFinished != true) return@lazy null
        val next = Maintenance.next(p, completedKeys) ?: return@lazy null
        MaintenanceUi(
            next = next,
            done = Maintenance.doneCount(completedKeys),
            thisWeek = Maintenance.daysThisWeek(activityDays),
        )
    }

    /** Tamamlanan antrenmanların tahmini toplam süresi (dk). */
    val totalMinutes: Int by lazy {
        val p = program ?: return@lazy 0
        val pl = planner ?: return@lazy 0
        completedDays.sumOf { d -> p.day(d)?.let { pl.estimatedMinutes(it) } ?: 0 }
    }

    fun day(number: Int): TrainingDay? = program?.day(number)
}

/** Bakım modu kartının verisi. */
data class MaintenanceUi(val next: TrainingDay, val done: Int, val thisWeek: Int)
