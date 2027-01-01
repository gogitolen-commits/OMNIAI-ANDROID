package com.omniai.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.util.Linkify
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.core.widget.doAfterTextChanged
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    internal val cloud get() = (application as OmniaiApplication).cloud
    private val localAi get() = (application as OmniaiApplication).localAi
    internal val db get() = cloud.data
    internal val owner get() = cloud.owner
    private val main = Handler(Looper.getMainLooper())
    private val assistantWorker = Executors.newSingleThreadExecutor()
    private val localConfig by lazy { getSharedPreferences("app_settings", MODE_PRIVATE) }
    private lateinit var root: LinearLayout
    internal lateinit var panel: LinearLayout
    private lateinit var scroll: ScrollView
    private var tab = "account"
    private var allChats = false
    private var page = ""
    private var firstRun = false
    private var conversation: String? = null
    private var composer: EditText? = null
    private var draft = ""
    private var photoOutput: java.io.File? = null
    private class AssistantState {
        var activity: MainActivity? = null
        var sending = false
        var generatingLocally = false
        var task: AssistantOperation? = null
        var streamChat: Pair<String, String>? = null
        var streamText = ""
        var image: java.io.File? = null
        val visualTurns = mutableListOf<Pair<String, String>>()
        var imageLoad = 0
    }

    private lateinit var assistantState: AssistantState
    private val sending get() = assistantState.sending
    private val generatingLocally get() = assistantState.generatingLocally
    private var chatFeedback: ChatFeedback? = null
    private var streamView: TextView? = null
    private var displayedModelState: List<Any?>? = null
    private var chatCount = 80
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var voiceTarget: Pair<String, String?>? = null
    internal var pickerOwner: String? = null
    private var displayedOwner = GUEST
    private var observedStatus = ""
    private var observedSettings: SettingsData? = null
    private var statusView: TextView? = null
    private val observe = object : Runnable {
        override fun run() {
            if (owner != displayedOwner) {
                clearConversation()
                render()
            } else if (observedSettings != null && owner != GUEST && cloud.settings() != observedSettings) {
                render()
            } else if (statusView != null && cloud.status != observedStatus) {
                observedStatus = cloud.status
                statusView?.text = observedStatus
            } else if ((tab == "account" && page == "local_ai" || assistantState.image != null) && displayedModelState != modelState()) {
                render()
            }
            main.postDelayed(this, 750)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        assistantState = (lastNonConfigurationInstance as? AssistantState ?: AssistantState()).apply {
            activity = this@MainActivity
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val settingsRequested = intent.getBooleanExtra("voice_settings", false) ||
            intent.getBooleanExtra("voice_preferences", false) ||
            intent.getBooleanExtra("open_routines", false) ||
            intent.getBooleanExtra("open_text_chat", false)
        if (savedInstanceState == null && !settingsRequested) {
            openVoiceHome()
            return
        }
        tab = savedInstanceState?.getString("tab")?.takeIf { it in setOf("assistant", "android", "account") } ?: "account"
        page = savedInstanceState?.getString("page").orEmpty()
        photoOutput = savedInstanceState?.getString("camera_file")?.let({ java.io.File(it) })
        allChats = savedInstanceState?.getBoolean("allChats") ?: false
        firstRun = !localConfig.getBoolean("access_guide_seen", false)
        if (firstRun && savedInstanceState == null) {
            tab = "account"
            page = "access_welcome"
        }
        if (!firstRun && savedInstanceState == null && intent.getBooleanExtra("voice_settings", false)) {
            tab = "account"
            page = "access"
        }
        if (!firstRun && savedInstanceState == null && intent.getBooleanExtra("open_routines", false)) {
            tab = "account"
            page = "routines"
        }
        if (!firstRun && savedInstanceState == null && intent.getBooleanExtra("open_text_chat", false)) {
            tab = "assistant"
            page = ""
        }
        conversation = savedInstanceState?.getString("conversation")
        draft = savedInstanceState?.getString("draft").orEmpty()
        pickerOwner = savedInstanceState?.getString("pickerOwner")
        val requestedVoiceOwner = savedInstanceState?.getString("voiceOwner")
        if (requestedVoiceOwner != null) voiceTarget = requestedVoiceOwner to savedInstanceState.getString("voiceChat")
        render()
        waitForSession()
    }

    override fun onStart() {
        super.onStart()
        if (!isFinishing) main.post(observe)
    }

    override fun onResume() {
        super.onResume()
        if (cloud.ready && (page == "access" || tab == "android")) render()
    }

    override fun onStop() {
        main.removeCallbacks(observe)
        speech?.stop()
        super.onStop()
    }

    private fun waitForSession() {
        if (cloud.ready) render()
        else main.postDelayed({ waitForSession() }, 100)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("tab", tab)
        outState.putString("page", page)
        outState.putBoolean("allChats", allChats)
        outState.putString("conversation", conversation)
        outState.putString("draft", draft)
        outState.putString("camera_file", photoOutput?.absolutePath)
        outState.putString("pickerOwner", pickerOwner)
        outState.putString("voiceOwner", voiceTarget?.first)
        outState.putString("voiceChat", voiceTarget?.second)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onRetainNonConfigurationInstance(): Any = assistantState

    override fun onDestroy() {
        if (assistantState.activity === this) assistantState.activity = null
        if (!isChangingConfigurations) {
            cancelAssistantRequest()
            clearVisual()
            photoOutput?.delete()
        }
        main.removeCallbacksAndMessages(null)
        assistantWorker.shutdown()
        speech?.shutdown()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        if (firstRun && page == "sync_access") showPage("access")
        else if (firstRun) finishAccessGuide()
        else if (page.isNotEmpty()) showPage("")
        else if (conversation != null && tab == "assistant") {
            clearConversation()
            render()
        } else if (tab == "assistant" && allChats) {
            allChats = false
            render()
        } else super.onBackPressed()
    }

    internal fun render(bottom: Boolean = false) {
        if (isDestroyed || isFinishing) return
        displayedOwner = owner
        composer = null
        streamView = null
        statusView = null
        observedSettings = null
        val chat = if (cloud.ready && tab == "assistant") {
            conversation?.let { db.get(owner, CloudTable.CONVERSATIONS, it) }.also {
                if (it == null && conversation != null) clearConversation()
            }
        } else null
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GalaxyBackground()
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        if (chat != null) root.addView(chatHeader(chat), -1, -2)
        else if (cloud.ready && !firstRun) {
            root.addView(brandHeader(), -1, -2)

        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val sides = contentSidePadding()
            setPadding(sides, dp(if (chat == null) 17 else 10), sides, dp(18))
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(panel, -1, -2)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        when {
            !cloud.ready -> label("Chargement d’OMNIAI…")
            tab == "android" -> androidScreen()
            tab == "account" -> accountScreen()
            chat != null -> chatScreen(chat)
            else -> assistantHome()
        }
        if (chat != null) addComposer(chat)
        if (cloud.ready && !firstRun) root.addView(navigation(), -1, -2)
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        if (bottom && chat != null) scroll.post { scroll.scrollTo(0, panel.height) }
    }

    private fun brandHeader() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10),dp(4),dp(10),dp(4))
        val nested = page.isNotEmpty() || allChats || tab == "android"
        addView(iconButton(if (nested) Icon.BACK else Icon.MENU,"Navigation") {
            when {
                allChats -> openTextChat()
                nested -> switchTab("account")
                tab == "assistant" -> { allChats = true; render() }
                else -> switchTab("android")
            }
        },dp(48),dp(48))
        val heading = when {
            allChats -> "Conversations"
            tab == "assistant" -> "Chat"
            tab == "android" -> "Android"
            page == "memory" -> "Mémoire"
            page == "routines" -> "Routines"
            page == "local_ai" -> "IA locale"
            else -> "Mon espace"
        }
        addView(displayText(heading,19f,Palette.text,true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0,-2,1f))
        if (tab == "assistant") addView(iconButton(Icon.PLUS,"Nouvelle conversation") {
            allChats = false
            openConversation()
        },dp(48),dp(48))
        else addView(iconButton(Icon.SETTINGS,"Autorisations") { switchTab("account"); showPage("access") },dp(48),dp(48))
    }

    private fun navigation() = bottomTabs(this, if (tab == "assistant") 1 else 3) { index ->
        when (index) {
            0 -> openVoiceHome()
            1 -> if (tab != "assistant" || allChats) openTextChat()
            2 -> openImageStudio()
            3 -> switchTab("account")
        }
    }

    private fun openTextChat() {
        if (firstRun) return
        tab = "assistant"
        page = ""
        allChats = false
        render()
    }

    private fun openVoiceHome() {
        if (!intent.getBooleanExtra("return_to_voice", false)) {
            startActivity(Intent(this, VoiceToolActivity::class.java).putExtra("voice_home", true))
        }
        finish()
    }

    private fun switchTab(next: String) {
        if (next == "assistant") {
            openVoiceHome()
            return
        }
        draft = composer?.text?.toString() ?: draft
        tab = next
        page = ""
        allChats = false
        render()
    }

    internal fun showPage(next: String) {
        page = next
        render()
    }

    private fun clearConversation() {
        cancelAssistantRequest()
        clearVisual()
        conversation = null
        draft = ""
        chatCount = 80
    }

    private fun pinKey(row: LocalRow) = "pin_${row.owner}_${row.id}"
    private fun pinned(row: LocalRow) = localConfig.getBoolean(pinKey(row),false)

    private fun assistantHome() {
        val conversations = db.list(owner, CloudTable.CONVERSATIONS).sortedByDescending { pinned(it) }
        if (allChats) {
            
            if (conversations.isEmpty()) label("Aucune conversation.")
            else {
                val query = field("Rechercher", maxLength = 100)
                val account = owner
                val last = db.list(account, CloudTable.MESSAGES)
                    .groupBy { it.data.optString("conversation_id") }
                val rows = mutableListOf<Pair<LocalRow, View>>()
                val headings = mutableListOf<View>()
                val empty = label("Aucun résultat.").apply { visibility = View.GONE }
                query.doAfterTextChanged {
                    if (owner != account) return@doAfterTextChanged
                    val term = VoiceCommands.normalize(query.text.toString())
                    headings.forEach { it.visibility = if (term.isBlank()) View.VISIBLE else View.GONE }
                    for ((row, view) in rows) {
                        val match = term.isBlank() || VoiceCommands.normalize(row.data.optString("title")).contains(term) ||
                            last[row.id].orEmpty().any { VoiceCommands.normalize(it.data.optString("content")).contains(term) }
                        view.visibility = if (match) View.VISIBLE else View.GONE
                    }
                    empty.visibility = if (rows.none { it.second.visibility == View.VISIBLE }) View.VISIBLE else View.GONE
                }
                var group: Boolean? = null
                for (row in conversations) {
                    if (group != pinned(row)) {
                        group = pinned(row)
                        headings.add(label(if (group == true) "Épinglées" else "Récentes",strong = true))
                    }
                    conversationRow(row, last[row.id]?.firstOrNull()?.data?.optString("content"))
                    rows.add(row to panel.getChildAt(panel.childCount - 1))
                }
            }
            return
        }
        panel.addView(OmniaiMark(this), -1, dp(92))
        label("Que puis-je faire pour toi ?", large = true).gravity = Gravity.CENTER
        panel.addView(composerCard(null), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10)
            bottomMargin = dp(16)
        })
        showVisualTurns()
        gap()
        sectionHeading("Conversations récentes", Icon.CLOCK, if (conversations.isNotEmpty()) "Voir tout" else null)
        if (conversations.isEmpty()) label("Aucune conversation pour le moment.")
        else conversations.take(3).forEach { conversationRow(it) }
    }

    private fun conversationRow(row: LocalRow, preview: String? =
        messages(row.owner, row.id).lastOrNull()?.data?.optString("content")) {
        rowButton(row.data.getString("title"), if (pinned(row)) Icon.PIN else Icon.CHAT, preview) {
            clearConversation()
            conversation = row.id
            render(bottom = true)
        }
    }

    private fun sectionHeading(name: String, icon: Icon, link: String? = null) {
        panel.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
            addView(Glyph(this@MainActivity, icon, Palette.cyan), dp(22), dp(22))
            addView(displayText(name, 17f, Palette.text, medium = true).apply {
                setPadding(dp(7), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (link != null) addView(displayText(link, 14f, Palette.cyan).apply {
                minHeight = dp(44)
                gravity = Gravity.CENTER
                setPadding(dp(9), 0, dp(2), 0)
                setOnClickListener {
                    allChats = true
                    render()
                }
            }, -2, -2)
        }, -1, -2)
    }

    private fun quickActions() {
        val actions: List<Triple<String, Icon, () -> Unit>> = listOf(
            Triple("Wi-Fi", Icon.WIFI) { launchAction("wifi", Settings.ACTION_WIFI_SETTINGS) },
            Triple("Bluetooth", Icon.BLUETOOTH) { launchAction("bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS) },
            Triple("Batterie", Icon.BATTERY) { launchAction("battery", Settings.ACTION_BATTERY_SAVER_SETTINGS) },
            Triple("Fichiers", Icon.FOLDER) {
                tab = "account"
                showPage("documents")
            }
        )
        panel.addView(LinearLayout(this).apply {
            actions.forEachIndexed { index, (name, icon, action) ->
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = neonPanel(17)
                    contentDescription = name
                    isFocusable = true
                    addView(Glyph(this@MainActivity, icon, Palette.cyan), dp(26), dp(26))
                    addView(displayText(name, 12f, Palette.text, medium = true).apply {
                        setPadding(0, dp(5), 0, 0)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    })
                    setOnClickListener { action() }
                }, LinearLayout.LayoutParams(0, dp(74), 1f).apply {
                    if (index > 0) marginStart = dp(7)
                })
            }
        }, -1, -2)
    }

    private fun chatHeader(chat: LocalRow) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(4), dp(12), dp(7))
        addView(iconButton(Icon.BACK, "Toutes les conversations") {
            clearConversation()
            allChats = true
            render()
        }, dp(48), dp(48))
        addView(displayText(chat.data.getString("title"), 18f, Palette.text, medium = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val menu = iconButton(Icon.MORE, "Options de la conversation") {}
        menu.setOnClickListener {
            PopupMenu(this@MainActivity, menu, Gravity.END).apply {
                val pin = this.menu.add(if (pinned(chat)) "Désépingler" else "Épingler")
                this.menu.add("Supprimer la conversation")
                setOnMenuItemClickListener {
                    if (it == pin) {
                        val value = !pinned(chat)
                        localConfig.edit().putBoolean(pinKey(chat),value).apply()
                        notice(if (value) "Conversation épinglée" else "Conversation désépinglée")
                        return@setOnMenuItemClickListener true
                    }
                    confirm("Supprimer cette conversation et ses messages ?") {
                        if (owner == chat.owner) {
                            localConfig.edit().remove(pinKey(chat)).apply()
                            db.remove(chat)
                            cloud.changed(chat.owner)
                            clearConversation()
                            render()
                        }
                    }
                    true
                }
                show()
            }
        }
        addView(menu, dp(48), dp(48))
    }

    private fun chatScreen(chat: LocalRow) {
        val messages = messages(owner, chat.id)
        if (messages.isEmpty() && assistantState.visualTurns.isEmpty()) {
            val location = if (cloud.syncAllowed(chat.owner, true)) "Synchronisation des conversations activée."
                else "Cette conversation est conservée sur cet appareil."
            emptyChat(panel, "De quoi parle-t-on ?", "$location\nEssaie « Calcule 12 × 8 » ou « Recherche sur Internet : la Seine ». Le Web s’ouvre dans le navigateur. « Recherche sur Wikipédia » affiche les sources ici.")
            return
        }
        if (messages.size > chatCount) button("Afficher les messages précédents") {
            chatCount += 80
            render()
        }
        messages.takeLast(chatCount).forEach { appendBubble(it) }
        if (assistantState.streamChat == (chat.owner to chat.id) && sending && generatingLocally) {
            streamView = displayText(assistantState.streamText.ifBlank { "Préparation de la réponse locale…" }, 16f, Palette.text).apply {
                background = rounded(Palette.surface, 18)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                setLineSpacing(dp(4).toFloat(), 1f)
                maxWidth = (resources.displayMetrics.widthPixels * 0.76f).toInt()
                setTextIsSelectable(false)
            }.also { bubble ->
                panel.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.START
                    topMargin = dp(7)
                    bottomMargin = dp(5)
                })
            }
        }
        val creationMessage = messages.lastOrNull { it.data.optString("role") == "user" }?.data?.optString("content")
        if (creationMessage != null && imageCreationRequest(creationMessage) != null) {
            button("Ouvrir le Studio images") {
                openImageStudio(if (imageCreationRequest(creationMessage) == ImageCreationRequest.PHOTOREALISTIC)
                    photoPromptFromRequest(creationMessage) else null)
            }
        }
        showVisualTurns()
        val feedback = chatFeedback?.takeIf { it.conversation == chat.id }
        val lastIsUser = messages.lastOrNull()?.data?.optString("role") == "user"
        val retryAt = if (lastIsUser || feedback?.retryAfterNotice == true) {
            messages.indexOfLast { it.data.optString("role") == "user" }
        } else -1
        if (!sending && retryAt >= 0 && (localAi.canGenerate || allowCloudReplies() || useAppsScript() ||
                KnowledgeSearch.query(messages[retryAt].data.optString("content")) != null)) {
            button("Demander une réponse au dernier message") {
                sendToAssistant(chat, messages[retryAt].data.getString("content"), messages.take(retryAt))
            }
            if (feedback?.offerServer == true && allowCloudReplies()) {
                button("Essayer le moteur en ligne · Supabase") {
                    confirm("Envoyer cette demande et son contexte pertinent au serveur OMNIAI ? Les souvenirs sont inclus uniquement si la mémoire est activée. Aucun envoi automatique en cas d’échec local.") {
                        if (!sending && owner == chat.owner && allowCloudReplies() && conversation == chat.id)
                            sendToAssistant(chat, messages[retryAt].data.getString("content"), messages.take(retryAt), preferServer = true)
                    }
                }
            }
        }
        if (!sending && !lastIsUser && assistantState.image == null && creationMessage != null &&
            creationMessage.length <= SERVER_CHAT_MESSAGE_LIMIT && allowCloudReplies() &&
            MemoryRecall.explicitMemory(creationMessage) == null && imageCreationRequest(creationMessage) == null &&
            mediaMode(creationMessage) == null && KnowledgeSearch.query(creationMessage) == null &&
            Calculator.answer(creationMessage) == null) {
            button("Deuxième avis en ligne · message seul") {
                confirm("Envoyer le dernier message à Supabase et au moteur configuré, sans joindre l’historique ni les souvenirs ? La synchronisation du compte reste indépendante.") {
                    if (!sending && owner == chat.owner && conversation == chat.id && allowCloudReplies() &&
                        this@MainActivity.messages(chat.owner, chat.id).lastOrNull()?.id == messages.lastOrNull()?.id) {
                        sendToAssistant(chat, creationMessage, emptyList(), preferServer = true, isolated = true)
                    }
                }
            }
        }
    }

    private fun emptyChat(parent: LinearLayout, title: String, detail: String) {
        val empty = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(24), dp(14), dp(24))
            val emblem = android.widget.FrameLayout(this@MainActivity).apply {
                background = rounded(Palette.elevated, 24, Palette.outline)
                addView(Glyph(this@MainActivity, Icon.SPARK, Palette.accent),
                    android.widget.FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
            }
            addView(emblem, dp(64), dp(64))
            addView(displayText(title, 26f, Palette.text, medium = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(20), 0, dp(6))
            }, -1, -2)
            addView(displayText(detail, 15f).apply { gravity = Gravity.CENTER }, -1, -2)
        }
        parent.addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun appendBubble(message: LocalRow) {
        val fromUser = message.data.optString("role") == "user"
        val bubble = displayText(message.data.getString("content"), 16f, Palette.text).apply {
            if (fromUser) {
                background = rounded(Palette.accent, 18)
                setTextColor(Palette.onAccent)
            } else setLinkTextColor(Palette.accent)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            setLineSpacing(dp(4).toFloat(), 1f)
            maxWidth = (resources.displayMetrics.widthPixels * 0.76f).toInt()
            setTextIsSelectable(true)
            if (!fromUser) Linkify.addLinks(this, Linkify.WEB_URLS)
        }
        val messageView: View = if (fromUser) bubble else LinearLayout(this).apply {
            addView(OmniaiMark(this@MainActivity), LinearLayout.LayoutParams(dp(36),dp(36)).apply { topMargin = dp(6) })
            addView(bubble,-2,-2)
        }
        panel.addView(messageView, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = if (fromUser) Gravity.END else Gravity.START
            topMargin = dp(7)
            bottomMargin = dp(5)
        })
    }

    private fun contentSidePadding() = dp(maxOf(16, (resources.configuration.screenWidthDp - 760) / 2))

    private fun addComposer(chat: LocalRow) {
        root.addView(composerCard(chat), LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = contentSidePadding()
            marginEnd = contentSidePadding()
            bottomMargin = dp(9)
        })
    }

    private fun composerCard(chat: LocalRow?): LinearLayout {
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = neonPanel(20)
            setPadding(dp(8), dp(6), dp(8), dp(7))
        }
        assistantState.image?.let { file ->
            val preview = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(android.widget.ImageView(this@MainActivity).apply {
                    val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
                    setImageBitmap(android.graphics.BitmapFactory.decodeFile(file.absolutePath, options))
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    contentDescription = "Image jointe"
                }, dp(45), dp(45))
                addView(displayText("Image · analyse locale", 13f, Palette.cyan).apply {
                    setPadding(dp(8), 0, dp(8), 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(iconButton(Icon.BACK, "Retirer l’image") {
                    clearVisual()
                    render(bottom = true)
                }, dp(48), dp(48))
            }
            footer.addView(preview, -1, -2)
            footer.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER
                fun option(title: String, request: String) {
                    addView(Button(this@MainActivity).apply {
                        text = title
                        isAllCaps = false
                        setTextColor(Palette.text)
                        backgroundTintList = null
                        background = pressedSurface(Palette.elevated, 14)
                        isEnabled = !sending
                        setOnClickListener { sendVisual(file, request) }
                    }, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                        marginStart = dp(3)
                        marginEnd = dp(3)
                    })
                }
                option("Lire le texte", "Lis le texte visible sur cette image.")
                option("Décrire l’image", "Décris cette image.")
            }, -1, -2)
        }
        val controls = LinearLayout(this).apply {
            gravity = Gravity.BOTTOM
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        val input = textField("Écris ton message…", maxLength = 32_000, multiline = true).apply {
            setText(draft)
            doAfterTextChanged { draft = it?.toString().orEmpty() }
            background = rounded(Palette.surface, 14, Palette.outline)
            setPadding(dp(11), dp(11), dp(6), dp(11))
            minHeight = dp(48)
            maxLines = 5
        }
        composer = input
        controls.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        val wasSending = sending
        controls.addView(iconButton(Icon.SEND, if (wasSending) "Arrêter la réponse" else "Envoyer", primary = true) {
            if (wasSending) {
                cancelAssistantRequest()
                render(bottom = true)
                return@iconButton
            }
            val message = input.text.toString().trim()
            val image = assistantState.image
            if (image != null) {
                sendVisual(image, message.ifEmpty { "Que vois-tu sur cette image ?" })
            } else if (message.isNotEmpty()) {
                val action = VoiceCommands.parse(message)?.singleOrNull()
                if (action is VoiceCommand.Draft) {
                    draft = ""
                    render(bottom = true)
                    VoiceActionRunner(this, ::startActivity).perform(action)
                } else if (chat == null) openConversation(message) else submit(chat, message)
            }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(5) })
        val tools = LinearLayout(this).apply {
            visibility = View.GONE
        }
        controls.addView(iconButton(Icon.PLUS,"Pièces jointes et micro") {
            tools.visibility = if (tools.visibility == View.GONE) View.VISIBLE else View.GONE
        },0,LinearLayout.LayoutParams(dp(44),dp(48)))
        footer.addView(controls, -1, -2)
        footer.addView(tools.apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(Icon.PHOTO, "Joindre une image") {
                runCatching { startActivityForResult(imagePicker(), CHAT_IMAGE) }
                    .onFailure { notice("Le sélecteur d’images est indisponible.") }
            }.apply { isEnabled = !sending }, dp(44), dp(46))
            addView(iconButton(Icon.CAMERA, "Prendre une photo") {
                runCatching { takeChatPhoto(CHAT_CAMERA) }.onSuccess { photoOutput = it }
                    .onFailure { notice("L’application Appareil photo est indisponible.") }
            }.apply { isEnabled = !sending }, dp(44), dp(46))
            addView(iconButton(Icon.FOLDER, "Analyser un document") { openDocumentAnalysis() }, dp(44), dp(46))
            addView(iconButton(Icon.SPARK, "Ouvrir le Studio images") { openImageStudio() }
                .apply { isEnabled = !sending }, dp(44), dp(46))
            addView(Space(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(iconButton(Icon.MIC, "Ouvrir le mode vocal", primary = true) {
                startActivity(Intent(this@MainActivity, VoiceToolActivity::class.java).apply {
                    assistantState.image?.let { putExtra("chat_image", it.absolutePath) }
                })
            }.apply {
                setOnLongClickListener {
                    confirm("Utiliser la dictée de ton appareil ? Le moteur Android peut avoir besoin d’Internet. Le mode vocal OMNIAI utilise la reconnaissance locale.") {
                        if (chat == null) openConversation(dictation = true) else dictate()
                    }
                    true
                }
            }, dp(46), dp(46))
        }, -1, -2)
        displayedModelState = modelState()
        val mode = when {
            localAi.isDownloading && assistantState.image != null -> localAi.status ?: "Téléchargement du modèle…"
            assistantState.image != null && !localAi.canLook -> "Activer la vision locale"
            generatingLocally -> "Chargement du modèle et génération sur l’appareil…"
            sending -> "Réponse en cours…"
            chat != null && chatFeedback?.conversation == chat.id -> chatFeedback?.message.orEmpty()
            useAppsScript() -> "Réponses via Google Apps Script"
            localAi.canGenerate -> "IA sur l’appareil"
            owner == GUEST && localAi.supported -> "Installer le modèle IA local"
            owner == GUEST -> "Mode local · Ouvrir le compte"
            allowCloudReplies() -> "Réponses via Supabase"
            else -> "Mode local · Calcul et recherche Wikipédia"
        }
        footer.addView(displayText(mode, 12f).apply {
            setPadding(dp(7), dp(7), 0, 0)
            if (!sending && localAi.supported) {
                setTextColor(Palette.cyan)
                setOnClickListener {
                    if (assistantState.image != null && !localAi.canLook && !localAi.isDownloading) sendVisual(assistantState.image!!, "")
                    else openLocalAi()
                }
            } else if (!sending && owner == GUEST && !useAppsScript()) {
                setTextColor(Palette.cyan)
                setOnClickListener { switchTab("account") }
            }
        })
        return footer
    }

    private fun openImageStudio(photoPrompt: String? = null) {
        if (!sending) startActivity(Intent(this, ImageStudioActivity::class.java).apply {
            if (photoPrompt != null) putExtra("photo_prompt", photoPrompt)
        })
    }

    private fun cancelAssistantRequest() {
        assistantState.task?.cancel()
        assistantState.task = null
        assistantState.sending = false
        assistantState.generatingLocally = false
        assistantState.streamChat = null
        assistantState.streamText = ""
        streamView = null
    }

    private fun clearVisual() {
        assistantState.imageLoad++
        assistantState.image?.let {
            cancelAssistantRequest()
            it.delete()
        }
        assistantState.image = null
        assistantState.visualTurns.clear()
    }

    private fun showVisualTurns() {
        if (assistantState.visualTurns.isNotEmpty()) label("Analyse locale : vérifie les petits détails et les chiffres sur l’image.")
        assistantState.visualTurns.forEach { (question, answer) ->
            label(question, strong = true)
            label(answer, selectable = true)
        }
    }

    private fun receiveImage(uri: android.net.Uri, camera: java.io.File? = null) {
        assistantState.imageLoad += 1
        val request = assistantState.imageLoad
        assistantWorker.execute {
            val result = runCatching { prepareVisionImage(applicationContext, uri) }
            camera?.delete()
            Handler(Looper.getMainLooper()).post {
                val activity = assistantState.activity
                val file = result.getOrNull()
                if (request != assistantState.imageLoad || activity == null) file?.delete()
                else with(activity) {
                    if (file == null) notice("Cette image ne peut pas être ouverte.")
                    else {
                        clearVisual()
                        assistantState.image = file
                        render(bottom = true)
                    }
                }
            }
        }
    }

    private fun sendVisual(file: java.io.File, question: String) {
        if (sending) return
        val onlyText = isImageTextRequest(VoiceCommands.normalize(question))
        if (!onlyText && !localAi.canLook) {
            if (!localAi.profile.supportsVision) {
                notice("Heretic fonctionne en texte seul. Pour les images, installe la vision du modèle léger.")
                openLocalAi()
                return
            }
            confirm("Installer la vision locale ? Téléchargement : ${if (localAi.ready) localAi.profile.projectorMb else localAi.profile.modelMb + localAi.profile.projectorMb} Mo. Les images restent sur ton appareil.") {
                localAi.download(vision = true)
                render(bottom = true)
            }
            return
        }
        draft = ""
        val previous = visualHistory(assistantState.visualTurns)
        assistantState.sending = true
        assistantState.generatingLocally = !onlyText
        val finished: (Result<String>) -> Unit = { result ->
            assistantState.sending = false
            assistantState.generatingLocally = false
            assistantState.task = null
            if (assistantState.image == file) {
                assistantState.visualTurns.add(question to result.getOrElse {
                    it.message ?: "La vision locale n’a pas pu analyser cette image."
                })
                if (assistantState.visualTurns.size > 8) assistantState.visualTurns.removeAt(0)
            }
            assistantState.activity?.render(bottom = true)
        }
        assistantState.task = if (onlyText) localAi.recognizeImageText(file, finished)
            else localAi.look(file, visionQuestion(question, previous), finished)
        render(bottom = true)
    }

    private fun openConversation(message: String? = null, dictation: Boolean = false) {
        val typed = if (dictation) draft else ""
        clearConversation()
        draft = typed
        val data = rowData().put("title", "Nouvelle conversation")
        val row = db.change(owner, CloudTable.CONVERSATIONS, data.getString("id"), data)
        conversation = row.id
        cloud.changed(row.owner)
        if (message == null) render() else submit(row, message)
        if (dictation) dictate()
    }

    private fun messages(account: String, chat: String) =
        db.list(account, CloudTable.MESSAGES).filter { it.data.optString("conversation_id") == chat }.asReversed()

    private fun submit(chat: LocalRow, message: String) {
        val prior = messages(chat.owner, chat.id)
        val userMessage = localRow(chat.owner, CloudTable.MESSAGES,
            rowData().put("conversation_id", chat.id).put("role", "user").put("content", message))
        val edits = mutableListOf(userMessage)
        if (prior.isEmpty() && chat.data.optString("title") == "Nouvelle conversation") {
            edits.add(localRow(chat.owner, CloudTable.CONVERSATIONS,
                chat.copyData().put("title", message.take(100))))
        }
        val prefs = cloud.settings(chat.owner)
        val memory = MemoryRecall.explicitMemory(message)
        if (prefs.memory && memory != null) {
            if (memory.length > 4000) {
                notice("Le souvenir doit tenir en 4 000 caractères.")
                return
            }
            val duplicate = MemoryRecall.duplicate(memory, db.list(chat.owner, CloudTable.MEMORIES))
            if (!duplicate) {
                edits.add(localRow(chat.owner, CloudTable.MEMORIES, rowData().put("content", memory)
                    .put("category", MemoryRecall.category(memory))))
            }
            edits.add(localRow(chat.owner, CloudTable.MESSAGES, rowData().put("created_at",
                timestamp(java.util.Date(System.currentTimeMillis() + 1))).put("conversation_id", chat.id)
                .put("role", "assistant").put("content", if (duplicate) "Ce souvenir est déjà enregistré."
                    else "Souvenir enregistré. Tu peux le modifier ou l’effacer dans Mémoire.")))
            db.putAll(edits)
            cloud.changed(chat.owner)
            draft = ""
            render(bottom = true)
            return
        }
        db.putAll(edits)
        cloud.changed(chat.owner)
        draft = ""
        sendToAssistant(chat, message, prior)
    }

    private fun sendToAssistant(chat: LocalRow, message: String, prior: List<LocalRow>, preferServer: Boolean = false, isolated: Boolean = false) {
        if (sending) return
        chatFeedback = null
        if (owner != chat.owner || (preferServer && !allowCloudReplies())) return
        mediaMode(message)?.let { mode ->
            appendReply(chat, "Vérifie la consigne et la disponibilité du moteur dans le Studio.")
            render(bottom = true)
            startActivity(mediaIntent(this, mode, message))
            return
        }
        imageCreationRequest(message)?.let { request ->
            appendReply(chat, imageCreationReply(request))
            render(bottom = true)
            when (request) {
                ImageCreationRequest.PHOTOREALISTIC -> openImageStudio(photoPromptFromRequest(message))
                ImageCreationRequest.STUDIO, ImageCreationRequest.ILLUSTRATION -> openImageStudio()
                ImageCreationRequest.UNSPECIFIED -> Unit
            }
            return
        }
        val prefs = cloud.settings(chat.owner)
        Calculator.answer(message)?.let {
            appendReply(chat, it)
            render(bottom = true)
            return
        }
        KnowledgeSearch.query(message)?.let { query ->
            if (KnowledgeSearch.generalRequest(message)) {
                appendReply(chat, "Recherche Web prête. Ouvre les résultats et leurs sources dans ton navigateur.")
                render(bottom = true)
                runCatching { startActivity(KnowledgeSearch.browserIntent(query)) }.onFailure {
                    searchWikipedia(chat, query, prefs.language)
                }
            } else searchWikipedia(chat, query, prefs.language)
            return
        }
        val memories = if (!isolated && prefs.memory) MemoryRecall.relevant(message, db.list(chat.owner, CloudTable.MEMORIES),
            prior.lastOrNull { it.data.optString("role") == "user" }?.data?.optString("content").orEmpty())
            else emptyList()
        val recalled = memories.map { it.data.getString("content") }
        val chatLanguage = resolveTextLanguage(prefs.language, localConfig.getString("text_language_${chat.owner}", null))
        val localReply = { localAssistantReply(message, recalled, chatLanguage) }
        val external = useAppsScript() && !preferServer
        val local = localAi.canGenerate && !external && !preferServer
        val limit = if (local) LOCAL_CHAT_MESSAGE_LIMIT else SERVER_CHAT_MESSAGE_LIMIT
        if (message.length > limit) {
            val reason = "Demande de ${message.length} caractères ; ce moteur accepte $limit caractères par message. Découpe le texte en plusieurs parties pour éviter une réponse incomplète."
            appendReply(chat, reason)
            chatFeedback = ChatFeedback(chat.id, "Demande trop longue · aucun envoi au moteur", retryAfterNotice = true, offerServer = local && allowCloudReplies() && message.length <= SERVER_CHAT_MESSAGE_LIMIT)
            render(bottom = true)
            return
        }
        if (local) {
            generateLocalReply(chat, message, prior, recalled, chatLanguage)
            return
        }
        if (!external && (chat.owner == GUEST || !allowCloudReplies())) {
            val reply = localReply()
            if (reply == null) {
                explainMissingModel(chat)
            } else appendReply(chat, reply)
            render(bottom = true)
            return
        }

        val task = AssistantOperation()
        assistantState.task = task
        assistantState.sending = true
        render(bottom = true)
        val finishReply: (Result<AssistantAnswer>) -> Unit = finish@{ result ->
            if (assistantState.task !== task || task.canceled) return@finish
            assistantState.task = null
            assistantState.sending = false
            (assistantState.activity ?: this).run {
                if (owner == chat.owner && db.get(chat.owner, CloudTable.CONVERSATIONS, chat.id) != null) {
                    result.onSuccess { answer ->
                        when (answer.limitation) {
                            "model_not_configured" -> {
                                appendReply(chat, answer.reply)
                                chatFeedback = ChatFeedback(chat.id, "Supabase · Aucun modèle configuré", retryAfterNotice = true)
                            }
                            "model_unavailable" -> {
                                appendReply(chat, answer.reply)
                                chatFeedback = ChatFeedback(chat.id, "Le modèle IA est temporairement indisponible.", retryAfterNotice = true)
                            }
                            else -> {
                                appendReply(chat, answer.reply)
                                if (answer.mode == "fallback") {
                                    chatFeedback = ChatFeedback(chat.id, "Supabase · Réponse de base, sans modèle")
                                } else chatFeedback = ChatFeedback(chat.id, if (external) "Google Apps Script · Réponse en ligne" else if (answer.ara) "Qwen4 ARA · En ligne" else "Supabase · Réponse du modèle en ligne")
                            }
                        }
                    }.onFailure {
                        val reply = if (external) null else localReply()
                        if (reply != null) appendReply(chat, reply)
                        val error = AssistantDiagnostics.failure(it) ?: if (external) scriptError(it) else errorText(it)
                        if (reply == null) appendReply(chat, "La demande n’a pas abouti. $error Tu peux la relancer.")
                        chatFeedback = ChatFeedback(chat.id, if (reply == null) error else "$error · Réponse locale",
                            retryAfterNotice = reply == null)
                    }
                }
                render(bottom = tab == "assistant" && conversation == chat.id)
            }
        }
        if (external) {
            val address = scriptAddress()
            assistantWorker.execute {
                val result = runCatching {
                    AssistantAnswer(ScriptClient.answer(ScriptClient.deployment(address), message, prior, memories, prefs.language, task),
                        mode = "apps_script")
                }
                main.post { finishReply(result) }
            }
        } else {
            val payload = assistantPayload(message, prior, memories, chatLanguage)
            cloud.askAssistant(chat.owner, payload, task, finishReply)
        }
    }

    private data class ChatFeedback(val conversation: String, val message: String, val retryAfterNotice: Boolean = false, val offerServer: Boolean = false)

    private fun searchWikipedia(chat: LocalRow, query: String, language: String) {
        val task = AssistantOperation()
        assistantState.task = task
        assistantState.sending = true
        render(bottom = true)
        assistantWorker.execute {
            val result = runCatching { KnowledgeSearch.search(query, language, task) }
            main.post {
                if (assistantState.task !== task || task.canceled) return@post
                assistantState.task = null
                assistantState.sending = false
                (assistantState.activity ?: this).run {
                    if (owner == chat.owner && db.get(chat.owner, CloudTable.CONVERSATIONS, chat.id) != null) {
                        appendReply(chat, result.getOrElse {
                            chatFeedback = ChatFeedback(chat.id, "Recherche en ligne indisponible", retryAfterNotice = true)
                            AssistantDiagnostics.failure(it) ?:
                                "La recherche Wikipédia a échoué. Vérifie la connexion et réessaie."
                        })
                    }
                    render(bottom = tab == "assistant" && conversation == chat.id)
                }
            }
        }
    }

    private fun explainMissingModel(chat: LocalRow) {
        val message = if (localAi.supported) {
            "Je t’ai lu. Pour les questions générales, installe le modèle depuis IA locale."
        } else {
            "Je t’ai lu. Les questions générales sur cet appareil nécessitent un modèle connecté à OMNIAI."
        }
        appendReply(chat, message)
        chatFeedback = ChatFeedback(chat.id, if (localAi.supported) "Installer le modèle IA local" else "Modèle IA indisponible",
            retryAfterNotice = true)
    }

    private fun generateLocalReply(chat: LocalRow, message: String, prior: List<LocalRow>, memories: List<String>, language: String) {
        val turns = prior.map { LocalAiTurn(it.data.optString("role"), it.data.optString("content")) }
        assistantState.sending = true
        assistantState.generatingLocally = true
        assistantState.streamChat = chat.owner to chat.id
        assistantState.streamText = ""
        render(bottom = true)
        lateinit var request: AssistantOperation
        request = localAi.generateStreaming(localAiPrompt(message, turns, memories, language), chatTokenBudget(message), { partial ->
            if (assistantState.task === request && !request.canceled && cloud.owner == chat.owner) {
                // Preview is transient; only the final successful reply is saved or synchronized.
                assistantState.streamText = partial.take(32_000)
                assistantState.activity?.let { activity ->
                    if (!activity.isDestroyed && !activity.isFinishing && activity.tab == "assistant" && activity.conversation == chat.id) {
                        activity.streamView?.text = assistantState.streamText
                    }
                }
            }
        }) { result ->
            if (assistantState.task !== request || request.canceled) return@generateStreaming
            assistantState.task = null
            assistantState.generatingLocally = false
            assistantState.sending = false
            assistantState.streamChat = null
            assistantState.streamText = ""
            (assistantState.activity ?: this).run {
                if (owner == chat.owner && db.get(chat.owner, CloudTable.CONVERSATIONS, chat.id) != null) {
                    result.onSuccess {
                        appendReply(chat, it)
                        chatFeedback = ChatFeedback(chat.id, "IA locale · " + (localAi.lastInferenceProfile?.title ?: localAi.profile.title))
                    }.onFailure {
                        val simple = localAssistantReply(message, memories, language)
                        appendReply(chat, simple ?: "Le modèle n’a pas pu répondre. Tu peux relancer la demande.")
                        chatFeedback = ChatFeedback(chat.id, "Erreur de génération locale · Relance possible", retryAfterNotice = true, offerServer = allowCloudReplies())
                    }
                }
                render(bottom = tab == "assistant" && conversation == chat.id)
            }
        }
        assistantState.task = request
    }

    private fun modelState(): List<Any?> = listOf(localAi.profile, localAi.ready, localAi.visionReady, localAi.isDownloading, localAi.status)

    private fun openLocalAi() {
        draft = composer?.text?.toString() ?: draft
        tab = "account"
        showPage("local_ai")
    }

    private fun localAiScreen() {
        displayedModelState = modelState()
        label("Sur ce téléphone", large = true)
        val disk = android.os.StatFs(filesDir.absolutePath)
        val free = disk.availableBytes
        val total = disk.totalBytes.coerceAtLeast(1L)
        label("Stockage libre   ·   " + android.text.format.Formatter.formatFileSize(this,free))
        panel.addView(android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            progress = ((total-free)*100/total).toInt()
            contentDescription = "Stockage utilisé · $progress %"
        }, -1, dp(12))
        val chosen = localAi.profile
        label("Modèle actif : " + chosen.title, strong = true)
        LocalModelProfile.values().sortedByDescending { it == chosen }.forEach { profile ->
            val mode = when (profile) {
                LocalModelProfile.LIGHT -> "Léger"
                LocalModelProfile.ADVANCED -> "Avancé"
                LocalModelProfile.HERETIC -> "Texte seul"
            }
            val installed = if (localAi.installed(profile)) " · installé" else ""
            button("${profile.title}  ·  ${profile.modelMb} Mo  ·  $mode$installed", primary = chosen == profile) {
                if (localAi.selectProfile(profile)) render()
                else notice("Attends la fin du téléchargement ou interromps-le avant de changer de modèle.")
            }
        }
        if (localAi.supported) {
            label("RAM disponible maintenant : ${localAi.availableMemoryMiB()} Mio (estimation Android).")
            val recommended = localAi.recommendedProfile()
            val visionRecommended = localAi.recommendedProfile(vision = true)
            label("Texte : " + (recommended?.title ?: "Mémoire actuellement insuffisante") +
                " · Vision : " + (visionRecommended?.title ?: "Mémoire actuellement insuffisante"))
            label("Ces indications changent selon les applications ouvertes. Elles ne garantissent pas la vitesse ni la précision.")
            if (!localAi.ready && localAi.canGenerate) label("Le modèle léger installé reste utilisable en attendant le modèle choisi.")
            if (!localAi.visionReady && localAi.canLook) label("La vision utilise le modèle léger installé si le modèle choisi n’est pas prêt.")
            if (recommended != null && recommended != chosen) button("Choisir " + recommended.title + " pour le texte") {
                if (localAi.selectProfile(recommended)) render()
                else notice("Attends la fin du téléchargement.")
            }
        }
        label("Choisis le moteur selon les ressources de ton téléphone. En mode avancé, OMNIAI peut utiliser le modèle léger s’il est installé pour les commandes simples ou si la mémoire manque.")
        localAi.lastInferenceProfile?.let { label("Dernier modèle utilisé : " + it.title) }
        localAi.lastInferenceMillis?.let { label("Dernière génération : ${it / 1000.0} s") }
        if (!chosen.supportsVision) {
            label("Heretic · ${chosen.modelMb} Mo · Texte hors ligne · Android 9+ ARM64", strong = true)
            label("Version communautaire de jordanwoodson. Les refus sont réduits. Vérifie les réponses importantes. Le téléchargement est contrôlé par SHA-256.")
            label("Prévois 1 900 Mio de RAM disponible pour ce modèle. Le modèle léger, si installé, prend le relais quand la mémoire manque et peut gérer les images avec son module de vision.")
        } else label("${chosen.modelMb} Mo texte · ${chosen.projectorMb} Mo vision · ARM64 · Android 9+")
        if (chosen == LocalModelProfile.ADVANCED) {
            label("Le 2B peut améliorer les réponses mais demande plus de mémoire et peut être plus lent. Les seuils de RAM sont provisoires ; reviens au modèle léger si nécessaire.")
        }
        if (!localAi.supported) {
            label("Le modèle de cette version est réservé aux appareils compatibles ARM64.")
            return
        }
        if (localAi.isDownloading) {
            label(localAi.status ?: "Préparation du modèle…")
            button("Interrompre le téléchargement") { localAi.cancelDownload() }
        } else if (localAi.ready) {
            label(if (localAi.visionReady) "Texte et vision installés." else "Moteur texte installé.")
            if (chosen.supportsVision && !localAi.visionReady) button("Ajouter la vision · ${chosen.projectorMb} Mo", primary = true) { localAi.download(vision = true) }
            button("Retirer le modèle") {
                confirm("Retirer ${chosen.title} de cet appareil ? Les autres modèles seront conservés.") { localAi.remove() }
            }
        } else {
            label(localAi.status ?: "Après le téléchargement, tu peux discuter hors ligne dans OMNIAI.")
            if (chosen.supportsVision) button("Installer texte et vision · ${chosen.modelMb + chosen.projectorMb} Mo", primary = true) { localAi.download(vision = true) }
            button("Installer le texte seul · ${chosen.modelMb} Mo", primary = !chosen.supportsVision) { localAi.download() }
        }
    }

    private fun appendReply(chat: LocalRow, reply: String) {
        val previous = messages(chat.owner, chat.id).lastOrNull()?.data?.optString("created_at")
        var time = timestamp()
        if (previous == time) time = timestamp(java.util.Date(System.currentTimeMillis() + 1))
        val row = rowData().put("created_at", time).put("conversation_id", chat.id).put("role", "assistant")
            .put("content", reply.take(32_000))
        db.change(chat.owner, CloudTable.MESSAGES, row.getString("id"), row)
        cloud.changed(chat.owner)
        if (!isDestroyed && !isFinishing && tab == "assistant" && conversation == chat.id && cloud.settings().voice) {
            speak(reply, cloud.settings().language)
        }
    }

    private fun accountScreen() {

        when (page) {
            "memory" -> memoryScreen()
            "routines" -> routinesScreen()
            "reminders" -> remindersScreen()
            "history" -> historyScreen()
            "documents" -> documentsScreen()
            "script" -> scriptScreen()
            "local_ai" -> localAiScreen()
            "access_welcome" -> accessWelcome()
            "access" -> accessCenter()
            "sync_access" -> syncAccess()
            else -> accountHome()
        }
    }

    private fun accountHome() {
        val current = cloud.email
        panel.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(displayText(current?.take(1)?.uppercase() ?: "O",24f,Palette.onAccent,true).apply {
                gravity = Gravity.CENTER
                background = rounded(Palette.accent,32)
            },dp(56),dp(56))
            addView(displayText(current?.substringBefore("@") ?: "Profil local",19f,Palette.text,true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(14),0,0,0)
            },LinearLayout.LayoutParams(0,-2,1f))
            addView(OmniaiMark(this@MainActivity),dp(104),dp(104))
        },-1,-2)
        rowButton("IA locale", Icon.LAYERS,localAi.profile.title) { openLocalAi() }
        rowButton("Mémoire", Icon.SPARK) { showPage("memory") }
        rowButton("Routines", Icon.ANDROID) { showPage("routines") }
        rowButton("Rappels", Icon.CLOCK) { showPage("reminders") }
        gap()
        label("Préférences", strong = true)
        rowButton("Appareils et commandes", Icon.ANDROID) { switchTab("android") }
        rowButton("Autorisations et confidentialité", Icon.SETTINGS) { showPage("access") }
        label("Mon compte", strong = true)
        if (current == null) authForm() else {
            label(current, selectable = true)
            button("Se déconnecter") { confirm("Te déconnecter de ce compte sur cet appareil ?") {
                cloud.signOut { result ->
                    if (isDestroyed) return@signOut
                    result.onSuccess {
                        clearConversation()
                        render()
                        notice(it)
                    }.onFailure { notice(errorText(it)) }
                }
            } }
        }
        observedStatus = cloud.status
        statusView = label(observedStatus)
        button("Diagnostic de l’appareil") {
            dialog("Diagnostic local", AssistantDiagnostics.snapshot(this, localAi))
        }
        button("Diagnostic Supabase") {
            notice("Vérification de Supabase…")
            cloud.diagnose { result -> if (!isDestroyed) dialog("Diagnostic Supabase", result.getOrElse(::errorText)) }
        }
        if (current != null) button("Synchroniser maintenant") {
            notice("Synchronisation en cours…")
            cloud.runSync {
                if (!isDestroyed) {
                    notice(cloud.status)
                    if (tab == "account" && page.isEmpty()) render()
                }
            }
        }
        val prefs = cloud.settings()
        observedSettings = prefs
        val account = owner
        label("Voix, langue et données", strong = true)
        rowButton("Synchronisation et réponses en ligne", Icon.WIFI) { showPage("sync_access") }
        toggle("Utiliser la mémoire de l’assistant", prefs.memory) {
            cloud.saveSettings(account, cloud.settings(account).copy(memory = it))
        }
        toggle("Lire les réponses à voix haute", prefs.voice) {
            if (!it) speech?.stop()
            cloud.saveSettings(account, cloud.settings(account).copy(voice = it))
        }
        val languages = listOf("fr" to "Français", "en" to "English", "es" to "Español")
        button("Langue de l’assistant · ${languages.firstOrNull { it.first == prefs.language }?.second ?: "Français"}") {
            AlertDialog.Builder(this).setTitle("Langue de l’assistant")
                .setItems(languages.map { it.second }.toTypedArray()) { _, i ->
                    cloud.saveSettings(account, cloud.settings(account).copy(language = languages[i].first))
                    render()
                }.show()
        }
        val textOptions = listOf("" to "Langue de l’assistant", "pt" to "Português", "ar" to "العربية")
        val choice = localConfig.getString("text_language_$account", "")
        button("Chat local et Supabase · " + textOptions.firstOrNull { it.first == choice }?.second.orEmpty()) {
            AlertDialog.Builder(this).setTitle("Langue du chat sur cet appareil")
                .setItems(textOptions.map { it.second }.toTypedArray()) { _, i ->
                    localConfig.edit().putString("text_language_$account", textOptions[i].first).apply()
                    render()
                }.show()
        }
        gap()
        label("Mes données", strong = true)

        rowButton("Historique des actions Android", Icon.CLOCK) { showPage("history") }
        rowButton("Documents", Icon.CHAT) { showPage("documents") }
        gap()
        rowButton("Google Apps Script", Icon.SETTINGS) { showPage("script") }
    }

    private fun authForm() {
        val email = field("Adresse email", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val password = field("Mot de passe", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        password.isSaveEnabled = false
        fun validEmail() = email.text.toString().trim().takeIf { android.util.Patterns.EMAIL_ADDRESS.matcher(it).matches() }
        fun submitForm(action: (String, String, (Result<String>) -> Unit) -> Unit) {
            val address = validEmail() ?: run { email.error = "Adresse email invalide"; return }
            val secret = password.text.toString()
            if (secret.isEmpty()) {
                password.error = "Saisis ton mot de passe"
                return
            }
            password.text.clear()
            notice("Connexion à Supabase…")
            action(address, secret) { result ->
                if (isDestroyed) return@action
                result.onSuccess {
                    if (cloud.email != null) {
                        clearConversation()
                        render()
                    }
                    dialog("Compte", it)
                }.onFailure { dialog("Compte", errorText(it)) }
            }
        }
        button("Se connecter", primary = true) { submitForm(cloud::signIn) }
        button("Créer un compte") { submitForm(cloud::signup) }
        button("Renvoyer l’email de confirmation") {
            val address = validEmail() ?: run { email.error = "Adresse email invalide"; return@button }
            cloud.resend(address) { if (!isDestroyed) dialog("Confirmation", it.getOrElse(::errorText)) }
        }
    }

    private fun allowCloudReplies() = owner != GUEST && localConfig.getBoolean("cloud_reply_$owner", false)

    private fun useAppsScript() = localConfig.getBoolean("prefer_apps_script", false) && scriptAddress().isNotBlank()

    private fun scriptAddress() = localConfig.getString("apps_script", ScriptClient.DEFAULT_ENDPOINT).orEmpty()

    private fun scriptScreen() {
        label("Google Apps Script", large = true)
        label("Supabase fournit les réponses par défaut. Si tu sélectionnes Apps Script sur cet appareil, il reçoit le message et les extraits de contexte nécessaires à sa réponse.")
        toggle("Utiliser Apps Script pour les réponses", useAppsScript()) { enabled ->
            if (enabled && scriptAddress().isBlank()) {
                notice("Enregistre d’abord l’adresse du déploiement.")
                render()
            } else localConfig.edit().putBoolean("prefer_apps_script", enabled).apply()
        }
        val endpoint = field("URL HTTPS du déploiement /exec",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, maxLength = 2048)
        endpoint.setText(scriptAddress())
        button("Enregistrer l’adresse") {
            val address = endpoint.text.toString().trim()
            if (address.isEmpty()) {
                localConfig.edit().putString("apps_script", "").apply()
                notice("Adresse Apps Script effacée.")
            } else runCatching { ScriptClient.deployment(address) }
                .onSuccess {
                    localConfig.edit().putString("apps_script", it.toString()).apply()
                    notice("Adresse Apps Script enregistrée sur cet appareil.")
                }.onFailure { endpoint.error = errorText(it) }
        }
        button("Tester le déploiement · GET et POST") {
            val url = runCatching { ScriptClient.deployment(endpoint.text.toString()) }.getOrElse {
                endpoint.error = errorText(it)
                return@button
            }
            notice("Test du déploiement Apps Script…")
            assistantWorker.execute {
                val diagnostic = ScriptClient.diagnose(url)
                main.post { dialog("Diagnostic Apps Script", diagnostic) }
            }
        }
        button("Vérifier dans le navigateur") {
            val url = runCatching { ScriptClient.deployment(endpoint.text.toString()) }.getOrElse {
                endpoint.error = errorText(it)
                return@button
            }
            try {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url.toString())))
            } catch (_: ActivityNotFoundException) {
                notice("Aucun navigateur n’est disponible.")
            }
        }
    }

    private fun androidScreen() {
        label("Android", large = true)
        button(if (hasAssistantRole()) "Assistant Android par défaut · OMNIAI"
            else "Définir OMNIAI comme assistant par défaut", primary = true) { requestAssistantRole() }
        button("Tester l’assistant vocal") { startActivity(Intent(this, VoiceToolActivity::class.java)) }
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            button("Ajouter le raccourci vocal aux réglages rapides") { addVoiceTile() }
        }
        label("Geste Assistant ou raccourci : ouvre le vocal depuis une autre application. Le réveil local expérimental se limite à une session volontaire de cinq minutes.")
        button("Configurer le réveil vocal local · expérimental") {
            startActivity(Intent(this, WakeTrialActivity::class.java))
        }
        rowButton("Autorisations OMNIAI", Icon.SETTINGS) {
            tab = "account"
            showPage("access")
        }
        button("Analyser une image ou un document · OCR local") { openDocumentAnalysis() }
        button("Résumé des notifications OMNIAI") {
            dialog("Notifications OMNIAI", NotificationOverview.read(this))
        }
        gap()
        label("Réglages rapides", strong = true)
        rowButton("Ouvrir les paramètres Android", Icon.SETTINGS) { launchAction("settings", Settings.ACTION_SETTINGS) }
        quickActions()
        gap()
        label("Sur cet appareil", strong = true)
        rowButton("Routines", Icon.ANDROID) {
            tab = "account"
            showPage("routines")
        }
        rowButton("Historique des actions", Icon.CLOCK) {
            tab = "account"
            showPage("history")
        }
    }

    private fun addVoiceTile() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val manager = getSystemService(android.app.StatusBarManager::class.java)
            val component = android.content.ComponentName(this, OmniaiVoiceTile::class.java)
            runCatching {
                manager.requestAddTileService(component, "OMNIAI vocal",
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_omniai), mainExecutor) { result ->
                    val message = when (result) {
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Raccourci ajouté."
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Raccourci déjà présent."
                        else -> "Raccourci non ajouté. Tu peux utiliser la modification des réglages rapides."
                    }
                    if (!isFinishing && !isDestroyed) notice(message)
                }
            }.onFailure { notice("Ouvre les réglages rapides et ajoute OMNIAI vocal avec le bouton Modifier.") }
        } else {
            dialog("Raccourci OMNIAI vocal", "Déroule deux fois les réglages rapides Android, touche Modifier (crayon), puis ajoute OMNIAI vocal. Le raccourci ouvre le panneau vocal après déverrouillage.")
        }
    }

    private fun finishAccessGuide() {
        localConfig.edit().putBoolean("access_guide_seen", true).apply()
        firstRun = false
        when {
            intent.getBooleanExtra("open_text_chat", false) -> openTextChat()
            intent.getBooleanExtra("voice_preferences", false) -> switchTab("account")
            else -> switchTab("assistant")
        }
    }

    private fun accessWelcome() {
        panel.addView(OmniaiMark(this), LinearLayout.LayoutParams(dp(64), dp(64)))
        label("Configurer OMNIAI", large = true)
        label("Tu peux utiliser OMNIAI à la voix. Android te demandera ton accord quand tu choisiras une fonction qui en a besoin.")
        button("Voir les autorisations", primary = true) { showPage("access") }
        button("Commencer sans configuration") { finishAccessGuide() }
    }

    private fun accessCenter() {
        label("Autorisations OMNIAI", large = true)
        label("Vérifie les accès et change tes choix à tout moment.")
        accessRow(Icon.MIC, "Microphone", "Commandes vocales et « Hey OMNIAI »",
            if (hasMicrophone(this)) "Autorisé" else "Non autorisé") {
            if (hasMicrophone(this)) openAppAccessSettings() else configureRuntimeAccess(AppAccess.MICROPHONE)
        }
        accessRow(Icon.ANDROID, "Assistant par défaut", "Geste ou appui long sur Accueil, selon Android",
            if (hasAssistantRole()) "Sélectionné" else "Non sélectionné") { requestAssistantRole() }
        val screenEnabled = isScreenContextEnabled(this)
        accessRow(Icon.SPARK, "Analyse de l’écran", "Contexte et capture ponctuelle autorisés par Android",
            if (screenEnabled) "Activée" else "Désactivée") {
            if (screenEnabled) {
                setScreenContextEnabled(this, false)
                render()
            } else confirm("Autoriser la lecture du contexte fourni par Android quand l’assistant est ouvert ? Le bouton Écran peut demander une capture ponctuelle à Android. L’analyse reste sur cet appareil.") {
                setScreenContextEnabled(this, true)
                render()
            }
        }
        accessRow(Icon.FOLDER, "Fichiers", "Analyse des images et documents que tu sélectionnes",
            "Sélecteur Android") { openDocumentAnalysis() }
        val reminders = ReminderNotificationJob.canNotify(this)
        accessRow(Icon.CLOCK, "Rappels", "Notifications des tâches et routines d’OMNIAI",
            if (reminders) "Autorisées" else "Désactivées") {
            if (reminders) openAppAccessSettings(notifications = true)
            else configureRuntimeAccess(AppAccess.REMINDERS)
        }
        val synced = cloud.syncAllowed(owner, true) || cloud.syncAllowed(owner, false)
        accessRow(Icon.WIFI, "Synchronisation", "Choisis les données envoyées à Supabase",
            if (synced) "Activée" else "Désactivée") { showPage("sync_access") }
        button("Autorisations dans les paramètres Android") { openAppAccessSettings() }
        button("À quoi servent les accès techniques ?") {
            dialog("Accès techniques",
                "Internet et état du réseau permettent la synchronisation, la recherche et le téléchargement à la demande. " +
                    "Le démarrage Android rétablit les tâches planifiées. " +
                    "Les accès audio et Horloge règlent le volume et passent les alarmes à l’application Horloge. " +
                    "Le sélecteur Android donne accès aux fichiers ou au contact que tu choisis.")
        }
        if (firstRun) button("Continuer vers OMNIAI", primary = true) { finishAccessGuide() }
    }

    private fun openDocumentAnalysis() = startActivity(Intent(this, ScreenImageActivity::class.java))

    private fun syncAccess() {
        label("Synchronisation", large = true)
        label("Garde les données sur cet appareil ou choisis ce que tu veux synchroniser avec ton compte.")
        val account = owner
        if (account == GUEST) {
            label("Connecte-toi pour activer la synchronisation.")
            button("Ouvrir mon compte") {
                if (firstRun) {
                    localConfig.edit().putBoolean("access_guide_seen", true).apply()
                    firstRun = false
                }
                showPage("")
            }
        }
        if (account != GUEST) {
            toggle("Synchroniser les conversations", cloud.syncAllowed(account, true)) { enabled ->
                if (enabled) confirm("Synchroniser les conversations de ce compte avec Supabase ?",
                    onCancel = { render() }) { cloud.setSyncAllowed(account, chat = true, allowed = true) }
                else cloud.setSyncAllowed(account, chat = true, allowed = false)
            }
            toggle("Synchroniser les autres données", cloud.syncAllowed(account, false)) { enabled ->
                if (enabled) confirm("Synchroniser souvenirs, préférences, routines, rappels, fiches de documents et historique des actions avec Supabase ?",
                    onCancel = { render() }) { cloud.setSyncAllowed(account, chat = false, allowed = true) }
                else cloud.setSyncAllowed(account, chat = false, allowed = false)
            }
        }
        if (account != GUEST) toggle("Réponses via Supabase si le modèle local est absent", allowCloudReplies()) { enabled ->
            val apply = { localConfig.edit().putBoolean("cloud_reply_$account", enabled).apply() }
            if (enabled) confirm("Autoriser l’envoi des demandes et des extraits de contexte nécessaires au serveur de l’assistant ?",
                onCancel = { render() }, action = apply)
            else apply()
        }
        if (firstRun) button("Retour aux autorisations") { showPage("access") }
    }

    private fun accessRow(icon: Icon, title: String, detail: String, status: String, action: () -> Unit) {
        val card = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(12), dp(11), dp(12))
            background = neonPanel(16)
            addView(Glyph(this@MainActivity, icon, Palette.cyan), dp(22), dp(22))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, dp(7), 0)
                addView(displayText(title, 16f, Palette.text, medium = true))
                addView(displayText(detail, 13f))
                addView(displayText(status, 12f, Palette.cyan))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(this@MainActivity).apply {
                text = "Configurer"
                contentDescription = "Configurer $title"
                isAllCaps = false
                textSize = 13f
                minHeight = dp(48)
                minimumWidth = dp(48)
                setTextColor(Palette.text)
                backgroundTintList = null
                background = rounded(Palette.surface, 14, Palette.outline)
                setOnClickListener { action() }
            }, -2, -2)
        }
        panel.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun hasAssistantRole(): Boolean = runCatching {
        android.service.voice.VoiceInteractionService.isActiveService(this,
            android.content.ComponentName(this, OmniaiVoiceService::class.java))
    }.getOrDefault(false)

    private fun requestAssistantRole() {
        // AOSP declares the ASSISTANT role requestable=false. Selection belongs to system Settings.
        // Some OEMs implement only the broader settings screen.
        val destinations = listOf(Settings.ACTION_VOICE_INPUT_SETTINGS,
            Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)
        for (destination in destinations) {
            val opened = runCatching { startActivity(Intent(destination)) }.isSuccess
            if (opened) {
                notice("Choisis OMNIAI dans Application d’assistance numérique ou Applications par défaut.")
                return
            }
        }
        dialog("Assistant Android",
            "Ouvre les paramètres de ton téléphone, puis Applications > Applications par défaut > Assistant numérique. " +
                "Choisis OMNIAI s’il est proposé. Si Android ne le propose pas, cette sélection est indisponible sur ton appareil.")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (AppAccess.entries.any { it.request == requestCode }) render()
    }

    internal fun launchAction(action: String, intentAction: String) {
        val account = owner
        val status = try {
            startActivity(Intent(intentAction))
            "completed"
        } catch (_: ActivityNotFoundException) {
            notice("Ce réglage est indisponible sur cet appareil.")
            "failed"
        } catch (_: SecurityException) {
            notice("Android a refusé l’ouverture de ce réglage.")
            "failed"
        }
        val row = rowData().put("action", action).put("status", status)
        db.change(account, CloudTable.ACTION_LOGS, row.getString("id"), row)
        cloud.changed(account)
    }

    private fun dictate() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, cloud.settings().language)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Dicter un message")
        try {
            voiceTarget = owner to conversation
            startActivityForResult(intent, VOICE_REQUEST)
        } catch (_: ActivityNotFoundException) {
            voiceTarget = null
            notice("La dictée Android est indisponible sur cet appareil.")
        } catch (_: SecurityException) {
            voiceTarget = null
            notice("Android a refusé l’accès à la dictée.")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, result: Intent?) {
        super.onActivityResult(requestCode, resultCode, result)
        if (requestCode == CHAT_CAMERA) {
            val file = photoOutput
            photoOutput = null
            if (file != null) {
                if (resultCode == RESULT_OK && file.length() > 0L) {
                    receiveImage(androidx.core.content.FileProvider.getUriForFile(this, "$packageName.camera", file), file)
                } else file.delete()
            }
        }
        if (requestCode == CHAT_IMAGE && resultCode == RESULT_OK) result?.data?.let(::receivePickedImage)
        if (requestCode == DOCUMENT_REQUEST) importDocument(resultCode, result?.data)
        if (requestCode != VOICE_REQUEST) return
        val target = voiceTarget
        voiceTarget = null
        if (resultCode != RESULT_OK || target != (owner to conversation)) return
        val text = result?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        val current = composer ?: return
        val typed = current.text.toString().trimEnd()
        current.setText(listOf(typed, text).filter { it.isNotEmpty() }.joinToString(" "))
        current.setSelection(current.length())
    }

    private fun receivePickedImage(uri: android.net.Uri) = receiveImage(uri)

    private fun speak(text: String, language: String) {
        fun play() {
            val engine = speech ?: return
            if (engine.setLanguage(Locale.forLanguageTag(language)) < TextToSpeech.LANG_AVAILABLE) return
            engine.speak(text.take(TextToSpeech.getMaxSpeechInputLength()), TextToSpeech.QUEUE_FLUSH, null, newId())
        }
        if (speech != null) {
            if (speechReady) play()
        } else {
            val account = owner
            speech = TextToSpeech(this) { status ->
                main.post {
                    speechReady = status == TextToSpeech.SUCCESS
                    if (!isDestroyed && speechReady && account == owner && cloud.settings().voice) play()
                }
            }
        }
    }

    private fun displayText(text: String, size: Float, color: Int = Palette.muted, medium: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    internal fun label(text: String, large: Boolean = false, strong: Boolean = false, selectable: Boolean = false) =
        displayText(text, if (large) 24f else if (strong) 17f else 15f,
            if (large || strong) Palette.text else Palette.muted, large || strong).apply {
            setTextIsSelectable(selectable)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(6), 0, dp(if (large) 13 else 7))
            panel.addView(this, -1, -2)
        }

    internal fun field(hint: String, type: Int = InputType.TYPE_CLASS_TEXT, maxLength: Int = 254, multiline: Boolean = false) =
        textField(hint, type, maxLength, multiline).also {
            panel.addView(it, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(5)
                bottomMargin = dp(5)
            })
        }

    internal fun textField(hint: String, type: Int = InputType.TYPE_CLASS_TEXT, maxLength: Int = 254, multiline: Boolean = false) =
        EditText(this).apply {
            this.hint = hint
            inputType = type or if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
            if (!multiline) maxLines = 1
            filters = arrayOf(InputFilter.LengthFilter(maxLength))
            textSize = 15f
            minHeight = dp(50)
            setTextColor(Palette.text)
            setHintTextColor(Palette.muted)
            backgroundTintList = null
            background = rounded(Palette.surface, 14, Palette.outline)
            setPadding(dp(13), dp(10), dp(13), dp(10))
        }

    private fun iconButton(icon: Icon, name: String, primary: Boolean = false, action: () -> Unit) =
        android.widget.FrameLayout(this).apply {
            contentDescription = name
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
            background = if (primary) pressedSurface(Palette.cyan, 16) else pressedSurface(android.graphics.Color.TRANSPARENT,24)
            addView(Glyph(this@MainActivity, icon, if (primary) Palette.onCyan else Palette.text),
                android.widget.FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            setOnClickListener { if (isEnabled) action() }
        }

    internal fun button(text: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) Palette.onCyan else Palette.text)
        stateListAnimator = null
        minHeight = dp(48)
        backgroundTintList = null
        background = if (primary) pressedSurface(Palette.cyan, 15) else neonPanel(15)
        setPadding(dp(14), dp(9), dp(14), dp(9))
        setOnClickListener { action() }
        panel.addView(this, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })
    }

    private fun rowButton(text: String, icon: Icon, detail: String? = null, action: () -> Unit) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(54)
            setPadding(dp(13), dp(9), dp(13), dp(9))
            background = neonPanel(16)
            addView(Glyph(this@MainActivity, icon, Palette.cyan), dp(23), dp(23))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                addView(displayText(text, 15f, Palette.text, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (!detail.isNullOrBlank()) addView(displayText(detail, 12f).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Glyph(this@MainActivity, Icon.CHEVRON, Palette.muted), dp(18), dp(18))
            isFocusable = true
            setOnClickListener { action() }
        }
        panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })
    }

    internal fun toggle(text: String, value: Boolean, changed: (Boolean) -> Unit) {
        panel.addView(SwitchCompat(this).apply {
            this.text = text
            setTextColor(Palette.text)
            textSize = 15f
            minHeight = dp(48)
            setPadding(dp(3), 0, dp(3), 0)
            isChecked = value
            setOnCheckedChangeListener { _, checked -> changed(checked) }
        }, -1, -2)
    }

    internal fun confirm(message: String, onCancel: () -> Unit = {}, action: () -> Unit) {
        AlertDialog.Builder(this).setMessage(message).setNegativeButton("Annuler") { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }.setPositiveButton("Confirmer") { _, _ -> action() }.show()
    }

    internal fun dialog(title: String, message: String) {
        if (!isDestroyed && !isFinishing) AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("Fermer", null).show()
    }

    internal fun notice(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    internal fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    internal fun gap() { panel.addView(Space(this), -1, dp(10)) }

    private companion object {
        const val CHAT_IMAGE = 45
        const val CHAT_CAMERA = 46
        const val VOICE_REQUEST = 20
    }
}

internal fun LocalRow.copyData() = org.json.JSONObject(data.toString())
