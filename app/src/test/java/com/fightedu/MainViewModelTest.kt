package com.fightedu

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fightedu.core.content.ContentLibrary
import com.fightedu.core.domain.ChallengeCalendar
import com.fightedu.core.domain.ChallengeProgress
import com.fightedu.core.domain.ProgressTracker
import com.fightedu.core.domain.TrainingPlanner
import com.fightedu.core.health.HealthWorkout
import com.fightedu.data.AuthRepository
import com.fightedu.data.HealthSyncRepository
import com.fightedu.data.LoginAttemptStore
import com.fightedu.data.ReminderSettings
import com.fightedu.data.SessionStore
import com.fightedu.data.TrainingRepository
import com.fightedu.data.WorkoutResult
import com.fightedu.data.db.AppDatabase
import com.fightedu.health.HealthAvailability
import com.fightedu.health.HealthPlatform
import com.fightedu.reminders.ReminderControl
import com.fightedu.ui.MainDependencies
import com.fightedu.ui.MainViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class MainViewModelTest {
    private class FakeHealth : HealthPlatform {
        var availability = HealthAvailability.AVAILABLE
        var permitted = false
        val written = mutableListOf<HealthWorkout>()
        var revoked = false

        override fun availability() = availability
        override suspend fun hasPermission() = permitted
        override suspend fun write(workouts: List<HealthWorkout>): Set<String> {
            written += workouts
            return workouts.map { it.clientId }.toSet()
        }
        override suspend fun revokePermissions() { revoked = true; permitted = false }
        override fun manageDataIntent(): Intent? = null
    }

    private class FakeReminders : ReminderControl {
        val log = mutableListOf<String>()
        override fun schedule(hour: Int) { log += "schedule:$hour" }
        override fun cancel() { log += "cancel" }
    }

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var session: SessionStore
    private lateinit var repo: TrainingRepository
    private lateinit var auth: AuthRepository
    private val health = FakeHealth()
    private val reminders = FakeReminders()
    private lateinit var vm: MainViewModel
    private val store = ViewModelStore()

    private val content: ContentLibrary by lazy {
        ContentLibrary.load { path -> app.assets.open(path).bufferedReader().use { it.readText() } }
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        session = SessionStore(app).also { it.clear() }
        repo = TrainingRepository(db)
        auth = AuthRepository(db, session, LoginAttemptStore(app))
        val deps = MainDependencies(
            content = { content },
            planner = { TrainingPlanner(content) },
            voice = { null },
            recordedClips = { emptySet() },
            repo = repo,
            auth = auth,
            healthSync = HealthSyncRepository(db, health),
            health = health,
            reminders = reminders,
            currentUserId = { session.current },
        )
        // ViewModelStore üzerinden kurulur ki test sonunda viewModelScope düzgün kapansın
        vm = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(app, deps) as T
        })[MainViewModel::class.java]
    }

    @After
    fun tearDown() {
        store.clear()
        shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    /** viewModelScope ana iş parçacığında, Room arka planda çalışır: koşul sağlanana kadar ikisini de ilerletir. */
    private fun waitFor(timeoutMs: Long = 10_000, what: String = "koşul", cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(20)
        }
        throw AssertionError("$what gerçekleşmedi")
    }

    private fun guestWithSport(sport: String = "boxing", hour: Int = 19) {
        var done = false
        vm.continueAsGuest { done = true }
        waitFor(what = "misafir oturumu") { done && vm.state.value.user != null }
        var selected = false
        vm.selectSport(sport, ReminderSettings(enabled = true, hour = hour)) { selected = true }
        waitFor(what = "dal seçimi") { selected }
    }

    @Test
    fun `dal seçilince geri çağrı geldiğinde ekran durumu hazırdır ve hatırlatıcı kurulur`() {
        guestWithSport(hour = 19)
        // geri çağrı anında durum güncel olmalı (aksi hâlde ana sayfa kullanıcıyı dal seçimine atıyordu)
        val s = vm.state.value
        assertEquals("boxing", s.sportId)
        assertNotNull(s.challenge)
        waitFor(what = "hatırlatıcı") { "schedule:19" in reminders.log }
    }

    @Test
    fun `biten antrenman günü tamamlar ve sağlık günlüğüne yazılır`() {
        guestWithSport()
        val now = System.currentTimeMillis()
        vm.completeWorkout(1, WorkoutResult(startedAtMs = now - 30 * 60_000, endedAtMs = now, activeSeconds = 1_700))
        waitFor(what = "gün 1 tamamlandı") { ProgressTracker.keyOf(1) in vm.state.value.completedKeys }
        waitFor(what = "bekleyen aktarım") { vm.state.value.health.pending == 1 }
        assertTrue("izin yokken sağlık platformuna yazılmaz", health.written.isEmpty())
    }

    @Test
    fun `sağlık izni verilince bekleyen antrenmanlar aktarılır, bağlantı kesilince izin geri alınır`() {
        guestWithSport()
        val now = System.currentTimeMillis()
        vm.completeWorkout(1, WorkoutResult(startedAtMs = now - 30 * 60_000, endedAtMs = now, activeSeconds = 1_700))
        waitFor(what = "bekleyen aktarım") { vm.state.value.health.pending == 1 }
        health.permitted = true
        vm.onHealthGranted()
        waitFor(what = "aktarım") { health.written.size == 1 && vm.state.value.health.pending == 0 }
        assertTrue(vm.state.value.health.active)
        vm.disconnectHealth()
        waitFor(what = "bağlantı kesildi") { health.revoked && !vm.state.value.health.enabled }
    }

    @Test
    fun `30 gün bitince bakım antrenmanı ayrı anahtarla kaydedilir`() {
        guestWithSport()
        val id = session.current!!
        runBlocking {
            (1..24).forEach { repo.markCompleted(id, "boxing", ProgressTracker.keyOf(it)) }
            (1..ChallengeCalendar.LENGTH).filter { ChallengeCalendar.isRest(it) }
                .forEach { repo.markCompleted(id, "boxing", ChallengeProgress.restKey(it)) }
        }
        waitFor(what = "meydan okuma bitti") { vm.state.value.challenge?.isFinished == true }
        val m = vm.state.value.maintenance
        assertNotNull(m)
        assertEquals(13, m!!.next.day)
        val now = System.currentTimeMillis()
        vm.completeMaintenance(m.next.day, WorkoutResult(now - 40 * 60_000, now, 2_400))
        waitFor(what = "bakım kaydı") { "maint_1" in vm.state.value.completedKeys }
        assertEquals("30/30 sayımı bozulmaz", 30, vm.state.value.challenge!!.doneCount)
        assertEquals(14, vm.state.value.maintenance!!.next.day)
    }

    @Test
    fun `çıkışta hatırlatıcı iptal edilir ve oturum kapanır`() {
        guestWithSport()
        var out = false
        vm.logout { out = true }
        waitFor(what = "çıkış") { out && vm.state.value.user == null }
        assertTrue(reminders.log.contains("cancel"))
        assertNull(session.current)
    }
}
