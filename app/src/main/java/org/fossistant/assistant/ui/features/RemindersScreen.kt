package org.fossistant.assistant.ui.features

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.features.Reminder
import org.fossistant.assistant.features.ReminderRepeat
import org.fossistant.assistant.features.Reminders
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The user's reminders: what's coming up, what rang without being marked done, and an editor. */
@Composable
internal fun RemindersScreen() {
    val context = LocalContext.current
    val reminders by FossistantApp.instance!!.features.reminders.items.collectAsState()
    var editing by remember { mutableStateOf<Reminder?>(null) }
    var notificationsOn by remember { mutableStateOf(Reminders.canNotify(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        notificationsOn = Reminders.canNotify(context)
        onPauseOrDispose { }
    }
    fun openNotificationSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            )
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notificationsOn = Reminders.canNotify(context) }

    val (rang, coming) = reminders.map { it to Reminders.nextRingMs(it) }.partition { it.second == null }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionText("You can also say \"remind me Friday at 5 to call Mom\". Reminders ring even when the app is closed.")
            TextButton(onClick = {
                editing = Reminder(text = "", at = LocalDateTime.now().plusHours(1).truncatedTo(ChronoUnit.HOURS).toString())
            }) { Text("+ New reminder") }
        }
        if (!notificationsOn) item {
            FeatureCard(onClick = ::openNotificationSettings) {
                Text("Notifications are off", color = Danger, fontWeight = FontWeight.SemiBold)
                SectionText("Reminders can't show up until you allow them. Tap to open the settings.")
            }
        }
        if (reminders.isEmpty()) item { SectionText("No reminders yet.") }
        items(rang.sortedByDescending { it.first.lastRungMs }, key = { it.first.id }) { (reminder, _) ->
            FeatureCard(onClick = { editing = reminder }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(reminder.text, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        SectionText("Not done yet • ${Reminders.format(Reminders.toMs(reminder.start), context)}")
                    }
                    TextButton(onClick = { Reminders.done(context, reminder.id) }) { Text("Done") }
                }
            }
        }
        items(coming.sortedBy { it.second }, key = { it.first.id }) { (reminder, next) ->
            FeatureCard(onClick = { editing = reminder }) {
                Text(reminder.text, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                SectionText(
                    listOfNotNull(
                        next?.let { Reminders.format(it, context) },
                        reminder.repeat.label.takeIf { reminder.repeat != ReminderRepeat.ONCE },
                        "snoozed".takeIf { reminder.snoozedUntilMs > 0L }
                    ).joinToString(" • ")
                )
            }
        }
    }
    editing?.let { reminder ->
        ReminderEditorDialog(
            initial = reminder,
            onSave = {
                Reminders.save(context, it)
                editing = null
                if (!notificationsOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onDelete = {
                Reminders.delete(context, reminder.id)
                editing = null
            },
            onDismiss = { editing = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderEditorDialog(initial: Reminder, onSave: (Reminder) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val isNew = initial.text.isBlank()
    var text by remember { mutableStateOf(initial.text) }
    var at by remember { mutableStateOf(initial.start) }
    var repeat by remember { mutableStateOf(initial.repeat) }
    val passed = repeat == ReminderRepeat.ONCE && !at.isAfter(LocalDateTime.now())
    EditorDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New reminder" else "Edit reminder", color = TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Remind me to…") }, colors = FieldColors())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(at.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH))) {
                        DatePickerDialog(
                            context, { _, year, month, day -> at = LocalDate.of(year, month + 1, day).atTime(at.toLocalTime()) },
                            at.year, at.monthValue - 1, at.dayOfMonth
                        ).show()
                    }
                    SecondaryButton(Reminders.formatTime(at.toLocalTime(), context)) {
                        TimePickerDialog(
                            context, { _, hour, minute -> at = at.toLocalDate().atTime(LocalTime.of(hour, minute)) },
                            at.hour, at.minute, android.text.format.DateFormat.is24HourFormat(context)
                        ).show()
                    }
                }
                if (passed) Text("This time has already passed.", color = Danger, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReminderRepeat.entries.forEach { option ->
                        FilterChip(selected = repeat == option, onClick = { repeat = option }, label = { Text(option.label, fontSize = 12.sp) })
                    }
                }
                if (!isNew) {
                    Spacer(Modifier.height(2.dp))
                    TextButton(onClick = onDelete) { Text("Delete", color = Danger) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        initial.copy(
                            text = text.trim(), at = at.toString(), repeat = repeat,
                            setAtMs = System.currentTimeMillis(), lastRungMs = 0L, snoozedUntilMs = 0L
                        )
                    )
                },
                enabled = text.isNotBlank() && !passed
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
