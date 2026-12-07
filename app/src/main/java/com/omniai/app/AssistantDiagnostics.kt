package com.omniai.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal object AssistantDiagnostics {
    fun network(context: Context): String {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork)
        return when {
            capabilities == null -> "Aucun réseau actif"
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> "Internet détecté par Android"
            else -> "Réseau actif, accès Internet non confirmé"
        }
    }

    fun snapshot(context: Context, ai: LocalAi): String = buildString {
        appendLine("Android ${Build.VERSION.RELEASE} · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
        appendLine(network(context))
        appendLine(if (ai.ready) "Modèle local installé" else "Modèle local absent ou incompatible")
        appendLine(if (hasMicrophone(context)) "Micro autorisé" else "Micro non autorisé")
        appendLine(if (isScreenContextEnabled(context)) "Contexte d’écran autorisé" else "Contexte d’écran désactivé")
        append(if (context.getSystemService(PowerManager::class.java).isPowerSaveMode) "Économie de batterie active"
            else "Économie de batterie désactivée")
    }

    fun failure(error: Throwable): String? = when (error) {
        is UnknownHostException -> "Adresse du serveur introuvable. Vérifie le réseau ou le DNS."
        is SocketTimeoutException -> "Le serveur a mis trop de temps à répondre."
        is SSLException -> "La connexion sécurisée a échoué."
        is HttpFailure -> when (error.status) {
            429 -> "Le serveur limite temporairement les requêtes."
            in 500..599 -> "Le serveur est momentanément indisponible."
            else -> null
        }
        else -> null
    }
}
