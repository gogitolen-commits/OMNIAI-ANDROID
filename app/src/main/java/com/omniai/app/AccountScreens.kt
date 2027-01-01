package com.omniai.app

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import androidx.appcompat.widget.SwitchCompat
import org.json.JSONObject
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private val categories = linkedMapOf(
    "general" to "Général", "preference" to "Préférence", "project" to "Projet", "fact" to "Fait"
)

private data class AndroidShortcut(val id: String, val title: String)

private val routineShortcuts = listOf(
    AndroidShortcut("wifi", "Paramètres Wi-Fi"),
    AndroidShortcut("bluetooth", "Paramètres Bluetooth"),
    AndroidShortcut("display", "Paramètres d’affichage"),
    AndroidShortcut("volume", "Paramètres du son"),
    AndroidShortcut("battery", "Économie de batterie"),
    AndroidShortcut("storage", "Paramètres de stockage")
)

internal fun MainActivity.memoryScreen() {
    val account = owner
    toggle("Mémoire activée",cloud.settings().memory) {
        cloud.saveSettings(account,cloud.settings(account).copy(memory = it))
        render()
    }
    panel.getChildAt(panel.childCount-1).apply {
        background = neonPanel(16,strong = true)
        setPadding(dp(18),dp(24),dp(18),dp(24))
    }
    label(if (cloud.settings().memory) "Pour mémoriser depuis une conversation, écris « Souviens-toi que… »."
        else "L’assistant n’utilise pas la mémoire. Tu peux consulter et modifier les souvenirs ici.")
    button("Ajouter un souvenir", primary = true) { editMemory(null) }
    val memories = db.list(owner, CloudTable.MEMORIES)
    if (memories.isEmpty()) label("Aucun souvenir enregistré.")
    else {
        val query = field("Rechercher des souvenirs")
        button("Rechercher") {
            val answers = MemoryRecall.relevant(query.text.toString(), memories)
            dialog("Souvenirs pertinents", answers.joinToString("\n\n") { it.data.getString("content") }
                .ifBlank { "Aucun souvenir correspondant." })
        }
    }
    memories.forEach { row ->
        val value = row.data
        label(categories[value.optString("category")] ?: "Général", strong = true).setTextColor(Palette.accent)
        label(value.getString("content"), selectable = true).apply {
            background = neonPanel(14)
            setTextColor(Palette.text)
            setPadding(dp(16),dp(16),dp(16),dp(16))
        }
        button("Modifier le souvenir") { editMemory(row) }
        button("Effacer le souvenir") { removeRow(row, "Effacer ce souvenir ?") }
        gap()
    }
}

private fun MainActivity.editMemory(existing: LocalRow?) {
    val account = owner
    val fields = dialogFields()
    val input = textField("Souvenir", maxLength = 4000, multiline = true)
    input.setText(existing?.data?.optString("content").orEmpty())
    fields.addView(input, -1, -2)
    val categoryKeys = categories.keys.toList()
    val spinner = choice(categories.values.toList())
    spinner.setSelection(categoryKeys.indexOf(existing?.data?.optString("category")).coerceAtLeast(0))
    fields.addView(spinner, -1, -2)
    saveDialog(if (existing == null) "Ajouter un souvenir" else "Modifier le souvenir", fields) {
        val content = input.text.toString().trim()
        if (content.isEmpty()) {
            input.error = "Saisis le souvenir"
            return@saveDialog false
        }
        if (account != owner) return@saveDialog true
        if (MemoryRecall.duplicate(content, db.list(account, CloudTable.MEMORIES), existing?.id)) {
            input.error = "Ce souvenir est déjà enregistré"
            return@saveDialog false
        }
        val data = existing?.let(LocalRow::copyData) ?: rowData()
        data.put("content", content).put("category", categoryKeys[spinner.selectedItemPosition])
        db.change(account, CloudTable.MEMORIES, data.getString("id"), data)
        cloud.changed(account)
        render()
        true
    }
}

internal fun routineSteps(command: JSONObject): List<VoiceCommand>? {
    val script = command.optJSONObject("parameters")?.optString("steps").orEmpty()
    if (script.isNotBlank()) return parseRoutineSteps(script)
    val shortcut = routineShortcuts.firstOrNull { it.id == command.optString("action") } ?: return null
    return listOf(VoiceCommand.Settings(shortcut.id))
}

internal fun parseRoutineSteps(script: String): List<VoiceCommand>? =
    VoiceCommands.parse(script)?.takeIf { steps ->
        steps.all { it is VoiceCommand.Settings || it is VoiceCommand.Open || it is VoiceCommand.Volume ||
            it is VoiceCommand.Pause || it is VoiceCommand.MapSearch } &&
            steps.dropLast(1).all { it is VoiceCommand.Volume || it is VoiceCommand.Pause } &&
            steps.any { it !is VoiceCommand.Pause } && steps.filterIsInstance<VoiceCommand.Pause>().sumOf { it.seconds } <= 30
    }

