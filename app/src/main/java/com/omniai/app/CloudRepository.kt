package com.omniai.app

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

internal class OmniaiApplication : Application() {
    val cloud by lazy { CloudRepository(this) }
    private val aiDelegate = lazy { LocalAi(this) }
    val localAi by aiDelegate
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW && aiDelegate.isInitialized()) localAi.releaseResident()
    }
}

internal class CloudSyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        (application as OmniaiApplication).cloud.runSync { retry -> jobFinished(params, retry) }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}

internal class CloudRepository(private val context: Context) {
    val data = LocalData(context)
    private val api = SupabaseApi()
    private val changes = AtomicLong()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val vault by lazy { SessionVault(context) }
    private val consent = context.getSharedPreferences("sync_consent", Context.MODE_PRIVATE)
    private val revocations = mutableListOf<Session>()
    private val scheduler = context.getSystemService(JobScheduler::class.java)
    @Volatile private var session: Session? = null
    @Volatile private var signingOut = false
    @Volatile var ready = false
        private set
    @Volatile var status = "Chargement des données locales…"
        private set

    val owner get() = session?.userId ?: GUEST
    val email get() = session?.email
    fun settings(owner: String = this.owner) =
        SettingsData.decode(data.get(owner, CloudTable.PREFERENCES, owner)?.data)

    fun syncAllowed(account: String, chat: Boolean): Boolean =
        account != GUEST && consent.getBoolean(if (chat) "chat_$account" else "data_$account", false)

    fun setSyncAllowed(account: String, chat: Boolean, allowed: Boolean) {
        if (account == GUEST || account != owner) return
        consent.edit().putBoolean(if (chat) "chat_$account" else "data_$account", allowed).apply()
        if (chat) saveSettings(account, settings(account).copy(chat = allowed))
        changed(account)
        if (!allowed && !syncAllowed(account, !chat)) scheduler.cancel(PERIODIC)
    }

    private fun canSync(account: String, table: CloudTable) = syncAllowed(account, table.isChat)

    init {
        worker.execute {
            try {
                val saved = vault.load()
                session = saved.optJSONObject("active")?.let(Session::decode)
                saved.optJSONArray("revocations")?.let { list ->
                    for (index in 0 until list.length()) revocations.add(Session.decode(list.getJSONObject(index)))
                }
                status = if (session == null) "Mode local" else "Session restaurée · synchronisation en attente"
                if (session != null || revocations.isNotEmpty()) schedule()
            } catch (_: Exception) {
                status = "Session locale illisible. Reconnecte-toi."
            } finally {
                ready = true
            }
        }
    }

    fun signup(email: String, password: String, result: (Result<String>) -> Unit) {
        execute(result) {
            api.auth("signup", "POST", credentials(email, password))
            "Si l’adresse peut être inscrite, Supabase enverra un lien de confirmation. Valide-le, puis connecte-toi ici."
        }
    }

    fun resend(email: String, result: (Result<String>) -> Unit) {
        execute(result) {
            api.auth("resend", "POST", JSONObject().put("type", "signup").put("email", email))
            "Vérifie ta boîte email pour le lien de confirmation."
        }
    }

    fun signIn(email: String, password: String, result: (Result<String>) -> Unit) {
        execute(result) {
            check(session == null) { "Déconnecte le compte actuel pour en changer." }
            val signedIn = Session.fromAuth(api.auth("token?grant_type=password", "POST", credentials(email, password)))
            store(signedIn)
            status = "Connecté · synchronisation en attente"
            schedule()
            "Connecté."
        }
    }

    fun signOut(result: (Result<String>) -> Unit) {
        signingOut = true
        execute(result) {
            try {
                val active = session ?: return@execute "Déconnecté."
                revocations.add(active)
                try {
                    store(null)
                } catch (failure: Exception) {
                    revocations.remove(active)
                    throw failure
                }
                DailyRoutineReminder.cancelFor(context, active.userId)
                status = "Mode local"
                schedule()
                runSync()
                "Déconnecté de cet appareil. La session distante sera révoquée dès que le réseau le permettra."
            } finally {
                signingOut = false
            }
        }
    }

    fun askAssistant(account: String, prompt: JSONObject, operation: AssistantOperation, result: (Result<AssistantAnswer>) -> Unit) {
        execute(result) {
            check(!operation.canceled)
            val current = session?.takeIf { it.userId == account && !signingOut }
                ?: error("Connecte-toi à Supabase pour utiliser le serveur.")
            val active = activeSession(current)
            api.assistant(active.access, prompt, operation)
        }
    }

