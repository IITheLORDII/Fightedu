package com.fightedu

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fightedu.core.health.HealthActivity
import com.fightedu.core.health.HealthWorkout
import com.fightedu.data.HealthSyncRepository
import com.fightedu.data.WorkoutResult
import com.fightedu.data.db.AppDatabase
import com.fightedu.health.HealthRecordWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HealthSyncRepositoryTest {
    private class FakeWriter : HealthRecordWriter {
        var permitted = true
        var failing = false
        val written = mutableListOf<HealthWorkout>()

        override suspend fun hasPermission() = permitted

        override suspend fun write(workouts: List<HealthWorkout>): Set<String> {
            if (failing) return emptySet()
            written += workouts
            return workouts.map { it.clientId }.toSet()
        }
    }

    private lateinit var db: AppDatabase
    private val writer = FakeWriter()
    private lateinit var sync: HealthSyncRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        sync = HealthSyncRepository(db, writer)
    }

    @After
    fun tearDown() = db.close()

    private val result = WorkoutResult(startedAtMs = 1_000_000, endedAtMs = 3_000_000, activeSeconds = 1_800)

    @Test
    fun `antrenman günlüğe yazılır ve izin varsa bir kez aktarılır`() = runBlocking {
        assertTrue(sync.record(1, "boxing", "day_1", "FightEdu · Boks · Gün 1/30", restDay = false, result))
        assertEquals(1, sync.pendingCount(1).first())
        assertEquals(1, sync.syncPending(1))
        assertEquals(0, sync.pendingCount(1).first())
        val w = writer.written.single()
        assertEquals(HealthActivity.BOXING, w.activity)
        assertEquals(3_000_000, w.endEpochMs)
        // duraklatmalar hariç gerçek süre: 30 dk
        assertEquals(1_800, w.durationSeconds)
        // tekrar eşitleme kopya göndermez
        assertEquals(0, sync.syncPending(1))
        assertEquals(1, writer.written.size)
    }

    @Test
    fun `izin yoksa ya da yazma başarısızsa antrenman bekler, sonra gider`() = runBlocking {
        sync.record(1, "wrestling", "day_2", "t", restDay = false, result)
        sync.record(1, "wrestling", "rest_5", "t", restDay = true, result)
        writer.permitted = false
        assertEquals(0, sync.syncPending(1))
        writer.permitted = true
        writer.failing = true
        assertEquals(0, sync.syncPending(1))
        assertEquals(2, sync.pendingCount(1).first())
        writer.failing = false
        assertEquals(2, sync.syncPending(1))
        assertEquals(listOf(HealthActivity.MARTIAL_ARTS, HealthActivity.STRETCHING), writer.written.map { it.activity })
        assertEquals("her kaydın kimliği farklı", 2, writer.written.map { it.clientId }.toSet().size)
    }

    @Test
    fun `çok kısa seanslar ve başka kullanıcıların kayıtları aktarılmaz`() = runBlocking {
        assertFalse(sync.record(1, "boxing", "day_1", "t", restDay = false, result.copy(activeSeconds = 20)))
        sync.record(2, "boxing", "day_1", "t", restDay = false, result)
        assertEquals(0, sync.syncPending(1))
        assertEquals(0, sync.pendingCount(1).first())
        assertEquals(1, sync.pendingCount(2).first())
    }
}