internal fun routineAction(last: VoiceCommand): String? = when (last) {
    is VoiceCommand.Settings -> last.section.takeIf { section ->
        section == "calendar" || routineShortcuts.any { it.id == section }
    } ?: "open_app"
    is VoiceCommand.Open, is VoiceCommand.MapSearch, is VoiceCommand.Pause -> "open_app"
    is VoiceCommand.Volume -> "volume"
    else -> null
}

internal fun MainActivity.routinesScreen() {
    label("Tes automatisations", large = true).apply {
        background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xffffbf9a.toInt(),0xff8d739c.toInt(),0xff242039.toInt(),Palette.surface)).apply { cornerRadius = dp(18).toFloat() }
        setPadding(dp(18),dp(90),dp(18),dp(16))
    }
    gap()
    button("Ajouter une routine", primary = true) { editRoutine(null, null) }
    val commands = db.list(owner, CloudTable.COMMANDS).associateBy { it.id }
    val routines = db.list(owner, CloudTable.AUTOMATIONS)
    if (routines.isEmpty()) label("Aucune routine.")
    routines.forEach { row ->
        val command = commands[row.data.optString("command_id")]
        label(row.data.getString("name"), strong = true)
        label((command?.data?.optString("label") ?: "Action indisponible") +
            if (row.data.optBoolean("enabled")) "" else " · Désactivée")
        row.data.optJSONObject("schedule")?.optString("time")?.takeIf { it.isNotEmpty() }?.let {
            label(if (DailyRoutineReminder.enabled(this, row.id) && row.data.optBoolean("enabled"))
                "Notification quotidienne · $it (horaire approximatif)" else "Repère quotidien · $it · notification inactive")
        }
        command?.let { routineSteps(it.data) }?.let { steps ->
            label(steps.mapIndexed { index, step -> "${index + 1}. ${TaskPlan.label(TaskStep.Android(step))}" }.joinToString("\n"))
        }
        if (command != null && routineSteps(command.data) != null && row.data.optBoolean("enabled")) {
        button("Exécuter la routine", primary = true) {
                if (owner == row.owner) confirm("Exécuter cette routine ? Vérifie les étapes ci-dessus.") {
                    if (owner == row.owner) startActivity(Intent(this, VoiceToolActivity::class.java)
                        .putExtra("routine_id", row.id))
                }
            }
        }
        if (command != null) button("Modifier la routine") { editRoutine(row, command) }
        button("Supprimer la routine") { removeRow(row, "Supprimer cette routine ?") }
        gap()
    }
}

