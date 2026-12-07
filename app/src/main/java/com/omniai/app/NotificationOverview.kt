package com.omniai.app

import android.app.NotificationManager
import android.content.Context

internal object NotificationOverview {
    fun read(context: Context): String {
        if (isDeviceLocked(context)) return "Déverrouille l’appareil pour continuer."
        if (!ReminderNotificationJob.canNotify(context)) return "Les notifications OMNIAI sont désactivées."
        val manager = context.getSystemService(NotificationManager::class.java)
        val count = manager.activeNotifications.count { it.packageName == context.packageName }
        return when (count) {
            0 -> "Aucun rappel OMNIAI dans les notifications actives."
            1 -> "Un rappel OMNIAI est actif."
            else -> "$count rappels OMNIAI sont actifs."
        }
    }
}
