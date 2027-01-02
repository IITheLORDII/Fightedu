package com.fightedu.ui.player

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.fightedu.coach.Coach
import com.fightedu.coach.CoachVoice
import com.fightedu.core.domain.Callout
import com.fightedu.core.domain.SessionRunner
import com.fightedu.core.domain.SessionRunner.Event
import com.fightedu.core.domain.Step
import com.fightedu.data.CoachSettings
import com.fightedu.data.WorkoutResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Oynatıcı ekranının anlık durumu. */
data class PlayerUi(
    val index: Int = 0,
    val remaining: Int = 0,
    val totalElapsed: Int = 0,
    val paused: Boolean = false,
    val finished: Boolean = false,
    val progress: Float = 0f,
    /** Son verilen koç komutu (ekranda birkaç saniye görünür). */
    val callout: Callout? = null,
    /** Uygulama arka plana geçtiği için otomatik duraklatıldı. */
    val autoPaused: Boolean = false,
)

/**
 * Antrenmanı yürütür: saniyede bir [SessionRunner.tick], olayları sesli koça iletir. Durum
 * [SavedStateHandle]'a yazılır; ekran döndürme / süreç ölümü sonrası kaldığı yerden devam eder.
 * Tamamlanma sonucu yalnızca bir kez verilir ([takeResult]); döndürme ya da geri yükleme tekrar kaydetmez.
 */
class PlayerViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val coach = Coach(app)
    private var runner: SessionRunner? = null
    private var ticker: Job? = null
    private var calloutUntil = 0

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    val steps: List<Step> get() = runner?.steps.orEmpty()

    /** İlk çağrıda antrenmanı kurar ve başlatır; sonraki çağrılar (yeniden oluşturma) yalnızca ayarları günceller. */
    fun setup(day: Int, steps: List<Step>, settings: CoachSettings, voice: CoachVoice?) {
        coach.voiceEnabled = settings.voice
        coach.vibrationEnabled = settings.vibration
        if (runner != null) return
        // ses planı oynatıcının adımlarıyla eşleşmiyorsa (içerik değişmiş) kısa anonslara dön
        coach.setVoice(voice?.takeIf { it.cues.steps.size == steps.size })
        val r = SessionRunner(steps)
        runner = r
        if (saved.get<Int>(KEY_DAY) == day) {
            r.restore(
                index = saved.get<Int>(KEY_INDEX) ?: 0,
                remaining = saved.get<Int>(KEY_REMAINING) ?: SessionRunner.durationOf(steps.firstOrNull()),
                elapsedInStep = saved.get<Int>(KEY_ELAPSED_STEP) ?: 0,
                totalElapsed = saved.get<Int>(KEY_TOTAL) ?: 0,
                paused = true,
                finished = saved.get<Boolean>(KEY_FINISHED) ?: false,
            )
        } else {
            saved[KEY_DAY] = day
            saved[KEY_STARTED_AT] = System.currentTimeMillis()
            saved[KEY_REPORTED] = false
            handle(r.start())
        }
        publish()
        ticker = viewModelScope.launch {
            // kaymasız saniye: her tur bir sonraki tam saniyeye kadar bekler (işlem süresi birikmez)
            var next = SystemClock.elapsedRealtime() + TICK_MS
            while (isActive) {
                delay((next - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                val now = SystemClock.elapsedRealtime()
                // süreç uzun süre dondurulduysa (arka plan) kaçırılan saniyeleri koşturma: süre durmuş sayılır
                next = if (now - next > MAX_LAG_MS) now + TICK_MS else next + TICK_MS
                if (r.paused || r.finished) continue
                val events = r.tick()
                handle(events)
            }
        }
    }

    fun togglePause() = act { r ->
        r.togglePause()
        if (r.paused) coach.stop()
        emptyList()
    }

    /** Uygulama arka plana geçti (ekran kilidi, arama, başka uygulama): antrenman duraklatılır. */
    fun onBackground() {
        val r = runner ?: return
        if (r.paused || r.finished) return
        r.togglePause()
        coach.stop()
        publish(autoPaused = true)
    }

    fun next() = act { it.next() }

    fun prev() = act { it.prev() }

    fun addRest(seconds: Int) = act { r ->
        r.addRest(seconds)
        emptyList()
    }

    /**
     * Antrenman bittiyse ve sonucu henüz verilmediyse gerçek süreyi bir kez döndürür. Bitiş durumu kaydedildiğinden
     * ekran döndürülse ya da uygulama yeniden açılsa bile ikinci kez döndürmez.
     */
    fun takeResult(): WorkoutResult? {
        val r = runner ?: return null
        if (!r.finished || saved.get<Boolean>(KEY_REPORTED) == true) return null
        saved[KEY_REPORTED] = true
        val end = saved.get<Long>(KEY_FINISHED_AT) ?: System.currentTimeMillis()
        val start = saved.get<Long>(KEY_STARTED_AT) ?: (end - r.totalElapsed * 1000L)
        return WorkoutResult(startedAtMs = start, endedAtMs = end, activeSeconds = r.totalElapsed)
    }

    private fun act(block: (SessionRunner) -> List<Event>) {
        val r = runner ?: return
        handle(block(r))
    }

    private fun handle(events: List<Event>) {
        val r = runner ?: return
        events.forEach { e ->
            when (e) {
                is Event.Call -> {
                    _ui.value = _ui.value.copy(callout = e.callout)
                    calloutUntil = r.totalElapsed + CALLOUT_VISIBLE
                }
                is Event.StepStarted -> calloutUntil = 0
                Event.Finished -> if (saved.get<Long>(KEY_FINISHED_AT) == null) saved[KEY_FINISHED_AT] = System.currentTimeMillis()
                else -> Unit
            }
        }
        coach.onEvents(events, r.index, r.elapsedInStep)
        publish()
    }

    private fun publish(autoPaused: Boolean = false) {
        val r = runner ?: return
        saved[KEY_INDEX] = r.index
        saved[KEY_REMAINING] = r.remaining
        saved[KEY_ELAPSED_STEP] = r.elapsedInStep
        saved[KEY_TOTAL] = r.totalElapsed
        saved[KEY_FINISHED] = r.finished
        _ui.value = PlayerUi(
            index = r.index,
            remaining = r.remaining,
            totalElapsed = r.totalElapsed,
            paused = r.paused,
            finished = r.finished,
            progress = r.progress,
            callout = _ui.value.callout?.takeIf { r.totalElapsed < calloutUntil },
            autoPaused = r.paused && (autoPaused || _ui.value.autoPaused),
        )
    }

    override fun onCleared() {
        ticker?.cancel()
        coach.release()
    }

    companion object {
        private const val TICK_MS = 1000L
        private const val MAX_LAG_MS = 3000L
        private const val CALLOUT_VISIBLE = 4
        // Önekli: SavedStateHandle, navigasyon argümanlarını da ("day", "n") içerir. Önek olmadan "day" argümanı
        // kayıtlı oturum sanılıyor ve her yeni antrenman "geri yüklenmiş", duraklatılmış olarak açılıyordu.
        private const val KEY_DAY = "player.day"
        private const val KEY_INDEX = "player.index"
        private const val KEY_REMAINING = "player.remaining"
        private const val KEY_ELAPSED_STEP = "player.elapsedStep"
        private const val KEY_TOTAL = "player.total"
        private const val KEY_FINISHED = "player.finished"
        private const val KEY_STARTED_AT = "player.startedAt"
        private const val KEY_FINISHED_AT = "player.finishedAt"
        private const val KEY_REPORTED = "player.reported"
    }
}
