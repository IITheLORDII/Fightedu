package com.fightedu.data

import com.fightedu.core.health.HealthMapping
import com.fightedu.core.health.HealthWorkout
import com.fightedu.data.db.AppDatabase
import com.fightedu.data.db.WorkoutSessionEntity
import com.fightedu.health.HealthRecordWriter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** Oynatıcıdan gelen gerçek antrenman süresi (duraklatmalar hariç). */
data class WorkoutResult(val startedAtMs: Long, val endedAtMs: Long, val activeSeconds: Int)

/**
 * Tamamlanan antrenmanların günlüğü ve sağlık uygulamasına (Health Connect → Samsung Health vb.) aktarımı.
 * Her antrenman önce cihazdaki günlüğe yazılır; aktarım açıksa ve izin varsa bekleyenler gönderilir.
 * İzin sonradan verilirse ya da bir yazma başarısız olursa bekleyenler bir sonraki eşitlemede gider.
 */
class HealthSyncRepository(db: AppDatabase, private val gateway: HealthRecordWriter) {
    private val sessions = db.workoutDao()
    private val mutex = Mutex()

    fun pendingCount(userId: Long): Flow<Int> = sessions.observeUnsyncedCount(userId)

    /** Antrenmanı günlüğe ekler; çok kısa (ör. adımları atlayarak bitirilen) seanslar sağlık verisi sayılmaz. */
    suspend fun record(
        userId: Long,
        sportId: String,
        sessionKey: String,
        title: String,
        restDay: Boolean,
        result: WorkoutResult,
    ): Boolean {
        if (!HealthMapping.shouldRecord(result.activeSeconds)) return false
        val end = result.endedAtMs
        // duraklatmalar düşülmüş süre; başlangıç bitişten önce olmalı
        val start = (end - result.activeSeconds * 1000L).coerceAtMost(end - 1000)
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(end)).totalSeconds
        sessions.insert(
            WorkoutSessionEntity(
                userId = userId,
                sportId = sportId,
                sessionKey = sessionKey,
                title = title,
                startedAt = start,
                endedAt = end,
                activeSeconds = result.activeSeconds,
                zoneOffsetSeconds = offset,
                restDay = restDay,
                clientId = "fightedu-" + UUID.randomUUID().toString(),
            ),
        )
        return true
    }

    /** Bekleyen antrenmanları gönderir; gönderilen sayısını döndürür (izin yoksa 0). */
    suspend fun syncPending(userId: Long): Int = mutex.withLock {
        val pending = sessions.unsynced(userId)
        if (pending.isEmpty() || !gateway.hasPermission()) return@withLock 0
        val workouts = pending.map { it.toHealthWorkout() }
        val written = gateway.write(workouts)
        val ids = pending.filter { it.clientId in written }.map { it.id }
        if (ids.isNotEmpty()) sessions.markSynced(ids)
        ids.size
    }

    private fun WorkoutSessionEntity.toHealthWorkout() = HealthWorkout(
        clientId = clientId,
        activity = HealthMapping.activityFor(sportId, restDay),
        title = title,
        startEpochMs = startedAt,
        endEpochMs = endedAt,
        zoneOffsetSeconds = zoneOffsetSeconds,
    )
}
