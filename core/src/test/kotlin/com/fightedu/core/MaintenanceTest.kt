package com.fightedu.core

import com.fightedu.core.domain.ChallengeProgress
import com.fightedu.core.domain.Maintenance
import com.fightedu.core.domain.ProgressTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MaintenanceTest {
    private val program = TestContent.library.program("boxing")!!

    @Test
    fun `bakım antrenmanları programın ikinci yarısından sırayla ve döngüyle seçilir`() {
        val pool = Maintenance.pool(program).map { it.day }
        assertEquals((13..24).toList(), pool)
        assertEquals(13, Maintenance.next(program, emptySet())!!.day)
        val done = (1..12).map { "maint_$it" }.toSet()
        assertEquals("12 antrenmandan sonra başa döner", 13, Maintenance.next(program, done)!!.day)
        assertEquals(15, Maintenance.next(program, setOf("maint_1", "maint_2"))!!.day)
        assertEquals("maint_3", Maintenance.nextKey(setOf("maint_1", "maint_2")))
    }

    @Test
    fun `bakım anahtarları meydan okuma ilerlemesini etkilemez`() {
        val keys = (1..24).map { ProgressTracker.keyOf(it) }.toSet() +
            (1..30).filter { com.fightedu.core.domain.ChallengeCalendar.isRest(it) }.map { ChallengeProgress.restKey(it) } +
            setOf("maint_1", "maint_2")
        val progress = ChallengeProgress(program, keys)
        assertTrue(progress.isFinished)
        assertEquals(30, progress.doneCount)
        assertEquals(2, Maintenance.doneCount(keys))
    }

    @Test
    fun `haftalık hedef pazartesi-pazar takvim haftasına göre sayılır`() {
        val wednesday = LocalDate.of(2027, 1, 6)
        val days = setOf(
            LocalDate.of(2027, 1, 3).toEpochDay(), // önceki haftanın pazarı: sayılmaz
            LocalDate.of(2027, 1, 4).toEpochDay(), // pazartesi
            LocalDate.of(2027, 1, 6).toEpochDay(), // çarşamba
        )
        assertEquals(2, Maintenance.daysThisWeek(days, wednesday))
        assertFalse(Maintenance.weekGoalMet(days, wednesday))
        assertTrue(Maintenance.weekGoalMet(days + LocalDate.of(2027, 1, 5).toEpochDay(), wednesday))
    }
}
