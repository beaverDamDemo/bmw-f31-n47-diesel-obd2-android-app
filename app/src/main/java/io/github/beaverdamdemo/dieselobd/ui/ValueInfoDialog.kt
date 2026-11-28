package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beaverdamdemo.dieselobd.obd.ValueDocs

/** "What is this value?" popup, opened by tapping a tile, a data row or a chart. */
@Composable
fun ValueInfoDialog(key: String, onDismiss: () -> Unit) {
    val doc = ValueDocs.forKey(key)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(doc?.let { if (it.unit.isNotEmpty()) "${it.name}  [${it.unit}]" else it.name } ?: key)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(doc?.description?.takeIf { it.isNotBlank() } ?: "No description yet.")
                if (doc != null) Text(doc.source, fontSize = 12.sp, color = AppColors.Dim)
                if (ValueDocs.isCsvColumn(key)) Text("Column in CSV export: $key", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = AppColors.Dim)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
    )
}
