package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.DatabaseExportFormat
import com.example.ui.theme.DriveAmber
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.WhatsAppGreen

@Composable
fun DatabaseImportExportCard(
    isBackingUp: Boolean,
    onImportAnyFormat: () -> Unit,
    onExportZip: () -> Unit,
    onExportDb: () -> Unit,
    onExportExcel: () -> Unit,
    onExportPdf: () -> Unit,
    onPrintPdf: () -> Unit,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onExportSql: () -> Unit,
    onShareFormat: (DatabaseExportFormat) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "استيراد وتصدير قاعدة البيانات",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "جميع الصيغ: ZIP • DB • Excel • PDF • JSON • CSV • SQL",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Primary Import Button (auto-detects all supported formats)
            Button(
                onClick = onImportAnyFormat,
                enabled = !isBackingUp,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("db_import_any_button")
            ) {
                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "استيراد قاعدة بيانات (ZIP / DB / Excel / CSV / JSON)",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Text(
                text = "تصدير وحفظ قاعدة البيانات:",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Highlighted row: ZIP (all-in-one) + SQLite (.db)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormatActionTile(
                    label = "ZIP شامل",
                    ext = ".zip",
                    icon = Icons.Rounded.FolderZip,
                    tint = DriveAmber,
                    enabled = !isBackingUp,
                    onClick = onExportZip,
                    tag = "db_export_zip_button",
                    modifier = Modifier.weight(1f)
                )
                FormatActionTile(
                    label = "قاعدة بيانات",
                    ext = ".db",
                    icon = Icons.Rounded.Storage,
                    tint = TelegramBlue,
                    enabled = !isBackingUp,
                    onClick = onExportDb,
                    tag = "db_export_sqlite_button",
                    modifier = Modifier.weight(1f)
                )
            }

            // Excel + PDF
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormatActionTile(
                    label = "ملف إكسل",
                    ext = ".xlsx",
                    icon = Icons.Rounded.TableChart,
                    tint = WhatsAppGreen,
                    enabled = !isBackingUp,
                    onClick = onExportExcel,
                    tag = "db_export_excel_button",
                    modifier = Modifier.weight(1f)
                )
                FormatActionTile(
                    label = "تقرير PDF",
                    ext = ".pdf",
                    icon = Icons.Rounded.PictureAsPdf,
                    tint = MaterialTheme.colorScheme.error,
                    enabled = !isBackingUp,
                    onClick = onExportPdf,
                    tag = "db_export_pdf_button",
                    modifier = Modifier.weight(1f)
                )
            }

            // JSON + CSV
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormatActionTile(
                    label = "ملف JSON",
                    ext = ".json",
                    icon = Icons.Rounded.DataObject,
                    tint = MaterialTheme.colorScheme.secondary,
                    enabled = !isBackingUp,
                    onClick = onExportJson,
                    tag = "db_export_json_button",
                    modifier = Modifier.weight(1f)
                )
                FormatActionTile(
                    label = "جداول CSV",
                    ext = ".csv",
                    icon = Icons.Rounded.GridOn,
                    tint = WhatsAppGreen,
                    enabled = !isBackingUp,
                    onClick = onExportCsv,
                    tag = "db_export_csv_button",
                    modifier = Modifier.weight(1f)
                )
            }

            // SQL + Print PDF
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormatActionTile(
                    label = "سكريبت SQL",
                    ext = ".sql",
                    icon = Icons.Rounded.Code,
                    tint = TelegramBlue,
                    enabled = !isBackingUp,
                    onClick = onExportSql,
                    tag = "db_export_sql_button",
                    modifier = Modifier.weight(1f)
                )
                FormatActionTile(
                    label = "طباعة PDF",
                    ext = "A4",
                    icon = Icons.Rounded.Print,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    enabled = !isBackingUp,
                    onClick = onPrintPdf,
                    tag = "db_print_pdf_button",
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            // Quick Share buttons
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onShareFormat(DatabaseExportFormat.ZIP) },
                    enabled = !isBackingUp,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("db_share_zip_button")
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("مشاركة ZIP", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { onShareFormat(DatabaseExportFormat.DB) },
                    enabled = !isBackingUp,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("db_share_db_button")
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("مشاركة DB", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun FormatActionTile(
    label: String,
    ext: String,
    icon: ImageVector,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        color = tint.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.3f)),
        modifier = modifier
            .heightIn(min = 54.dp)
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tint,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = ext,
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                    maxLines = 1
                )
            }
        }
    }
}