    fun requestMedia(account: String, body: JSONObject, task: AssistantOperation,
                     result: (Result<JSONObject>) -> Unit) {
        execute(result) {
            check(!task.canceled && !signingOut)
            val active = activeSession(checkNotNull(session?.takeIf { it.userId == account }))
            check(!task.canceled && session?.userId == account && !signingOut)
            api.media(active.access, body, task)
        }
    }

    fun requestPhoto(account: String, body: JSONObject, operation: AssistantOperation,
                     result: (Result<PhotoGenerationResponse>) -> Unit) {
        execute(result) {
            check(!operation.canceled)
            val current = session?.takeIf { it.userId == account && !signingOut }
                ?: error("Connecte-toi à ton compte OMNIAI.")
            val active = activeSession(current)
            check(!operation.canceled && session?.userId == account && !signingOut)
            api.photo(active.access, body, operation)
        }
    }

    fun saveSettings(owner: String, settings: SettingsData) {
        val previous = data.get(owner, CloudTable.PREFERENCES, owner)
        val values = settings.encode()
        if (owner != GUEST) {
            val baseline = SettingsData.decode(previous?.data).encode()
            val existing = previous?.takeIf { it.pending }?.data?.optJSONArray("local_changes")
            val dirty = if (existing == null) emptySet() else (0 until existing.length())
                .map { existing.getString(it) }.toSet()
            val changed = values.keys().asSequence().filter { values.get(it) != baseline.get(it) }.toSet()
            if (changed.isEmpty()) return
            values.put("local_changes", JSONArray(dirty + changed))
        }
        data.change(owner, CloudTable.PREFERENCES, owner, values)
        changed(owner)
    }

    fun changed(owner: String) {
        if (owner != GUEST && owner == this.owner) {
            changes.incrementAndGet()
            schedule()
        }
    }

    fun diagnose(result: (Result<String>) -> Unit) {
        execute(result) {
            val auth = api.auth("settings")
            val emailEnabled = auth.optJSONObject("external")?.optBoolean("email") == true
            val confirmation = emailEnabled && !auth.optBoolean("mailer_autoconfirm")
            val current = session
            val access = if (current == null) "Connecte-toi pour tester l’accès aux tables."
                else {
                    val active = activeSession(current)
                    api.auth("user", token = active.access)
                    val tables = CloudTable.entries.filter { canSync(active.userId, it) }
                    tables.forEach { api.probe(it, active.access, active.userId) }
                    if (tables.isEmpty()) "Session valide · synchronisation désactivée sur cet appareil."
                    else "Session valide · ${tables.size} tables accessibles avec les droits du compte."
                }
            "Supabase joignable · email ${if (emailEnabled) "activé" else "désactivé"} · confirmation ${if (confirmation) "requise" else "non requise"}.\n$access"
        }
    }

    fun runSync(done: (Boolean) -> Unit = {}) {
        worker.execute {
            val before = changes.get()
            val retry = try {
                sync()
            } catch (failure: Exception) {
                status = errorText(failure)
                shouldRetry(failure)
            }
            main.post { done(retry || before != changes.get()) }
        }
    }

    private fun sync(): Boolean {
        if (signingOut) return false
        val retryRevocations = revokeEndedSessions()
        val original = session ?: return retryRevocations
        if (CloudTable.entries.none { canSync(original.userId, it) }) {
            status = "Synchronisation désactivée sur cet appareil."
            return retryRevocations
        }
        val active = activeSession(original)
        status = "Synchronisation en cours…"
        var failed = false
        for (table in CloudTable.entries) {
            if (signingOut) return retryRevocations
            if (!canSync(active.userId, table)) continue
            val ok = syncTable(active, table)
            failed = failed || !ok
        }
        status = if (failed) "Certaines modifications restent en attente. Ouvre le diagnostic Supabase."
            else "Synchronisé à ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())}"
        return retryRevocations
    }

