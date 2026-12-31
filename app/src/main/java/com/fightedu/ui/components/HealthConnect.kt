package com.fightedu.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fightedu.health.HealthAvailability
import com.fightedu.health.HealthConnectGateway
import com.fightedu.ui.HealthUi
import com.fightedu.ui.theme.SuccessGreen

/**
 * Sağlık bağlantısını açan tek dokunuş: Health Connect yoksa kurulum sayfası, varsa tek izin isteği
 * (egzersiz yazma). İzin verilince [onGranted]; reddedilirse [onDenied].
 */
@Composable
fun rememberHealthConnect(
    health: HealthUi,
    onGranted: () -> Unit,
    onDenied: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(HealthConnectGateway.permissionContract()) { granted ->
        if (granted.containsAll(HealthConnectGateway.PERMISSIONS)) onGranted() else onDenied()
    }
    return remember(health.availability, health.permitted) {
        {
            when {
                health.availability == HealthAvailability.NEEDS_INSTALL ->
                    HealthConnectGateway(context).openInstallPage(context)
                health.availability != HealthAvailability.AVAILABLE -> Unit
                health.permitted -> onGranted()
                else -> launcher.launch(HealthConnectGateway.PERMISSIONS)
            }
        }
    }
}

/** Profildeki "Sağlık bağlantısı" kartı. */
@Composable
fun HealthSettingsCard(
    health: HealthUi,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenHealthConnect: () -> Unit,
) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Samsung Health · Health Connect", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        when {
                            health.availability == HealthAvailability.UNSUPPORTED ->
                                "Bu cihaz Health Connect'i desteklemiyor (Android 9 ve üstü gerekir)."
                            health.availability == HealthAvailability.NEEDS_INSTALL ->
                                "Önce Google Play'den Health Connect'i kur ya da güncelle."
                            health.active -> "Tamamladığın antrenmanlar otomatik olarak kaydediliyor."
                            health.enabled && !health.permitted -> "İzin geri alınmış; aktarım için yeniden izin ver."
                            else -> "Tek izinle bağlan; tamamladığın her antrenman sağlık uygulamana otomatik yazılsın."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = health.active,
                    enabled = health.availability != HealthAvailability.UNSUPPORTED,
                    onCheckedChange = { on -> if (on) onConnect() else onDisconnect() },
                )
            }
            if (health.active && health.pending > 0) {
                Text("${health.pending} antrenman aktarılmayı bekliyor.", style = MaterialTheme.typography.bodySmall)
            }
            if (health.denied) {
                Text(
                    "İzin verilmedi. Health Connect ayarlarından FightEdu'ya \"Egzersiz\" yazma izni verebilirsin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (health.availability == HealthAvailability.AVAILABLE) {
                Text(
                    "Samsung Health'te görmek için bir kez: Samsung Health › Ayarlar › Health Connect › " +
                        "\"Egzersiz\" verisini okumaya izin ver.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onOpenHealthConnect, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Text("Health Connect'i aç")
                }
            }
        }
    }
}

/** Antrenman bitiş ekranındaki sağlık aktarımı durumu ya da tek dokunuşla bağlanma kartı. */
@Composable
fun HealthFinishCard(health: HealthUi, recorded: Boolean, onConnect: () -> Unit, modifier: Modifier = Modifier) {
    when {
        !recorded || health.availability == HealthAvailability.UNSUPPORTED -> Unit
        health.active -> Text(
            if (health.pending == 0) "✓ Samsung Health / Health Connect'e kaydedildi" else "Sağlık uygulamana kaydediliyor…",
            color = SuccessGreen,
            fontWeight = FontWeight.SemiBold,
            modifier = modifier,
        )
        else -> Card(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Bu antrenmanı Samsung Health'e kaydet", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Tek izin ver, bundan sonraki antrenmanların da otomatik aktarılsın. Yalnızca antrenman türü ve " +
                        "süresi yazılır; FightEdu sağlık verini okumaz.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = onConnect, shape = RoundedCornerShape(14.dp)) {
                    Text(if (health.availability == HealthAvailability.NEEDS_INSTALL) "Health Connect'i kur" else "Bağlan ve kaydet")
                }
                if (health.denied) {
                    Text("İzin verilmedi; Profil › Sağlık bağlantısı'ndan yeniden deneyebilirsin.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
