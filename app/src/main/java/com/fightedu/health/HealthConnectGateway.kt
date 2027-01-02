package com.fightedu.health

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import com.fightedu.core.health.HealthActivity
import com.fightedu.core.health.HealthWorkout
import java.time.Instant
import java.time.ZoneOffset

/** Cihazda Health Connect'in durumu. */
enum class HealthAvailability {
    /** Kullanılabilir (Android 14+ sistemde yerleşik; eski sürümlerde uygulama kurulu). */
    AVAILABLE,

    /** Health Connect uygulamasının kurulması / güncellenmesi gerekiyor (Android 9–13). */
    NEEDS_INSTALL,

    /** Bu cihazda desteklenmiyor (ör. Android 8). */
    UNSUPPORTED,
}

/** Sağlık platformuna antrenman yazan taraf (testlerde sahtesiyle değiştirilir). */
interface HealthRecordWriter {
    suspend fun hasPermission(): Boolean

    /** Başarıyla yazılan antrenmanların kimlikleri. */
    suspend fun write(workouts: List<HealthWorkout>): Set<String>
}

/** Sağlık platformunun durumu, izni ve ayarları (testlerde sahtesiyle değiştirilir). */
interface HealthPlatform : HealthRecordWriter {
    fun availability(): HealthAvailability

    /** Verilen izinleri geri alır (yazılmış kayıtlar platformda kalır). */
    suspend fun revokePermissions()

    /** Platformun veri/izin ayarları ekranı; yoksa null. */
    fun manageDataIntent(): Intent?
}

/**
 * Health Connect köprüsü. Uygulama yalnızca tek bir izin ister: egzersiz kaydı yazma
 * ([PERMISSIONS]). Samsung Health, Google Fit/Fitbit ve diğer sağlık uygulamaları bu kayıtları
 * Health Connect üzerinden okur. Veri cihazdan çıkmaz; FightEdu sağlık verisi okumaz.
 */
class HealthConnectGateway(context: Context) : HealthPlatform {
    private val appContext = context.applicationContext

    override fun availability(): HealthAvailability = when (HealthConnectClient.getSdkStatus(appContext, PROVIDER)) {
        HealthConnectClient.SDK_AVAILABLE -> HealthAvailability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthAvailability.NEEDS_INSTALL
        else -> HealthAvailability.UNSUPPORTED
    }

    private fun clientOrNull(): HealthConnectClient? =
        if (availability() == HealthAvailability.AVAILABLE) {
            runCatching { HealthConnectClient.getOrCreate(appContext, PROVIDER) }.getOrNull()
        } else {
            null
        }

    /** Yazma izni verilmiş mi? Health Connect yoksa ya da hata olursa false. */
    override suspend fun hasPermission(): Boolean {
        val client = clientOrNull() ?: return false
        return runCatching { client.permissionController.getGrantedPermissions().containsAll(PERMISSIONS) }
            .onFailure { Log.w(TAG, "izinler okunamadı", it) }
            .getOrDefault(false)
    }

    /**
     * Antrenmanları yazar; aynı [HealthWorkout.clientId] ile tekrar yazmak kopya oluşturmaz.
     * Başarıyla yazılanların kimliklerini döndürür.
     */
    override suspend fun write(workouts: List<HealthWorkout>): Set<String> {
        if (workouts.isEmpty()) return emptySet()
        val client = clientOrNull() ?: return emptySet()
        // önce toplu yazılır; toplu yazma hepsi-ya-hiçtir, bu yüzden başarısız olursa kayıtlar tek tek denenir.
        // Böylece bozuk tek bir kayıt bekleyen diğer antrenmanları süresiz tıkamaz.
        val batch = runCatching { client.insertRecords(workouts.map { it.toRecord() }) }
        if (batch.isSuccess) return workouts.mapTo(HashSet()) { it.clientId }
        Log.w(TAG, "toplu yazma başarısız, antrenmanlar tek tek deneniyor", batch.exceptionOrNull())
        return workouts.mapNotNullTo(HashSet()) { w ->
            runCatching { client.insertRecords(listOf(w.toRecord())) }
                .onFailure { Log.w(TAG, "antrenman yazılamadı: ${w.clientId}", it) }
                .map { w.clientId }
                .getOrNull()
        }
    }

    /** Kullanıcı aktarımı kapatınca FightEdu'nun Health Connect izni geri alınır. */
    override suspend fun revokePermissions() {
        val client = clientOrNull() ?: return
        runCatching { client.permissionController.revokeAllPermissions() }
            .onFailure { Log.w(TAG, "izin geri alınamadı", it) }
    }

    /** Health Connect'in "verileri yönet" ekranı (izinleri geri almak / kayıtları görmek için). */
    override fun manageDataIntent(): Intent? =
        if (availability() == HealthAvailability.AVAILABLE) {
            runCatching { HealthConnectClient.getHealthConnectManageDataIntent(appContext, PROVIDER) }.getOrNull()
        } else {
            null
        }

    /** Health Connect'i Play Store'dan kurmak / güncellemek (Android 9–13). */
    fun openInstallPage(context: Context): Boolean {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PROVIDER&url=healthconnect%3A%2F%2Fonboarding"))
            .setPackage("com.android.vending")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PROVIDER"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        for (intent in listOf(market, web)) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
            }
        }
        return false
    }

    private fun HealthWorkout.toRecord(): ExerciseSessionRecord {
        val offset = ZoneOffset.ofTotalSeconds(zoneOffsetSeconds)
        return ExerciseSessionRecord(
            startTime = Instant.ofEpochMilli(startEpochMs),
            startZoneOffset = offset,
            endTime = Instant.ofEpochMilli(endEpochMs),
            endZoneOffset = offset,
            metadata = Metadata.activelyRecorded(
                device = Device(type = Device.TYPE_PHONE),
                clientRecordId = clientId,
                clientRecordVersion = 1,
            ),
            exerciseType = activity.exerciseType,
            title = title,
        )
    }

    companion object {
        private const val TAG = "HealthConnect"
        const val PROVIDER = "com.google.android.apps.healthdata"

        /** Uygulamanın istediği tek izin: egzersiz oturumu yazma. */
        val PERMISSIONS: Set<String> = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class))

        fun permissionContract(): ActivityResultContract<Set<String>, Set<String>> =
            PermissionController.createRequestPermissionResultContract(PROVIDER)

        private val HealthActivity.exerciseType: Int
            get() = when (this) {
                HealthActivity.BOXING -> ExerciseSessionRecord.EXERCISE_TYPE_BOXING
                HealthActivity.MARTIAL_ARTS -> ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS
                HealthActivity.HIGH_INTENSITY_INTERVAL_TRAINING ->
                    ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
                HealthActivity.STRETCHING -> ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING
            }
    }
}
