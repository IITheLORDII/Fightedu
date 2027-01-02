package com.fightedu.ui

import android.content.Intent
import com.fightedu.data.HealthSyncRepository
import com.fightedu.data.TrainingRepository
import com.fightedu.health.HealthAvailability
import com.fightedu.health.HealthPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Health Connect'in cihazdaki durumu (aktarım ayarı kullanıcının planında saklanır). */
data class HealthStatus(
    val availability: HealthAvailability = HealthAvailability.UNSUPPORTED,
    val permitted: Boolean = false,
    /** Son izin isteği reddedildi. */
    val denied: Boolean = false,
)

/**
 * Sağlık bağlantısının akışı: durumu okur, tek izin verilince aktarımı açar, kapatınca izni geri alır ve
 * bekleyen antrenmanları gönderir. Ekran durumu [status] ile kullanıcının planındaki aktarım ayarından oluşur.
 */
class HealthController(
    private val scope: CoroutineScope,
    private val platform: HealthPlatform,
    private val repo: TrainingRepository,
    private val sync: HealthSyncRepository,
    /** Oturumdaki kullanıcı. */
    private val userId: () -> Long?,
    /** Aktarım şu anda açık mı (ekran durumundan). */
    private val active: () -> Boolean,
) {
    private val _status = MutableStateFlow(HealthStatus())
    val status: StateFlow<HealthStatus> = _status.asStateFlow()

    /** Durum ve izin yeniden okunur (açılışta, uygulamaya dönüldüğünde, izin sonrası). */
    fun refresh() {
        scope.launch {
            val availability = platform.availability()
            val permitted = availability == HealthAvailability.AVAILABLE && platform.hasPermission()
            _status.update { it.copy(availability = availability, permitted = permitted) }
            val id = userId()
            if (id != null && active()) sync.syncPending(id)
        }
    }

    /** Tek izin verildi (ya da zaten vardı): aktarım açılır, bekleyen antrenmanlar gönderilir. */
    fun onGranted() {
        val id = userId() ?: return
        _status.update { it.copy(permitted = true, denied = false) }
        scope.launch {
            repo.setHealthSync(id, true)
            refresh()
        }
    }

    fun onDenied() {
        _status.update { it.copy(denied = true) }
        refresh()
    }

    /** Aktarımı kapatır ve verilen izni geri alır (yazılmış kayıtlar Health Connect'te kalır). */
    fun disconnect() {
        val id = userId() ?: return
        scope.launch {
            repo.setHealthSync(id, false)
            platform.revokePermissions()
            _status.update { it.copy(denied = false) }
            refresh()
        }
    }

    fun settingsIntent(): Intent? = platform.manageDataIntent()
}