private fun MainActivity.editRoutine(existing: LocalRow?, command: LocalRow?) {
    val account = owner
    val fields = dialogFields()
    val name = textField("Nom de la routine", maxLength = 200)
    name.setText(existing?.data?.optString("name").orEmpty())
    fields.addView(name, -1, -2)
    val steps = textField("Ex. Mets le volume à 30 % puis attends 5 secondes puis ouvre Chrome", maxLength = 600, multiline = true)
    steps.setText(command?.data?.optJSONObject("parameters")?.optString("steps").orEmpty())
    fields.addView(steps, -1, -2)
    val action = choice(routineShortcuts.map { it.title })
    action.setSelection(routineShortcuts.indexOfFirst { it.id == command?.data?.optString("action") }.coerceAtLeast(0))
    fields.addView(action, -1, -2)
    val time = textField("Heure quotidienne (HH:MM), facultative", maxLength = 5)
    time.setText(existing?.data?.optJSONObject("schedule")?.optString("time").orEmpty())
    fields.addView(time, -1, -2)
    val everyday = SwitchCompat(this).apply {
        text = "Notifier chaque jour sur cet appareil"
        isChecked = existing?.id?.let { DailyRoutineReminder.enabled(this@editRoutine, it) } ?: false
    }
    fields.addView(everyday, -1, -2)
    val enabled = SwitchCompat(this).apply {
        setText(R.string.manual_routine)
        isChecked = existing?.data?.optBoolean("enabled") ?: true
    }
    fields.addView(enabled, -1, -2)
    saveDialog(if (existing == null) "Ajouter une routine" else "Modifier la routine", fields) {
        val title = name.text.toString().trim()
        val clock = time.text.toString().trim()
        if (title.isEmpty()) {
            name.error = "Saisis un nom"
            return@saveDialog false
        }
        if (clock.isNotEmpty() && !Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]").matches(clock)) {
            time.error = "Exemple 08:30"
            return@saveDialog false
        }
        if (everyday.isChecked && enabled.isChecked && clock.isBlank()) {
            time.error = "Saisis l’heure de la notification"
            return@saveDialog false
        }
        if (account != owner) return@saveDialog true
        if (db.list(account, CloudTable.AUTOMATIONS).any {
                it.id != existing?.id && VoiceCommands.normalize(it.data.optString("name")) == VoiceCommands.normalize(title)
            }) {
            name.error = "Ce nom est déjà utilisé par une routine"
            return@saveDialog false
        }
        val script = steps.text.toString().trim()
        val shortcut = routineShortcuts[action.selectedItemPosition]
        val selectedAction = if (script.isEmpty()) shortcut.id else parseRoutineSteps(script)?.lastOrNull()?.let(::routineAction)
        if (selectedAction == null) {
            steps.error = "Utilise le volume, des pauses de 30 s au total et une seule ouverture à la fin"
            return@saveDialog false
        }
        val commandData = (command?.let(LocalRow::copyData) ?: rowData()).put("parameters", JSONObject().put("steps", script))
            .put("label", script.ifEmpty { shortcut.title }.take(200)).put("action", selectedAction)
        val schedule = JSONObject()
        if (clock.isNotEmpty()) schedule.put("time", clock)
        val routineData = (existing?.let(LocalRow::copyData) ?: rowData()).put("name", title)
            .put("command_id", commandData.getString("id")).put("enabled", enabled.isChecked).put("schedule", schedule)
        db.putAll(listOf(localRow(account, CloudTable.COMMANDS, commandData),
            localRow(account, CloudTable.AUTOMATIONS, routineData)))
        val reminderTime = clock.takeIf { everyday.isChecked && enabled.isChecked }.orEmpty()
        if (!DailyRoutineReminder.update(this, account, routineData.getString("id"), reminderTime)) {
            notice("Routine enregistrée. Android n’a pas pu planifier son rappel quotidien.")
        }
        cloud.changed(account)
        render()
        if (reminderTime.isNotEmpty() && !ReminderNotificationJob.canNotify(this)) {
            configureRuntimeAccess(AppAccess.REMINDERS)
        }
        true
    }
}

internal fun MainActivity.remindersScreen() {
    label("Rappels", large = true)
    button("Ajouter un rappel", primary = true) { newReminder() }
    val reminders = db.list(owner, CloudTable.REMINDERS).sortedBy { it.data.optString("due_at") }
    if (reminders.isEmpty()) label("Aucun rappel.")
    reminders.forEach { row ->
        label(row.data.getString("title"), strong = true)
        label(dateLabel(row.data.optString("due_at")))
        val done = row.data.optBoolean("completed")
        button(if (done) "Rouvrir le rappel" else "Marquer comme terminé") {
            val current = db.get(owner, CloudTable.REMINDERS, row.id)
            if (owner == row.owner && current != null) {
                db.change(row.owner, row.table, row.id, current.copyData().put("completed", !done))
                cloud.changed(row.owner)
                render()
            }
        }
        button("Supprimer le rappel") { removeRow(row, "Supprimer ce rappel ?") }
        gap()
    }
}

private fun MainActivity.newReminder() {
    val account = owner
    val fields = dialogFields()
    val name = textField("Titre du rappel", maxLength = 300)
    fields.addView(name, -1, -2)
    val notify = SwitchCompat(this).apply { text = "Afficher une notification à l’heure choisie" }
    fields.addView(notify, -1, -2)
    saveDialog("Ajouter un rappel", fields, "Choisir la date") {
        val title = name.text.toString().trim()
        if (title.isEmpty()) {
            name.error = "Saisis un titre"
            return@saveDialog false
        }
        val date = Calendar.getInstance()
        DatePickerDialog(this, { _, year, month, day ->
            TimePickerDialog(this, { _, hours, minutes ->
                if (account == owner) {
                    date.set(year, month, day, hours, minutes, 0)
                    date.set(Calendar.MILLISECOND, 0)
                    val data = rowData().put("title", title).put("due_at", timestamp(date.time)).put("completed", false)
                    db.change(account, CloudTable.REMINDERS, data.getString("id"), data)
                    cloud.changed(account)
                    render()
                    if (notify.isChecked) {
                        if (!ReminderNotificationJob.schedule(this, account, data.getString("id"), date.timeInMillis)) {
                            notice("Rappel enregistré. Android n’a pas pu planifier sa notification.")
                        } else if (!ReminderNotificationJob.canNotify(this)) configureRuntimeAccess(AppAccess.REMINDERS)
                    }
                }
            }, date.get(Calendar.HOUR_OF_DAY), date.get(Calendar.MINUTE), true).show()
        }, date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH)).show()
        true
    }
}

