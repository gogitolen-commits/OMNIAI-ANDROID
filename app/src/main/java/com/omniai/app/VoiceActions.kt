package com.omniai.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.PersistableBundle
import android.provider.CalendarContract
import android.provider.AlarmClock
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar
import java.util.Locale

internal enum class ActionState { COMPLETED, HANDOFF, FAILED, ATTENTION }

internal data class ActionOutcome(val message: String, val state: ActionState) {
    val canContinue: Boolean get() = state == ActionState.COMPLETED
}

private class ActionUnavailable(message: String) : RuntimeException(message)

internal class VoiceActionRunner(private val context: Context, private val launch: (Intent) -> Unit) {
    private val cloud get() = (context.applicationContext as OmniaiApplication).cloud

    fun perform(command: VoiceCommand): String = performTracked(command).message

    fun performTracked(command: VoiceCommand): ActionOutcome = try {
        when (command) {
            is VoiceCommand.Open -> ActionOutcome(openApp(command.name), ActionState.HANDOFF)
            is VoiceCommand.Settings -> ActionOutcome(openSettings(command.section), ActionState.HANDOFF)
            is VoiceCommand.Volume -> ActionOutcome(volume(command), ActionState.COMPLETED)
            is VoiceCommand.Timer -> {
                launch(Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, command.seconds)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                ActionOutcome("Minuteur demandé à l’horloge Android.", ActionState.HANDOFF)
            }
            is VoiceCommand.Alarm -> ActionOutcome(alarm(command.time), ActionState.HANDOFF)
            is VoiceCommand.Reminder -> reminder(command)
            is VoiceCommand.CalendarDraft -> ActionOutcome(calendar(command), ActionState.HANDOFF)
            is VoiceCommand.Pause -> ActionOutcome("Pause de ${command.seconds} secondes.", ActionState.COMPLETED)
            is VoiceCommand.MapSearch -> {
                val query = android.net.Uri.encode(command.place)
                launch(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=$query")))
                ActionOutcome("J’ouvre la recherche dans l’application cartographique.", ActionState.HANDOFF)
            }
            is VoiceCommand.Routine -> ActionOutcome("Ouvre la routine dans la fenêtre de l’assistant.", ActionState.ATTENTION)
            is VoiceCommand.Draft -> ActionOutcome(draft(command), ActionState.HANDOFF)
            VoiceCommand.Notifications -> ActionOutcome(NotificationOverview.read(context), ActionState.COMPLETED)
            VoiceCommand.Help -> ActionOutcome(examples, ActionState.COMPLETED)
            VoiceCommand.Stop -> ActionOutcome("Arrêté.", ActionState.ATTENTION)
        }
    } catch (failure: ActionUnavailable) {
        ActionOutcome(failure.message.orEmpty(), ActionState.FAILED)
    } catch (_: SecurityException) {
        ActionOutcome("Android a refusé cette action sur cet appareil.", ActionState.FAILED)
    } catch (_: ActivityNotFoundException) {
        ActionOutcome("Aucune application compatible n’est disponible.", ActionState.FAILED)
    } catch (_: RuntimeException) {
        ActionOutcome("Cette action est indisponible sur cet appareil.", ActionState.FAILED)
    }

    private fun openApp(name: String): String {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0).filter { it.activityInfo.enabled }
        val query = VoiceCommands.normalize(name)
        val exact = apps.filter {
            VoiceCommands.normalize(it.loadLabel(pm).toString()) == query ||
                VoiceCommands.normalize(it.activityInfo.packageName) == query
        }
        val matches = (if (exact.isNotEmpty()) exact else apps.filter {
            val label = VoiceCommands.normalize(it.loadLabel(pm).toString())
            query.length > 2 && (label.startsWith(query) || " $label ".contains(" $query "))
        }).distinctBy { it.activityInfo.packageName }
        if (matches.isEmpty()) throw ActionUnavailable("Je n’ai pas trouvé cette application.")
        if (matches.size > 1) {
            throw ActionUnavailable("Plusieurs applications correspondent. Précise le nom, par exemple " +
                matches.take(3).joinToString(", ") { it.loadLabel(pm).toString() } + ".")
        }
        val candidate = matches.single()
        val target = ComponentName(candidate.activityInfo.packageName, candidate.activityInfo.name)
        launch(Intent(intent).setComponent(target))
        record("open_app")
        return "J’ouvre " + candidate.loadLabel(pm) + "."
    }

