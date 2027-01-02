package com.fightedu.core.domain

import com.fightedu.core.model.TrainingDay
import com.fightedu.core.model.TrainingProgram
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Bakım modu: 30 günlük meydan okuma bittikten sonra haftada [PER_WEEK] antrenmanla seviyeyi korumak.
 * Antrenmanlar programın ikinci yarısından (ileri evreler) sırayla ve döngüyle seçilir; yeni içerik ya da ses
 * gerekmez. Her bakım antrenmanı "maint_<sıra>" anahtarıyla saklanır; meydan okuma ilerlemesine karışmaz.
 */
object Maintenance {
    const val PER_WEEK = 3
    private const val PREFIX = "maint_"

    fun isKey(key: String): Boolean = key.startsWith(PREFIX)

    /** Tamamlanan bakım antrenmanı sayısı. */
    fun doneCount(keys: Set<String>): Int = keys.count(::isKey)

    /** Bakım antrenmanlarının seçildiği günler: programın ikinci yarısı (ör. 24 günlük programda 13–24). */
    fun pool(program: TrainingProgram): List<TrainingDay> {
        val days = program.days.sortedBy { it.day }
        return days.drop(days.size / 2).ifEmpty { days }
    }

    /** Sıradaki bakım antrenmanı (döngüsel). */
    fun next(program: TrainingProgram, keys: Set<String>): TrainingDay? {
        val pool = pool(program)
        if (pool.isEmpty()) return null
        return pool[doneCount(keys) % pool.size]
    }

    /** Sıradaki bakım antrenmanı tamamlanınca saklanacak anahtar. */
    fun nextKey(keys: Set<String>): String = PREFIX + (doneCount(keys) + 1)

    /** Bu takvim haftasında (pazartesi–pazar) antrenman yapılan gün sayısı. */
    fun daysThisWeek(activityDays: Set<Long>, today: LocalDate = LocalDate.now()): Int {
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toEpochDay()
        val sunday = monday + 6
        return activityDays.count { it in monday..sunday }
    }

    /** Bu haftanın hedefi tamamlandı mı? */
    fun weekGoalMet(activityDays: Set<Long>, today: LocalDate = LocalDate.now()): Boolean =
        daysThisWeek(activityDays, today) >= PER_WEEK
}
