package com.fightedu.ui

import android.app.Application
import com.fightedu.appContainer
import com.fightedu.core.content.ContentLibrary
import com.fightedu.core.domain.TrainingPlanner
import com.fightedu.core.voice.VoiceScript
import com.fightedu.data.AuthRepository
import com.fightedu.data.HealthSyncRepository
import com.fightedu.data.TrainingRepository
import com.fightedu.health.HealthPlatform
import com.fightedu.reminders.ReminderControl
import com.fightedu.reminders.WorkManagerReminders

/**
 * Ana ekranların ihtiyaç duyduğu her şey. Uygulamada [AppContainer]'dan gelir; testlerde bellek içi veritabanı
 * ve sahte sağlık platformu / hatırlatıcıyla kurulur.
 */
class MainDependencies(
    val content: () -> ContentLibrary,
    val planner: () -> TrainingPlanner,
    val voice: () -> VoiceScript?,
    val recordedClips: () -> Set<String>,
    val repo: TrainingRepository,
    val auth: AuthRepository,
    val healthSync: HealthSyncRepository,
    val health: HealthPlatform,
    val reminders: ReminderControl,
    /** Oturumdaki kullanıcı kimliği. */
    val currentUserId: () -> Long?,
) {
    companion object {
        fun from(app: Application): MainDependencies {
            val c = app.appContainer
            return MainDependencies(
                content = { c.content },
                planner = { c.planner },
                voice = { c.voice },
                recordedClips = { c.recordedClips },
                repo = c.repository,
                auth = c.auth,
                healthSync = c.healthSync,
                health = c.healthConnect,
                reminders = WorkManagerReminders(app),
                currentUserId = { c.session.current },
            )
        }
    }
}
