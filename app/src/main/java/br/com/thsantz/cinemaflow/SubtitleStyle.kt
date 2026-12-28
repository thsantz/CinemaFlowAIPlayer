package br.com.thsantz.cinemaflow

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class SubtitleStyle(
    val fontFamily: String = "sans-serif",
    val fontSize: Float = 26f,
    val colorHex: Long = 0xFFFFD54FL,
    val bold: Boolean = true
) {
    companion object {
        fun load(context: Context): SubtitleStyle {
            val prefs = context.getSharedPreferences("cinemaflow_subtitles", Context.MODE_PRIVATE)
            return SubtitleStyle(
                fontFamily = prefs.getString("font", "sans-serif") ?: "sans-serif",
                fontSize = prefs.getFloat("size", 26f).coerceIn(18f, 42f),
                colorHex = prefs.getLong("color", 0xFFFFD54FL),
                bold = prefs.getBoolean("bold", true)
            )
        }
    }

    fun save(context: Context) {
        context.getSharedPreferences("cinemaflow_subtitles", Context.MODE_PRIVATE).edit()
            .putString("font", fontFamily)
            .putFloat("size", fontSize)
            .putLong("color", colorHex)
            .putBoolean("bold", bold)
            .apply()
    }

    fun color(): Color = Color(colorHex.toInt())
    fun hexColor(): String = "#%06X".format(java.util.Locale.ROOT, colorHex and 0xFFFFFF)
    fun vlcColor(): Int = (colorHex and 0xFFFFFF).toInt()
}

@Composable
internal fun rememberSubtitleStyle(): MutableState<SubtitleStyle> {
    val context = androidx.compose.ui.platform.LocalContext.current
    val state = remember(context) { mutableStateOf(SubtitleStyle.load(context)) }
    LaunchedEffect(state.value) { state.value.save(context) }
    return state
}

@Composable
internal fun SubtitleStyleButton(style: MutableState<SubtitleStyle>) {
    var showDialog by remember { mutableStateOf(false) }
    TextButton(
        onClick = { showDialog = true },
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text("ESTILO LEGENDA", color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
    if (showDialog) SubtitleStyleDialog(style = style, onDismiss = { showDialog = false })
}

@Composable
private fun SubtitleStyleDialog(style: MutableState<SubtitleStyle>, onDismiss: () -> Unit) {
    val current = style.value
    val colors = listOf(
        "Amarelo VHS" to 0xFFFFD54FL,
        "Branco" to 0xFFFFFFFFL,
        "Amarelo" to 0xFFFFFF00L,
        "Verde" to 0xFF80E080L,
        "Ciano" to 0xFF70E8FFL,
        "Rosa" to 0xFFFF80B5L
    )
    val fonts = listOf("Sans-serif" to "sans-serif", "Serifada" to "serif", "Monoespaçada" to "monospace")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ESTILO DAS LEGENDAS", fontWeight = FontWeight.Black) },
        text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("PRÉVIA", color = Color(0xFF63E4F2), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Box(
                    Modifier.fillMaxWidth().background(Color(0xFF080B10), CircleShape).padding(horizontal = 8.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Exemplo de legenda VHS",
                        color = current.color(),
                        fontSize = current.fontSize.sp,
                        fontWeight = if (current.bold) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = when (current.fontFamily) {
                            "serif" -> androidx.compose.ui.text.font.FontFamily.Serif
                            "monospace" -> androidx.compose.ui.text.font.FontFamily.Monospace
                            else -> androidx.compose.ui.text.font.FontFamily.SansSerif
                        },
                        style = androidx.compose.ui.text.TextStyle(
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color.Black,
                                blurRadius = 3f,
                                offset = androidx.compose.ui.geometry.Offset(1.5f, 1.5f)
                            )
                        )
                    )
                }
                Text("TIPO DE FONTE", color = Color(0xFF9BAAC2), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    fonts.forEach { (label, value) ->
                        FilterChip(
                            selected = current.fontFamily == value,
                            onClick = { style.value = current.copy(fontFamily = value) },
                            label = { Text(label, fontSize = 9.sp) }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("TAMANHO", color = Color(0xFF9BAAC2), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text("${current.fontSize.toInt()} sp", color = Color.White, fontSize = 11.sp)
                }
                Slider(
                    value = current.fontSize,
                    onValueChange = { style.value = current.copy(fontSize = it) },
                    valueRange = 18f..42f
                )
                Text("COR DA LEGENDA", color = Color(0xFF9BAAC2), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    colors.forEach { (_, hex) ->
                        Surface(
                            onClick = { style.value = current.copy(colorHex = hex) },
                            shape = CircleShape,
                            color = Color(hex.toInt()),
                            border = if (current.colorHex == hex) androidx.compose.foundation.BorderStroke(3.dp, Color(0xFF63E4F2))
                                else androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.5f)),
                            modifier = Modifier.size(30.dp)
                        ) {}
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NEGRITO", color = Color.White, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    Switch(checked = current.bold, onCheckedChange = { style.value = current.copy(bold = it) })
                }
                Text(
                    "Padrão VHS: amarelo, negrito e contorno escuro. Preferências salvas para os próximos vídeos. Legendas gráficas (como as internas de DVD/PGS) são imagens: nelas, fonte e cor não podem ser trocadas; o tamanho pode ser ajustado quando o player permitir.",
                    color = Color(0xFF9BAAC2), fontSize = 10.sp, lineHeight = 14.sp
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("CONCLUÍDO") } },
        dismissButton = {
            TextButton(onClick = { style.value = SubtitleStyle(); onDismiss() }) { Text("RESTAURAR VHS") }
        },
        containerColor = Color(0xFF111A2B),
        titleContentColor = Color.White,
        textContentColor = Color.White
    )
}
