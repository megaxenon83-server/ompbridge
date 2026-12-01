package net.nimay.chatompomp.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/**
 * Pairing QR: the phone scans this and stores the bridge address + token.
 * The payload is the same `omp2://host:port?token=…` link the bridge reports.
 */
@Composable
fun QrDialog(vm: ChatViewModel, onClose: () -> Unit) {
    val theme = vm.theme
    var payload by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching {
            val data = vm.bridge.get("/api/pairing")
            // Prefer the TLS payload: it carries the certificate fingerprint, so
            // a phone that scans this code pins the certificate instead of trusting
            // a self-signed certificate blindly.
            payload = data.optString("securePayload").ifBlank { data.optString("payload") }
        }
    }

    val matrix = remember(payload) {
        if (payload.isBlank()) null else runCatching {
            QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 64, 64, mapOf(EncodeHintType.MARGIN to 1))
        }.getOrNull()
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = theme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, theme.border),
                modifier = Modifier.width(420.dp),
            ) {
                Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t("Koble til Android", "Connect Android"), color = theme.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        t("Åpne OMP på telefonen, velg «Skann QR-kode» og pek på bildet.",
                            "Open OMP on the phone, choose \"Scan QR code\" and point at the image."),
                        color = theme.muted, fontSize = 12.5.sp,
                    )
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier.size(260.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (matrix == null) {
                            Text(t("Henter paringslenke …", "Fetching pairing link …"), color = Color.Black, fontSize = 12.sp)
                        } else {
                            Canvas(Modifier.fillMaxSize()) {
                                val n = matrix.width
                                val cell = size.width / n
                                for (x in 0 until n) {
                                    for (y in 0 until n) {
                                        if (matrix.get(x, y)) {
                                            drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        payload.ifBlank { "…" },
                        color = theme.muted, fontSize = 10.5.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            onClick = {
                                if (payload.isNotBlank()) {
                                    runCatching {
                                        Toolkit.getDefaultToolkit().systemClipboard
                                            .setContents(StringSelection(payload), null)
                                        copied = true
                                    }
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = theme.raised,
                        ) {
                            Text(
                                if (copied) t("Kopiert", "Copied") else t("Kopier lenke", "Copy link"),
                                color = theme.ink, fontSize = 12.5.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            )
                        }
                        Surface(onClick = onClose, shape = RoundedCornerShape(10.dp), color = theme.brand) {
                            Text(
                                t("Lukk", "Close"), color = theme.background, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
