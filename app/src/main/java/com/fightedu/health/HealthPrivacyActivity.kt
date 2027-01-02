package com.fightedu.health

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.fightedu.ui.components.BrandBackground
import com.fightedu.ui.components.Emblem
import com.fightedu.ui.theme.BrandTheme

/**
 * Health Connect'in "neden bu izin?" bağlantısının açtığı gizlilik açıklaması
 * (Android 13 ve altında ACTION_SHOW_PERMISSIONS_RATIONALE, Android 14+ VIEW_PERMISSION_USAGE).
 * Yalnızca sabit metin gösterir; dışarıdan gelen veriyi işlemez.
 */
class HealthPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { BrandTheme { HealthPrivacyScreen(onClose = ::finish) } }
    }
}

@Composable
private fun HealthPrivacyScreen(onClose: () -> Unit) {
    BrandBackground {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Emblem(Modifier.size(64.dp))
            Text("Sağlık verilerin ve gizlilik", style = MaterialTheme.typography.headlineMedium, color = Color.White)
            PrivacyItem(
                "Ne yazıyoruz?",
                "Yalnızca tamamladığın FightEdu antrenmanlarını: egzersiz türü (boks, dövüş sanatları, kondisyon " +
                    "ya da esneme), başlangıç-bitiş saati ve antrenman adı.",
            )
            PrivacyItem(
                "Ne okuyoruz?",
                "Hiçbir şey. FightEdu senin sağlık verilerini (adım, nabız, kilo vb.) okumaz.",
            )
            PrivacyItem(
                "Nereye gidiyor?",
                "Kayıtlar yalnızca bu telefondaki Health Connect'e yazılır. FightEdu'nun sunucusu yoktur; uygulama " +
                    "internete bağlanmaz. Samsung Health gibi uygulamalar kayıtları, senin verdiğin izinle " +
                    "Health Connect'ten okur.",
            )
            PrivacyItem(
                "Kontrol sende",
                "Profil › Sağlık bağlantısı'ndan aktarımı istediğin zaman kapatabilirsin. İzni ve yazılan kayıtları " +
                    "Health Connect ayarlarından görebilir, silebilirsin.",
            )
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
                Text("Anladım")
            }
        }
    }
}

@Composable
private fun PrivacyItem(title: String, body: String) {
    Surface(color = Color(0xFF181B22), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
