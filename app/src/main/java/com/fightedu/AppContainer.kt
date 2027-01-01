package com.fightedu

import android.content.Context
import com.fightedu.core.content.ContentLibrary
import com.fightedu.core.domain.TrainingPlanner
import com.fightedu.core.voice.VoiceScript
import com.fightedu.data.AuthRepository
import com.fightedu.data.HealthSyncRepository
import com.fightedu.data.LoginAttemptStore
import com.fightedu.data.SessionStore
import com.fightedu.data.TrainingRepository
import com.fightedu.data.db.AppDatabase
import com.fightedu.health.HealthConnectGateway

/** Basit manuel bağımlılık kabı. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val content: ContentLibrary by lazy {
        ContentLibrary.load { path -> appContext.assets.open(path).bufferedReader().use { it.readText() } }
    }

    val planner: TrainingPlanner by lazy { TrainingPlanner(content) }

    /** Sesli koçun rauntlara özel metinleri ve ses planları (assets/voice); yoksa null. */
    val voice: VoiceScript? by lazy {
        VoiceScript.load(content.sports.map { it.id }) { path ->
            runCatching { appContext.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
        }
    }

    /**
     * Ses kaydı olan cümlelerin kimlikleri. Kaydı olmayan cümleleri (ör. metni yeni değişmiş olanlar) cihazın
     * konuşma motoru okur; hiç kayıt yoksa hepsini.
     */
    val recordedClips: Set<String> by lazy {
        val dir = VoiceScript.clipAsset("x").substringBeforeLast('/')
        runCatching { appContext.assets.list(dir).orEmpty() }.getOrDefault(emptyArray())
            .filter { it.endsWith(".ogg") }
            .mapTo(HashSet()) { it.removeSuffix(".ogg") }
    }

    private val database: AppDatabase by lazy { AppDatabase.create(appContext) }

    val session: SessionStore by lazy { SessionStore(appContext) }

    val repository: TrainingRepository by lazy { TrainingRepository(database) }

    val auth: AuthRepository by lazy { AuthRepository(database, session, LoginAttemptStore(appContext)) }

    /** Health Connect (Samsung Health ve diğer sağlık uygulamaları buradan okur). */
    val healthConnect: HealthConnectGateway by lazy { HealthConnectGateway(appContext) }

    val healthSync: HealthSyncRepository by lazy { HealthSyncRepository(database, healthConnect) }
}
