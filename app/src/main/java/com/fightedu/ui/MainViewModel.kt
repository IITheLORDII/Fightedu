package com.fightedu.ui

import android.app.Application
import android.util.Log
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fightedu.appContainer
import com.fightedu.coach.CoachVoice
import com.fightedu.core.content.ContentLibrary
import com.fightedu.core.domain.ChallengeCalendar
import com.fightedu.core.domain.ChallengeProgress
import com.fightedu.core.domain.Maintenance
import com.fightedu.core.domain.ProgressTracker
import com.fightedu.core.domain.TrainingPlanner
import com.fightedu.core.health.HealthMapping
import com.fightedu.core.model.Sport
import com.fightedu.core.model.TrainingDay
import com.fightedu.core.model.TrainingProgram
import com.fightedu.core.voice.VoiceScript
import com.fightedu.data.AuthResult
import com.fightedu.data.CoachSettings
import com.fightedu.data.ReminderSettings
import com.fightedu.data.TrainingRepository
import com.fightedu.data.User
import com.fightedu.data.WorkoutResult
import com.fightedu.data.db.UserPlanEntity
import com.fightedu.health.HealthAvailability
import com.fightedu.reminders.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/** Oturumdaki kullanıcının verisi (kullanıcı yoksa boş). */
private data class UserData(
    val user: User? = null,
    val plan: UserPlanEntity? = null,
    val completedKeys: Set<String> = emptySet(),
    val activityDays: Set<Long> = emptySet(),
    val sportProgress: Map<String, Int> = emptyMap(),
    /** Sağlık uygulamasına henüz aktarılmamış antrenman sayısı. */
    val healthPending: Int = 0,
)

/** Cihazdaki Health Connect durumu (kullanıcıdan bağımsız). */
private data class HealthStatus(
    val availability: HealthAvailability = HealthAvailability.UNSUPPORTED,
    val permitted: Boolean = false,
    val denied: Boolean = false,
)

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

/** Dal seçildikten sonra ekran durumunun güncellenmesi için beklenecek en uzun süre. */
private const val SELECT_SPORT_TIMEOUT_MS = 5_000L

/** Biten antrenman kaydedilirken kullanıcı/dal durumunun yüklenmesi için beklenecek en uzun süre. */
private const val STATE_READY_TIMEOUT_MS = 15_000L