    private fun syncTable(active: Session, table: CloudTable): Boolean {
        var success = true
        for (row in data.pending(active.userId, table)) {
            if (signingOut || !canSync(active.userId, table)) return success
            try {
                api.push(row, active.access)
                data.synced(row)
            } catch (failure: HttpFailure) {
                if (failure.retryable || failure.status == 401) throw failure
                success = false
            }
        }
        val remote = mutableListOf<JSONObject>()
        var after: String? = null
        try {
            do {
                if (signingOut || !canSync(active.userId, table)) return success
                val page = api.rows(table, active.access, active.userId, after)
                for (index in 0 until page.length()) remote.add(page.getJSONObject(index))
                if (page.length() == 0 || table == CloudTable.PREFERENCES) break
                val next = table.id(page.getJSONObject(page.length() - 1))
                check(next != after) { "Pagination Supabase interrompue." }
                after = next
            } while (true)
        } catch (failure: HttpFailure) {
            if (failure.retryable || failure.status == 401) throw failure
            return false
        }
        if (canSync(active.userId, table)) data.reconcile(active.userId, table, remote)
        return success
    }

    private fun activeSession(current: Session): Session {
        if (current.expires > System.currentTimeMillis() / 1000 + 60) return current
        try {
            val updated = refresh(current)
            check(updated.userId == current.userId)
            store(updated)
            return updated
        } catch (failure: HttpFailure) {
            if (sessionEnded(failure)) {
                DailyRoutineReminder.cancelFor(context, current.userId)
                scheduler.cancel(PERIODIC)
                store(null)
            }
            throw failure
        }
    }

    private fun refresh(current: Session): Session = Session.fromAuth(api.auth(
        "token?grant_type=refresh_token", "POST", JSONObject().put("refresh_token", current.refresh)
    ))

    private fun revokeEndedSessions(): Boolean {
        var retry = false
        for (old in revocations.toList()) {
            var target = old
            try {
                if (old.expires <= System.currentTimeMillis() / 1000 + 60) {
                    target = refresh(old)
                    check(target.userId == old.userId)
                    revocations[revocations.indexOf(old)] = target
                    store(session)
                }
                api.auth("logout?scope=local", "POST", token = target.access)
                revocations.remove(target)
                store(session)
            } catch (failure: HttpFailure) {
                if (sessionEnded(failure)) {
                    revocations.remove(target)
                    store(session)
                } else retry = true
            } catch (_: IOException) {
                retry = true
            }
        }
        return retry
    }

    private fun store(active: Session?) {
        vault.save(active, revocations)
        session = active
    }

    private fun credentials(email: String, password: String) =
        JSONObject().put("email", email).put("password", password)

    private fun <T> execute(callback: (Result<T>) -> Unit, action: () -> T) {
        worker.execute {
            val result = runCatching(action)
            main.post { callback(result) }
        }
    }

    private fun schedule() {
        val component = ComponentName(context, CloudSyncJob::class.java)
        val scheduled = scheduler.allPendingJobs.map { it.id }.toSet()
        val enabled = syncAllowed(owner, false) || syncAllowed(owner, true)
        if (!enabled) scheduler.cancel(PERIODIC)
        if (!enabled && revocations.isEmpty()) return
        if (SYNC !in scheduled) scheduler.schedule(JobInfo.Builder(SYNC, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
        if (enabled && PERIODIC !in scheduled) scheduler.schedule(JobInfo.Builder(PERIODIC, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setPeriodic(15 * 60_000L).build())
    }

    private fun sessionEnded(error: HttpFailure) = error.code in setOf(
        "refresh_token_not_found", "refresh_token_already_used", "session_not_found", "session_expired", "bad_jwt"
    )

    private fun shouldRetry(error: Exception) =
        if (error is HttpFailure) error.retryable else error is IOException && error !is SSLException

    companion object {
        private const val SYNC = 81
        private const val PERIODIC = 82
    }
}

internal fun errorText(failure: Throwable): String = when (failure) {
    is HttpFailure -> when {
        failure.code == "email_not_confirmed" -> "Ouvre le lien reçu par email avant de te connecter."
        failure.code == "invalid_credentials" -> "Adresse email ou mot de passe incorrect."
        failure.code == "weak_password" -> "Choisis un mot de passe plus long et plus difficile à deviner."
        failure.status == 429 -> "Trop de demandes. Réessaie dans quelques minutes."
        failure.status == 401 -> "Session refusée par Supabase. Reconnecte-toi."
        failure.status == 403 || failure.code == "42501" -> "Accès refusé par Supabase (droits ou règles RLS)."
        else -> "Supabase a répondu HTTP ${failure.status}${failure.code.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()}."
    }
    is SSLException -> "La connexion sécurisée a échoué. Vérifie la date de l’appareil et le réseau."
    is IOException -> "Réseau indisponible. Les données locales restent accessibles."
    is IllegalStateException, is IllegalArgumentException -> failure.message ?: "Vérifie les informations saisies."
    else -> "Une erreur est survenue. Réessaie."
}
