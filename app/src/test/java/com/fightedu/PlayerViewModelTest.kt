package com.fightedu

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fightedu.core.domain.Step
import com.fightedu.core.model.Block
import com.fightedu.core.model.BlockKind
import com.fightedu.core.model.BlockMode
import com.fightedu.core.model.Move
import com.fightedu.core.model.MoveCategory
import com.fightedu.data.CoachSettings
import com.fightedu.ui.player.PlayerViewModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerViewModelTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val quiet = CoachSettings(voice = false, vibration = false)

    private val move = Move(
        id = "gen_squat", sport = "general", name = "Squat", category = MoveCategory.CONDITIONING, level = 1,
        description = "", steps = listOf("Çömel"), mistakes = emptyList(),
    )
    private val block = Block(BlockKind.CONDITIONING, "Deneme", BlockMode.ROUND, rounds = 2, work = 30, rest = 10, moves = listOf(move.id))
    private val steps = listOf(
        Step.Work(0, block, 1, 2, move, 1, 1, 30, null, emptyList()),
        Step.Work(0, block, 2, 2, move, 1, 1, 30, null, emptyList()),
    )

    @Test
    fun `bitiş sonucu yalnızca bir kez verilir, yeniden oluşturulunca tekrar verilmez`() {
        val saved = SavedStateHandle()
        val vm = PlayerViewModel(app, saved)
        vm.setup(1, steps, quiet, null)
        assertNull("bitmeden sonuç yok", vm.takeResult())
        vm.next()
        vm.next()
        assertTrue(vm.ui.value.finished)
        assertNotNull(vm.takeResult())
        assertNull("ikinci kez verilmez (ekran döndürme)", vm.takeResult())

        // süreç ölümü / yeniden oluşturma: aynı kayıtlı durumla yeni ViewModel
        val restored = PlayerViewModel(app, saved)
        restored.setup(1, steps, quiet, null)
        assertTrue(restored.ui.value.finished)
        assertNull("geri yüklenen bitmiş antrenman yeniden kaydedilmez", restored.takeResult())
    }

    @Test
    fun `yeni antrenman navigasyonun gün argümanına rağmen çalışarak başlar`() {
        // oynatıcı rotası "player/{day}": SavedStateHandle içinde "day" argümanı hazır gelir
        val vm = PlayerViewModel(app, SavedStateHandle(mapOf("day" to 1)))
        vm.setup(1, steps, quiet, null)
        assertFalse("yeni antrenman duraklatılmış açılmamalı", vm.ui.value.paused)
        assertFalse(vm.ui.value.finished)
    }

    @Test
    fun `arka plana geçince antrenman duraklar`() {
        val vm = PlayerViewModel(app, SavedStateHandle())
        vm.setup(1, steps, quiet, null)
        assertFalse(vm.ui.value.paused)
        vm.onBackground()
        assertTrue(vm.ui.value.paused)
        assertTrue(vm.ui.value.autoPaused)
        vm.togglePause()
        assertFalse(vm.ui.value.paused)
        assertFalse(vm.ui.value.autoPaused)
    }
}
