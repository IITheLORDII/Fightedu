package com.fightedu.core

import com.fightedu.core.health.HealthActivity
import com.fightedu.core.health.HealthMapping
import com.fightedu.core.health.HealthWorkout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthTest {
    @Test
    fun `her dal uygun egzersiz türüne eşlenir`() {
        assertEquals(HealthActivity.BOXING, HealthMapping.activityFor("boxing", restDay = false))
        for (id in listOf("kickboxing", "wrestling", "taekwondo")) {
            assertEquals(id, HealthActivity.MARTIAL_ARTS, HealthMapping.activityFor(id, restDay = false))
        }
        assertEquals(HealthActivity.HIGH_INTENSITY_INTERVAL_TRAINING, HealthMapping.activityFor("general", restDay = false))
        assertEquals(HealthActivity.STRETCHING, HealthMapping.activityFor("boxing", restDay = true))
        // içerikteki tüm dallar eşleniyor (yeni dal eklenirse bilinçli karar verilsin)
        for (sport in TestContent.library.sports) HealthMapping.activityFor(sport.id, restDay = false)
    }

    @Test
    fun `çok kısa seanslar sağlık verisi sayılmaz`() {
        assertFalse(HealthMapping.shouldRecord(0))
        assertFalse(HealthMapping.shouldRecord(HealthMapping.MIN_ACTIVE_SECONDS - 1))
        assertTrue(HealthMapping.shouldRecord(HealthMapping.MIN_ACTIVE_SECONDS))
    }

    @Test
    fun `başlık kısa ve okunur`() {
        assertEquals("FightEdu · Boks · Gün 3/30", HealthMapping.title("Boks", "Gün 3/30"))
        assertEquals("FightEdu · Gün 3/30", HealthMapping.title("", "Gün 3/30"))
        assertTrue(HealthMapping.title("Boks", "x".repeat(500)).length <= 100)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `bitiş başlangıçtan önce olamaz`() {
        HealthWorkout("id", HealthActivity.BOXING, "t", startEpochMs = 2_000, endEpochMs = 2_000, zoneOffsetSeconds = 0)
    }

    @Test
    fun `süre saniye olarak hesaplanır`() {
        val w = HealthWorkout("id", HealthActivity.BOXING, "t", startEpochMs = 0, endEpochMs = 1_800_000, zoneOffsetSeconds = 10_800)
        assertEquals(1_800, w.durationSeconds)
    }
}
