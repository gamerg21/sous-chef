package com.georgevina.souschef

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun CommunityResource(title: String, target: String) {
    val context = LocalContext.current
    val mail = target.startsWith("mailto:")
    val address = target.removePrefix("mailto:")
    var failed by remember(target) { mutableStateOf(false) }
    Surface(onClick = {
        failed = false
        try {
            context.startActivity(Intent(if (mail) Intent.ACTION_SENDTO else Intent.ACTION_VIEW, target.toUri()))
        } catch (_: android.content.ActivityNotFoundException) {
            failed = true
        } catch (_: SecurityException) {
            failed = true
        }
    }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            if (mail) Text(address, style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (failed) {
        Text(if (mail) "No email app available. Copy this address to contact the team."
            else "No browser available. Copy the link to read the guidelines.")
        SelectionContainer { Text(address) }
    }
}

@Composable
internal fun ConfirmBlock(cook: PublicCook, dismiss: () -> Unit, block: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("Block ${cook.name}?") },
        text = { Text("Their recipes and tips will be hidden on this device. You can unblock them in Settings.") },
        confirmButton = { TextButton(block) { Text("Block ${cook.name}", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

@Composable
internal fun ReportDialog(target: ReportTarget, close: (Boolean) -> Unit, emailOnly: Boolean = false,
                          send: suspend (ReportReason, String) -> ReportOutcome) {
    val action = rememberAction()
    var reason by remember(target) { mutableStateOf<ReportReason?>(null) }
    var note by remember(target) { mutableStateOf("") }
    var outcome by remember(target) { mutableStateOf<ReportOutcome?>(null) }
    val finish = { close(outcome != null) }
    ShareDialog("Report ${target.kind}", action.busy, finish) {
        key(outcome) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (outcome) {
                    ReportOutcome.Received -> {
                        SectionTitle("Report received")
                        Text("Thanks. This ${target.kind} is hidden on this device. Moderators will review your report.")
                    }
                    ReportOutcome.Email -> EmailReport(target, requireNotNull(reason), note)
                    null -> {
                        Text(target.tip?.text ?: target.listing.title, fontWeight = FontWeight.Bold)
                        Text("By ${target.author.name}")
                        SectionTitle("What’s wrong?")
                        Column(Modifier.selectableGroup()) {
                            ReportReason.entries.forEach { choice ->
                                Row(Modifier.fillMaxWidth().selectable(reason == choice, !action.busy, Role.RadioButton) {
                                    reason = choice
                                }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(reason == choice, null, enabled = !action.busy)
                                    Text(choice.label, Modifier.padding(start = 12.dp))
                                }
                            }
                        }
                        OutlinedTextField(note, { if (it.length <= 500) note = it }, Modifier.fillMaxWidth(),
                            enabled = !action.busy, label = { Text("Add details (optional)") },
                            supportingText = { Text("${note.length} of 500 characters") }, minLines = 2, maxLines = 6)
                        val service = if (target.origin.startsWith("companion-")) "your server’s community" else target.origin
                        Text(if (emailOnly) "Review the email draft before sending. This recipe will be hidden on this device."
                            else "Your report goes to moderators at $service. This ${target.kind} will be hidden on this device.")
                    }
                }
            }
        }
        action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (outcome == null) {
            Button({
                val selected = reason ?: return@Button
                action.run { outcome = send(selected, note) }
            }, Modifier.fillMaxWidth(), enabled = reason != null && !action.busy) { Text(if (emailOnly) "Prepare email" else "Send") }
        } else Button(finish, Modifier.fillMaxWidth()) { Text("Done") }
    }
}

@Composable
private fun EmailReport(target: ReportTarget, reason: ReportReason, note: String) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val body = target.mail(reason, note)
    SectionTitle("Send by email")
    Text("This service can’t take reports in the app. Your report hasn’t been sent. The ${target.kind} is hidden on this device.")
    val draft = "To: $REPORT_EMAIL\nSubject: ${target.subject}\n\n$body"
    SelectionContainer { Text(draft) }
    OutlinedButton({
        val uri = "mailto:$REPORT_EMAIL?subject=${Uri.encode(target.subject)}&body=${Uri.encode(body)}".toUri()
        try { context.startActivity(Intent(Intent.ACTION_SENDTO, uri)) }
        catch (_: android.content.ActivityNotFoundException) { failed = true }
        catch (_: SecurityException) { failed = true }
    }) { Text("Open email draft") }
    if (failed) Text("No email app available. Copy the report and email it to us.")
    TextButton({
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Report", draft))
        copied = true
    }) { Text(if (copied) "Copied" else "Copy report") }
}
