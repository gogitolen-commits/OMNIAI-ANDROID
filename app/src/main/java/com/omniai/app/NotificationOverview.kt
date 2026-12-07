package com.omniai.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat

class NotificationOverview : NotificationListenerService() {
    override fun onListenerConnected() {
        active = this
    }

    override fun onListenerDisconnected() {
        if (active === this) active = null
    }

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }

    private fun summary(): String {
        val publicCategories = setOf(Notification.CATEGORY_EVENT, Notification.CATEGORY_REMINDER,
            Notification.CATEGORY_PROGRESS, Notification.CATEGORY_TRANSPORT)
        val countByApp = activeNotifications.orEmpty()
            .filter {
                val notification = it.notification
                it.packageName != packageName && !it.isOngoing && !ScreenPrivacy.blocksSource(it.packageName) &&
                    notification.visibility == Notification.VISIBILITY_PUBLIC && notification.category in publicCategories &&
                    notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
            }
            .groupingBy { it.packageName }.eachCount()
        return countByApp.entries.sortedByDescending { it.value }.take(12).joinToString("\n") { (name, count) ->
            val label = runCatching { packageManager.getApplicationInfo(name, 0).loadLabel(packageManager) }
                .getOrDefault(name)
            "$label · $count"
        }.ifEmpty { "Aucune notification publique active à résumer." }
    }

    companion object {
        @Volatile private var active: NotificationOverview? = null

        internal fun read(context: android.content.Context): String {
            if (isDeviceLocked(context)) return "Déverrouille l’appareil pour continuer."
            if (context.packageName !in NotificationManagerCompat.getEnabledListenerPackages(context)) {
                return "Accorde l’accès dans les réglages Android pour consulter ce résumé à la demande."
            }
            val listener = active ?: return "Android n’a pas encore relié le service. Réessaie dans quelques secondes."
            return runCatching { listener.summary() }.getOrDefault("Android a refusé l’accès aux notifications.")
        }
    }
}