    private fun openSettings(section: String): String {
        val settings = when (section) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "volume" -> Settings.ACTION_SOUND_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "calendar" -> return openCalendar()
            else -> Settings.ACTION_SETTINGS
        }
        launch(Intent(settings))
        record(section)
        return "J’ouvre le réglage Android."
    }

    private fun openCalendar(): String {
        val time = android.content.ContentUris.withAppendedId(
            CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build(), System.currentTimeMillis())
        launch(Intent(Intent.ACTION_VIEW, time))
        return "J’ouvre le calendrier."
    }

    private fun calendar(command: VoiceCommand.CalendarDraft): String {
        val date = Calendar.getInstance()
        val now = date.timeInMillis
        date.set(Calendar.HOUR_OF_DAY, command.time.hour)
        date.set(Calendar.MINUTE, command.time.minute)
        date.set(Calendar.SECOND, 0)
        date.set(Calendar.MILLISECOND, 0)
        if (command.time.tomorrow || date.timeInMillis <= now) date.add(Calendar.DAY_OF_YEAR, 1)
        launch(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, command.title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, date.timeInMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, date.timeInMillis + 30 * 60_000L))
        return "Vérifie le rendez-vous dans le calendrier avant de l’enregistrer."
    }

    private fun volume(command: VoiceCommand.Volume): String {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        if (audio.isVolumeFixed) throw ActionUnavailable("Le volume est géré par l’appareil audio connecté.")
        if (command.percent != null) {
            val max = audio.getStreamMaxVolume(stream)
            val min = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0
            val step = min + ((max - min) * command.percent + 50) / 100
            audio.setStreamVolume(stream, step, AudioManager.FLAG_SHOW_UI)
        } else {
            audio.adjustStreamVolume(stream, command.direction, AudioManager.FLAG_SHOW_UI)
        }
        record("volume")
        return "Volume multimédia réglé."
    }

    private fun alarm(time: VoiceTime): String {
        val now = Calendar.getInstance()
        val laterToday = time.hour * 60 + time.minute > now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        if (time.tomorrow && laterToday) {
            launch(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            return "L’horloge doit valider la date de demain."
        }
        launch(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, time.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, time.minute).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        record("alarm")
        return "Alarme demandée à " + spokenTime(time) + "."
    }

    private fun reminder(command: VoiceCommand.Reminder): ActionOutcome {
        val owner = cloud.owner
        val date = Calendar.getInstance()
        val now = date.timeInMillis
        date.set(Calendar.HOUR_OF_DAY, command.time.hour)
        date.set(Calendar.MINUTE, command.time.minute)
        date.set(Calendar.SECOND, 0)
        date.set(Calendar.MILLISECOND, 0)
        if (command.delayMinutes != null) date.timeInMillis = now + command.delayMinutes * 60_000L
        else if (command.time.tomorrow || date.timeInMillis <= now) date.add(Calendar.DAY_OF_YEAR, 1)
        val data = rowData().put("title", command.title).put("due_at", timestamp(date.time)).put("completed", false)
        val id = data.getString("id")
        cloud.data.change(owner, CloudTable.REMINDERS, id, data)
        cloud.changed(owner)
        record("reminder")
        val scheduled = ReminderNotificationJob.schedule(context, owner, id, date.timeInMillis)
        return if (scheduled && ReminderNotificationJob.canNotify(context)) {
            val time = VoiceTime(date.get(Calendar.HOUR_OF_DAY), date.get(Calendar.MINUTE), false)
            ActionOutcome("Rappel enregistré à " + spokenTime(time) + ".", ActionState.COMPLETED)
        } else ActionOutcome("Rappel enregistré. Les notifications OMNIAI sont indisponibles.", ActionState.ATTENTION)
    }

    private fun draft(command: VoiceCommand.Draft): String {
        launch(Intent(context, DraftActivity::class.java)
            .putExtra("channel", command.channel).putExtra("recipient", command.recipient)
            .putExtra("draft", command.body))
        record(command.channel + "_draft")
        return if (command.channel == "call") "Vérifie le destinataire de l’appel." else "Le brouillon est prêt à vérifier."
    }

    private fun record(action: String) {
        val owner = cloud.owner
        val data = rowData().put("action", action).put("status", "completed")
        cloud.data.change(owner, CloudTable.ACTION_LOGS, data.getString("id"), data)
        cloud.changed(owner)
    }

    private fun spokenTime(time: VoiceTime) =
        String.format(Locale.FRANCE, "%d h %02d", time.hour, time.minute)

    companion object {
        const val examples = "Essaie « Ouvre Chrome », « Mets le volume à 40 % » ou « Rappelle-moi à 18 h de réviser ». Pour enchaîner, dis « puis »."
    }
}

internal class ReminderNotificationJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val cloud = (application as OmniaiApplication).cloud
        if (!cloud.ready) {
            android.os.Handler(mainLooper).post { jobFinished(params, true) }
            return true
        }
        val owner = params.extras.getString("owner") ?: return false
        val id = params.extras.getString("reminder") ?: return false
        if (owner != cloud.owner || !canNotify(this)) return false
        val reminder = cloud.data.get(owner, CloudTable.REMINDERS, id) ?: return false
        if (reminder.data.optBoolean("completed")) return false

        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Rappels OMNIAI", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(this, params.jobId, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val notification = builder.setSmallIcon(R.drawable.ic_omniai)
            .setContentTitle("Rappel OMNIAI").setContentText(reminder.data.getString("title"))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build()
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            manager.notify(params.jobId, notification)
        }
        return false
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val CHANNEL = "omniai_reminders"
        private const val FIRST_JOB = 10_000

        fun canNotify(context: Context) = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

        fun schedule(context: Context, owner: String, id: String, due: Long): Boolean {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val extras = PersistableBundle().apply {
                putString("owner", owner)
                putString("reminder", id)
            }
            val pending = scheduler.allPendingJobs
            val previous = pending.firstOrNull {
                it.service.className == ReminderNotificationJob::class.java.name &&
                    it.extras.getString("owner") == owner && it.extras.getString("reminder") == id
            }
            val activeIds = pending.map { it.id }.toSet()
            val jobId = previous?.id ?: generateSequence(FIRST_JOB) { it + 1 }.first { it !in activeIds }
            val job = JobInfo.Builder(jobId, ComponentName(context, ReminderNotificationJob::class.java))
                .setExtras(extras).setPersisted(true)
                .setMinimumLatency((due - System.currentTimeMillis()).coerceAtLeast(0))
                .setOverrideDeadline((due - System.currentTimeMillis()).coerceAtLeast(0) + 60_000)
                .build()
            return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
        }
    }
}