private const val TAG = "MainViewModel"

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app.appContainer
    private val repo = container.repository
    private val auth = container.auth
    private val healthSync = container.healthSync
    private val healthConnect = container.healthConnect
    private val healthStatus = MutableStateFlow(HealthStatus())

    private val contentFlow = flow {
        // ses planları da arka planda yüklensin (oynatıcı açılırken beklemesin)
        container.voice
        container.recordedClips
        emit(container.content to container.planner)
    }.flowOn(Dispatchers.IO)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val userData: Flow<UserData> = auth.currentUser.flatMapLatest { user ->
        if (user == null) {
            flowOf(UserData())
        } else {
            repo.plan(user.id).flatMapLatest { plan ->
                val keys = plan?.let { repo.completedKeys(user.id, it.sportId) } ?: flowOf(emptySet())
                combine(
                    keys, repo.activityDays(user.id), repo.sportProgress(user.id), healthSync.pendingCount(user.id),
                ) { k, a, sp, pending ->
                    UserData(user, plan, k, a, sp, pending)
                }
            }
        }
    }

    val state: StateFlow<UiState> = combine(contentFlow, userData, healthStatus) { (content, planner), data, hs ->
        val plan = data.plan
        UiState(
            isLoading = false,
            content = content,
            planner = planner,
            user = data.user,
            sportId = plan?.sportId?.takeIf { content.program(it) != null },
            completedKeys = data.completedKeys,
            activityDays = data.activityDays,
            sportProgress = data.sportProgress,
            voice = container.voice,
            recordedClips = container.recordedClips,
            reminder = ReminderSettings(plan?.reminderEnabled ?: false,
                plan?.reminderHour ?: TrainingRepository.DEFAULT_REMINDER_HOUR),
            coach = CoachSettings(plan?.voiceCoach ?: true, plan?.vibration ?: true),
            health = HealthUi(
                availability = hs.availability,
                enabled = plan?.healthSync ?: false,
                permitted = hs.permitted,
                pending = data.healthPending,
                denied = hs.denied,
            ),
        )
    }.catch { e ->
        emit(UiState(isLoading = false, error = e.message ?: e.toString()))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    private val userId: Long? get() = container.session.current

    init {
        // Hatırlatıcı, oturumdaki kullanıcının ayarını izler: giriş/çıkış ya da kullanıcı değişince doğru kurulur.
        viewModelScope.launch {
            state.filter { !it.isLoading }
                .map { s -> s.reminder.hour.takeIf { s.user != null && s.sportId != null && s.reminder.enabled } }
                .distinctUntilChanged()
                .collect { hour ->
                    if (hour != null) ReminderScheduler.schedule(app, hour) else ReminderScheduler.cancel(app)
                }
        }
        // Aktarım açık ve izin varken bekleyen antrenmanlar otomatik gönderilir (yeni antrenman, izin, açılış).
        viewModelScope.launch {
            state.filter { !it.isLoading }
                .map { s -> Triple(s.user?.id, s.health.active, s.health.pending > 0) }
                .distinctUntilChanged()
                .collect { (id, active, pending) -> if (id != null && active && pending) healthSync.syncPending(id) }
        }
        refreshHealth()
    }

    // -- hesap ------------------------------------------------------------------------------------
    fun register(name: String, email: String, password: String, onResult: (AuthResult) -> Unit) {
        viewModelScope.launch { onResult(auth.register(name, email, password)) }
    }

    fun login(email: String, password: String, onResult: (AuthResult) -> Unit) {
        viewModelScope.launch { onResult(auth.login(email, password)) }
    }

    fun continueAsGuest(onDone: () -> Unit) {
        viewModelScope.launch {
            auth.continueAsGuest()
            onDone()
        }
    }

    fun rename(name: String, onResult: (String?) -> Unit) {
        viewModelScope.launch { onResult(auth.rename(name)) }
    }

    fun logout(onDone: () -> Unit) {
        viewModelScope.launch {
            ReminderScheduler.cancel(getApplication())
            auth.logout()
            onDone()
        }
    }

    // -- meydan okuma -----------------------------------------------------------------------------
    fun selectSport(sportId: String, reminder: ReminderSettings, onDone: () -> Unit = {}) {
        val id = userId ?: return
        viewModelScope.launch {
            repo.selectSport(id, sportId, reminder)
            // veritabanına yazıldı ama ekran durumu akıştan biraz sonra güncellenir; beklenmezse ana sayfa
            // "dal yok" görüp kullanıcıyı yeniden dal seçimine atar
            withTimeoutOrNull(SELECT_SPORT_TIMEOUT_MS) {
                state.first { it.sportId == sportId && it.sport != null && it.challenge != null }
            }
            onDone()
        }
    }

    /** Antrenman günü ([day] = programın antrenman günü numarası) elle tamamlandı / geri alındı. */
    fun setDayCompleted(day: Int, completed: Boolean) = setKey(ProgressTracker.keyOf(day), completed)

    /** Meydan okumanın [number]. günü (dinlenme) elle tamamlandı / geri alındı. */
    fun setRestCompleted(number: Int, completed: Boolean) = setKey(ChallengeProgress.restKey(number), completed)

    /**
     * Oynatıcıyla bitirilen antrenman günü: gün tamamlanır ve gerçek süresi antrenman günlüğüne yazılır
     * (sağlık aktarımı açıksa oradan Health Connect'e gider).
     */
    fun completeWorkout(day: Int, result: WorkoutResult) =
        complete({ ProgressTracker.keyOf(day) }, restDay = false, result) { s ->
            "Gün ${ChallengeCalendar.challengeDayOf(day)}/${ChallengeCalendar.LENGTH}" +
                (s.day(day)?.title?.let { " · $it" } ?: "")
        }

    /** Dinlenme gününün esneme seansı oynatıcıyla bitirildi. */
    fun completeRestSession(number: Int, result: WorkoutResult) =
        complete({ ChallengeProgress.restKey(number) }, restDay = true, result) {
            "Gün $number/${ChallengeCalendar.LENGTH} · Dinlenme esnemesi"
        }

    /**
     * Biten antrenmanı kaydeder. Oynatıcı sonucu yalnızca bir kez verir, bu yüzden sonuç burada kaybolmamalı:
     * uygulama yeniden açılıp oynatıcı geri yüklendiğinde kullanıcı/dal durumu henüz gelmemiş olabilir (beklenir),
     * ve kayıt ekran kapansa bile yarıda kesilmez.
     */
    /** 30 gün sonrası bakım antrenmanı bitti: sıradaki bakım anahtarıyla kaydedilir (meydan okumaya karışmaz). */
    fun completeMaintenance(day: Int, result: WorkoutResult) =
        complete({ s -> Maintenance.nextKey(s.completedKeys) }, restDay = false, result) { s ->
            "Bakım antrenmanı" + (s.day(day)?.title?.let { " · $it" } ?: "")
        }

    private fun complete(
        key: (UiState) -> String,
        restDay: Boolean,
        result: WorkoutResult,
        label: (UiState) -> String,
    ) {
        viewModelScope.launch {
            val s = withTimeoutOrNull(STATE_READY_TIMEOUT_MS) {
                state.first { !it.isLoading && it.user != null && it.sportId != null }
            } ?: run {
                Log.w(TAG, "antrenman kaydedilemedi: kullanıcı ya da dal yüklenmedi")
                return@launch
            }
            val id = s.user!!.id
            val sport = s.sportId!!
            val k = key(s)
            withContext(NonCancellable) {
                repo.markCompleted(id, sport, k)
                healthSync.record(id, sport, k, HealthMapping.title(s.sport?.name.orEmpty(), label(s)), restDay, result)
            }
        }
    }

    private fun setKey(key: String, completed: Boolean) {
        val id = userId ?: return
        val sport = state.value.sportId ?: return
        viewModelScope.launch {
            if (completed) repo.markCompleted(id, sport, key) else repo.unmarkCompleted(id, sport, key)
        }
    }

    fun restartChallenge() {
        val id = userId ?: return
        val sport = state.value.sportId ?: return
        viewModelScope.launch { repo.restartSport(id, sport) }
    }

    // -- ayarlar ----------------------------------------------------------------------------------
    fun setReminder(enabled: Boolean, hour: Int) {
        val id = userId ?: return
        viewModelScope.launch { repo.setReminder(id, enabled, hour) }
    }

    fun setCoach(settings: CoachSettings) {
        val id = userId ?: return
        viewModelScope.launch { repo.setCoach(id, settings) }
    }

    // -- sağlık bağlantısı ------------------------------------------------------------------------
    /** Health Connect'in durumu ve izni yeniden okunur (açılışta, uygulamaya dönüldüğünde, izin sonrası). */
    fun refreshHealth() {
        viewModelScope.launch {
            val availability = healthConnect.availability()
            val permitted = availability == HealthAvailability.AVAILABLE && healthConnect.hasPermission()
            healthStatus.value = healthStatus.value.copy(availability = availability, permitted = permitted)
            val id = userId
            if (id != null && state.value.health.active) healthSync.syncPending(id)
        }
    }

    /** Tek izin verildi (ya da zaten vardı): aktarım açılır, bekleyen antrenmanlar gönderilir. */
    fun onHealthGranted() {
        val id = userId ?: return
        healthStatus.value = healthStatus.value.copy(permitted = true, denied = false)
        viewModelScope.launch {
            repo.setHealthSync(id, true)
            refreshHealth()
        }
    }

    fun onHealthDenied() {
        healthStatus.value = healthStatus.value.copy(denied = true)
        refreshHealth()
    }

    /** Aktarımı kapatır ve verilen izni geri alır (yazılmış kayıtlar Health Connect'te kalır). */
    fun disconnectHealth() {
        val id = userId ?: return
        viewModelScope.launch {
            repo.setHealthSync(id, false)
            healthConnect.revokePermissions()
            healthStatus.value = healthStatus.value.copy(denied = false)
            refreshHealth()
        }
    }

    fun healthSettingsIntent(): Intent? = healthConnect.manageDataIntent()
}