internal fun MainActivity.historyScreen() {
    label("Historique des actions Android", large = true)
    val rows = db.list(owner, CloudTable.ACTION_LOGS).sortedByDescending { it.data.optString("created_at") }
    label("Les ouvertures et brouillons sont des demandes transmises à Android, pas des confirmations d’envoi.")
    if (rows.isEmpty()) label("Aucune action Android enregistrée.")
    rows.forEach { row ->
        val action = row.data.optString("action")
        val name = routineShortcuts.firstOrNull { it.id == action }?.title
            ?: if (action == "settings") "Paramètres Android" else action
        label(name, strong = true)
        val state = when (row.data.optString("status")) {
            "completed" -> if (action == "volume" || action == "reminder") "Action enregistrée" else "Demande transmise à Android"
            "failed" -> "Échec"
            "cancelled" -> "Annulée"
            else -> "Demandée"
        }
        label("$state · ${dateLabel(row.data.optString("created_at"))}")
    }
}

internal const val DOCUMENT_REQUEST = 21
private val documentTypes = arrayOf("image/png", "image/jpeg", "application/pdf", "text/plain")

internal fun MainActivity.documentsScreen() {
    label("Documents", large = true)
    label("OMNIAI conserve le nom, le type et la taille des fichiers sélectionnés.")
    button("Ajouter un document", primary = true) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, documentTypes)
        try {
            pickerOwner = owner
            startActivityForResult(intent, DOCUMENT_REQUEST)
        } catch (_: ActivityNotFoundException) {
            pickerOwner = null
            notice("Le sélecteur Android est indisponible.")
        }
    }
    val documents = db.list(owner, CloudTable.DOCUMENTS)
    if (documents.isEmpty()) label("Aucun document.")
    documents.forEach { row ->
        label(row.data.getString("name"), strong = true)
        label("${row.data.getInt("size_bytes")} octets")
        button("Supprimer la fiche") { removeRow(row, "Supprimer la fiche de ce document ?") }
    }
}

internal fun MainActivity.importDocument(result: Int, uri: Uri?) {
    val account = pickerOwner
    pickerOwner = null
    if (result != Activity.RESULT_OK || account == null || account != owner || uri?.scheme != "content") return
    try {
        val type = contentResolver.getType(uri)
        if (type !in documentTypes) {
            notice("Choisis un fichier PNG, JPEG, PDF ou texte.")
            return
        }
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val metadata = contentResolver.query(uri, columns, null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(1)) it.getString(0) to it.getLong(1) else null
        }
        if (metadata == null || metadata.second !in 0L..1_048_576L) {
            notice("La taille doit être connue et inférieure ou égale à 1 Mio.")
            return
        }
        val value = rowData().put("name", metadata.first?.take(255)?.ifBlank { "Document" } ?: "Document")
            .put("mime_type", type).put("size_bytes", metadata.second)
        db.change(account, CloudTable.DOCUMENTS, value.getString("id"), value)
        cloud.changed(account)
        render()
    } catch (_: SecurityException) {
        notice("Android a refusé l’accès aux informations du fichier.")
    } catch (_: RuntimeException) {
        notice("Les informations du fichier sont indisponibles.")
    }
}

private fun MainActivity.removeRow(row: LocalRow, question: String) {
    confirm(question) {
        if (owner == row.owner) {
            db.remove(row)
            if (row.table == CloudTable.AUTOMATIONS) DailyRoutineReminder.update(this, row.owner, row.id, "")
            cloud.changed(row.owner)
            render()
        }
    }
}

private fun MainActivity.dialogFields() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(20), dp(8), dp(20), 0)
}

private fun MainActivity.choice(labels: List<String>) = Spinner(this).apply {
    adapter = ArrayAdapter(this@choice, android.R.layout.simple_spinner_item, labels).apply {
        setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
    }
}

private fun MainActivity.saveDialog(
    title: String,
    fields: LinearLayout,
    button: String = "Enregistrer",
    save: () -> Boolean
) {
    val dialog = AlertDialog.Builder(this).setTitle(title).setView(fields)
        .setNegativeButton("Annuler", null).setPositiveButton(button, null).create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (save()) dialog.dismiss()
        }
    }
    dialog.show()
}

private fun dateLabel(raw: String): String {
    val clean = raw.replace(Regex("\\.[0-9]+(?=[Z+-])"), "").replace("+00:00", "Z")
    val date = runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.parse(clean)
    }.getOrNull()
    return if (date == null) raw else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(date)
}
