package com.fightedu.ui

import android.app.Application
import android.content.Intent
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fightedu.core.domain.ChallengeCalendar
import com.fightedu.core.domain.ChallengeProgress
import com.fightedu.core.domain.Maintenance
import com.fightedu.core.domain.ProgressTracker
import com.fightedu.core.health.HealthMapping
import com.fightedu.data.AuthResult
import com.fightedu.data.CoachSettings
import com.fightedu.data.ReminderSettings
import com.fightedu.data.TrainingRepository
import com.fightedu.data.User
import com.fightedu.data.WorkoutResult
import com.fightedu.data.db.UserPlanEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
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
import kotlinx.coroutines.withTimeoutOrNull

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


/** Dal seçildikten sonra ekran durumunun güncellenmesi için beklenecek en uzun süre. */
private const val SELECT_SPORT_TIMEOUT_MS = 5_000L

/** Biten antrenman kaydedilirken kullanıcı/dal durumunun yüklenmesi için beklenecek en uzun süre. */
private const val STATE_READY_TIMEOUT_MS = 15_000L

private const val TAG = "MainViewModel"

class MainViewModel(app: Application, private val deps: MainDependencies) : AndroidViewModel(app) {
    /** Uygulamanın varsayılan ViewModel fabrikası bu kurucuyu kullanır. */
    constructor(app: Application) : this(app, MainDependencies.from(app))

    private val repo = deps.repo
    private val auth = deps.auth
    private val healthSync = deps.healthSync
    private val health = HealthController(
        scope = viewModelScope,
        platform = deps.health,
        repo = repo,
        sync = healthSync,
        userId = { userId },
        active = { state.value.health.active },
    )

    private val contentFlow = flow {
        // ses planları da arka planda yüklensin (oynatıcı açılırken beklemesin)
        deps.voice()
        deps.recordedClips()
        emit(deps.content() to deps.planner())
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

    val state: StateFlow<UiState> = combine(contentFlow, userData, health.status) { (content, planner), data, hs ->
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
            voice = deps.voice(),
            recordedClips = deps.recordedClips(),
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

    private val userId: Long? get() = deps.currentUserId()

    init {
        // Hatırlatıcı, oturumdaki kullanıcının ayarını izler: giriş/çıkış ya da kullanıcı değişince doğru kurulur.
        viewModelScope.launch {
            state.filter { !it.isLoading }
                .map { s -> s.reminder.hour.takeIf { s.user != null && s.sportId != null && s.reminder.enabled } }
                .distinctUntilChanged()
                .collect { hour ->
                    if (hour != null) deps.reminders.schedule(hour) else deps.reminders.cancel()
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
            deps.reminders.cancel()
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

    /** 30 gün sonrası bakım antrenmanı bitti: sıradaki bakım anahtarıyla kaydedilir (meydan okumaya karışmaz). */
    fun completeMaintenance(day: Int, result: WorkoutResult) =
        complete({ s -> Maintenance.nextKey(s.completedKeys) }, restDay = false, result) { s ->
            "Bakım antrenmanı" + (s.day(day)?.title?.let { " · $it" } ?: "")
        }

    /**
     * Biten antrenmanı kaydeder. Oynatıcı sonucu yalnızca bir kez verir, bu yüzden sonuç burada kaybolmamalı:
     * uygulama yeniden açılıp oynatıcı geri yüklendiğinde kullanıcı/dal durumu henüz gelmemiş olabilir (beklenir),
     * ve kayıt ekran kapansa bile yarıda kesilmez.
     */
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

    // -- sağlık bağlantısı (ayrıntılar HealthController'da) ----------------------------------------
    /** Health Connect'in durumu ve izni yeniden okunur (açılışta, uygulamaya dönüldüğünde, izin sonrası). */
    fun refreshHealth() = health.refresh()

    fun onHealthGranted() = health.onGranted()

    fun onHealthDenied() = health.onDenied()

    /** Aktarımı kapatır ve verilen izni geri alır (yazılmış kayıtlar Health Connect'te kalır). */
    fun disconnectHealth() = health.disconnect()

    fun healthSettingsIntent(): Intent? = health.settingsIntent()
}
