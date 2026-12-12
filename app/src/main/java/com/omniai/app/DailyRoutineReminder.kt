package com.omniai.app

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.util.Calendar

class DailyRoutineReminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)) {
            preferences(context).all.forEach { (id, stored) ->
                val value = stored as? String ?: return@forEach
                if ('|' in value) update(context, value.substringBefore('|'), id, value.substringAfter('|'))
            }
            return
        }
        val id = intent.data?.lastPathSegment ?: return
        val stored = preferences(context).getString(id, null) ?: return
        val owner = stored.substringBefore('|')
        val cloud = (context.applicationContext as OmniaiApplication).cloud
        if (!cloud.ready || owner != cloud.owner || !ReminderNotificationJob.canNotify(context)) return
        val row = cloud.data.get(owner, CloudTable.AUTOMATIONS, id) ?: return
        if (!row.data.optBoolean("enabled") || row.data.optJSONObject("schedule")?.optString("time") != stored.substringAfter('|')) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Routines quotidiennes", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .putExtra("open_routines", true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context)
        val notice = builder.setSmallIcon(R.drawable.ic_omniai).setContentTitle("Routine OMNIAI")
            .setContentText("Une routine quotidienne est prête. Ouvre OMNIAI pour la lancer.")
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build()
        if (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            manager.notify(id, 0, notice)
        }
    }

    companion object {
        private const val CHANNEL = "omniai_daily_routines"
        private fun preferences(context: Context) = context.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE)

        internal fun enabled(context: Context, id: String) = preferences(context).contains(id)

        internal fun update(context: Context, owner: String, id: String, time: String): Boolean {
            val intent = Intent(context, DailyRoutineReminder::class.java)
                .setData(Uri.Builder().scheme("omniai").authority("routine").appendPath(id).build())
            val alarm = context.getSystemService(AlarmManager::class.java)
            if (time.isBlank()) {
                preferences(context).edit().remove(id).apply()
                PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                    ?.let { alarm.cancel(it); it.cancel() }
                return true
            }
            if (!Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]").matches(time)) return false
            val (hour, minute) = time.split(':', limit = 2).map(String::toInt)
            val first = Calendar.getInstance().apply {
                val now = timeInMillis
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
            }
            val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            return runCatching {
                alarm.setInexactRepeating(AlarmManager.RTC_WAKEUP, first.timeInMillis, AlarmManager.INTERVAL_DAY, pending)
                preferences(context).edit().putString(id, "$owner|$time").apply()
                true
            }.getOrElse {
                preferences(context).edit().remove(id).apply()
                runCatching { alarm.cancel(pending); pending.cancel() }
                false
            }
        }

        internal fun cancelFor(context: Context, owner: String) {
            preferences(context).all.filterValues { (it as? String)?.substringBefore('|') == owner }.keys.forEach { update(context, owner, it, "") }
        }
    }
}
