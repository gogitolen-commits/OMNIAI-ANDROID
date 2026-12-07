package com.omniai.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings

internal enum class AppAccess(val permission: String, val title: String, val rationale: String, val request: Int) {
    MICROPHONE(Manifest.permission.RECORD_AUDIO, "Microphone",
        "Autorise OMNIAI à écouter les commandes vocales et « Hey OMNIAI » à ta demande. Tu peux toujours écrire une commande.", 23),
    REMINDERS(Manifest.permission.POST_NOTIFICATIONS, "Notifications de rappel",
        "Autorise OMNIAI à afficher ses rappels et ses routines quotidiennes. Tu peux garder tes rappels dans l’application.", 24)
}

internal enum class AccessAction { NONE, REQUEST, SETTINGS }

internal fun accessAction(granted: Boolean, requested: Boolean, rationale: Boolean): AccessAction = when {
    granted -> AccessAction.NONE
    requested && !rationale -> AccessAction.SETTINGS
    else -> AccessAction.REQUEST
}

internal fun Activity.configureRuntimeAccess(access: AppAccess) {
    if (access == AppAccess.REMINDERS && Build.VERSION.SDK_INT < 33) {
        openAppAccessSettings(notifications = true)
        return
    }
    val granted = checkSelfPermission(access.permission) == PackageManager.PERMISSION_GRANTED
    val settings = getSharedPreferences("runtime_access", Context.MODE_PRIVATE)
    val action = accessAction(granted, settings.getBoolean(access.name, false),
        shouldShowRequestPermissionRationale(access.permission))
    if (action == AccessAction.NONE && access == AppAccess.REMINDERS) {
        openAppAccessSettings(notifications = true)
        return
    }
    if (action == AccessAction.NONE) return
    AlertDialog.Builder(this).setTitle(access.title)
        .setMessage(access.rationale)
        .setNegativeButton("Plus tard", null)
        .setPositiveButton(if (action == AccessAction.SETTINGS) "Ouvrir les paramètres" else "Continuer") { _, _ ->
            if (action == AccessAction.SETTINGS) openAppAccessSettings(notifications = access == AppAccess.REMINDERS)
            else {
                settings.edit().putBoolean(access.name, true).apply()
                requestPermissions(arrayOf(access.permission), access.request)
            }
        }.show()
}

internal fun Activity.openAppAccessSettings(notifications: Boolean = false) {
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    val primary = if (notifications && Build.VERSION.SDK_INT >= 26) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    } else details
    runCatching { startActivity(primary) }.recoverCatching {
        if (primary === details) throw it
        startActivity(details)
    }.onFailure {
        android.widget.Toast.makeText(this, "Ouvre les paramètres Android et sélectionne OMNIAI dans Applications.",
            android.widget.Toast.LENGTH_LONG).show()
    }
}
