package br.com.thsantz.cinemaflow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CinemaFlowHome() }
    }
}

@Composable
private fun CinemaFlowHome() {
    val bg = Color(0xFF080D16)
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF77D8FF),
        secondary = Color(0xFFB5A1FF),
        background = bg,
        surface = Color(0xFF121B2A)
    )) {
        Box(Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF172A43), bg, Color(0xFF080D16)))
        )) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 24.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Movie, null, tint = Color(0xFF77D8FF), modifier = Modifier.size(34.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("CINEMAFLOW", fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                        Text("AI PLAYER  •  0.1.0", color = Color.LightGray, fontSize = 11.sp, letterSpacing = 1.5.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Sua sala de cinema.", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("Reprodução inteligente, imagem de alta qualidade e processamento adaptativo.",
                    color = Color(0xFFB7C4D6), fontSize = 14.sp)
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xCC142338)),
                    shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("MOTORES DE IMAGEM", color = Color(0xFF77D8FF), fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        EngineRow("Playback Engine", "Media3 / MediaCodec", "Base inicial")
                        EngineRow("Motion Engine", "Interpolação de quadros", "Planejado")
                        EngineRow("HDR Engine", "Tone mapping e saída HDR", "Planejado")
                        EngineRow("Cinema AI", "Ruído, textura e nitidez", "Planejado")
                        EngineRow("Device Engine", "GPU, codec e temperatura", "Planejado")
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = { /* SAF picker is the next implementation milestone */ },
                    modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(18.dp)) {
                    Icon(Icons.Default.FolderOpen, null)
                    Spacer(Modifier.width(10.dp))
                    Text("ABRIR VÍDEO", fontWeight = FontWeight.Bold)
                }
                Text("Estrutura inicial: reprodução e processamento avançado ainda em implementação.",
                    color = Color(0xFF8796AA), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun EngineRow(title: String, subtitle: String, state: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color(0xFF9EADC0), fontSize = 12.sp)
        }
        Text(state, color = Color(0xFF77D8FF), fontSize = 11.sp)
    }
}
