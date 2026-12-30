package dev.doorman.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import dev.doorman.hotspot.Setup

@Composable
fun ShareDialog(setup: Setup, on: Boolean, onClose: () -> Unit) = AlertDialog(
    onClose, { TextButton(onClose) { Text("Done") } },
    text = { ShareCode(setup, on) },
)

@Composable
fun ShareCode(setup: Setup, on: Boolean) = Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
    val code = remember(setup) {
        runCatching { Encoder.encode(qrText(setup.name, setup.password, setup.security, setup.hidden), ErrorCorrectionLevel.M, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")).matrix }.getOrNull()
    }
    val ink = LocalPaint.current.deep
    // Always dark on white, as some cameras can't read it the other way round.
    if (code != null) Canvas(Modifier.widthIn(max = 260.dp).fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.medium).background(Color.White).semantics { contentDescription = "QR code to join the hotspot" }) {
        val cell = size.width / (code.width + 6)
        for (y in 0 until code.height) for (x in 0 until code.width) if (code.get(x, y).toInt() == 1)
            drawRect(ink, Offset((x + 3) * cell, (y + 3) * cell), Size(cell + .6f, cell + .6f))
    }
    SelectionContainer {
        Column(Modifier.padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(setup.name, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface)
            if (setup.security.hasPassword) Text(setup.password, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
    }
    Text(if (on) "Point another device's camera at the code." else "The hotspot is off. Switch it on before scanning.", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
}
