package com.blacklab.app.core

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Describes every user-facing setting: its storage type, label, help text, allowed values and
 * default. It is the single source of truth for the settings search on the phone and for the
 * BlackLab Desktop UI, which renders its settings pages from [toJson] and writes changes back
 * through [apply].
 */
object SettingsSchema {

    enum class Store { BOOL, INT, FLOAT, STRING, SET }

    data class Def(
        val key: String,
        val store: Store,
        val label: String,
        val help: String = "",
        /** bool, int, float, text, choice, time (minute of day), weekday, set, percent */
        val ui: String = "",
        val options: List<Pair<String, String>> = emptyList(),
        val min: Double? = null,
        val max: Double? = null,
        val step: Double? = null,
        val unit: String = "",
        val default: Any?,
        val advanced: Boolean = false,
        val readOnly: Boolean = false,
    )

    data class Section(val id: String, val title: String, val icon: String, val description: String, val items: List<Def>)

    private val d = Settings()

    private fun bool(key: String, label: String, help: String, default: Boolean, advanced: Boolean = false) =
        Def(key, Store.BOOL, label, help, "bool", default = default, advanced = advanced)

    private fun int(key: String, label: String, help: String, default: Int, min: Int, max: Int, step: Int = 1, unit: String = "", advanced: Boolean = false) =
        Def(key, Store.INT, label, help, "int", min = min.toDouble(), max = max.toDouble(), step = step.toDouble(), unit = unit, default = default, advanced = advanced)

    private fun pct(key: String, label: String, help: String, default: Int, min: Int = 0, max: Int = 100, advanced: Boolean = false) =
        Def(key, Store.INT, label, help, "percent", min = min.toDouble(), max = max.toDouble(), step = 1.0, unit = "%", default = default, advanced = advanced)

    private fun text(key: String, label: String, help: String, default: String, advanced: Boolean = false) =
        Def(key, Store.STRING, label, help, "text", default = default, advanced = advanced)

    /** Mirrors ui/theme AccentPalette (kept here so settings don't depend on the UI layer). */
    private val PALETTES = arrayOf("MINT" to "Mint", "COBALT" to "Cobalt", "VIOLET" to "Violet", "CORAL" to "Coral", "ROSE" to "Rose",
        "FOREST" to "Forest", "AMBER" to "Amber", "OCEAN" to "Ocean", "GRAPHITE" to "Graphite", "AURORA" to "Aurora", "CRIMSON" to "Crimson",
        "MIDNIGHT" to "Midnight", "SAGE" to "Sage", "COPPER" to "Copper", "LIME" to "Lime", "PLUM" to "Plum", "SKY" to "Sky",
        "MICROSOFT" to "Microsoft Blue", "WORD" to "Word", "EXCEL" to "Excel", "POWERPOINT" to "PowerPoint", "TEAMS" to "Teams")

    /** Mirrors ui/theme LightStyle. */
    private val LIGHT_STYLES = arrayOf("CLEAN" to "Clean", "PURE" to "Pure white", "WARM" to "Warm paper", "COOL" to "Cool mist", "WASH" to "Accent wash", "FLUENT" to "Fluent Mica")

    /** Mirrors ui/theme DarkStyle and CornerStyle. */
    private val DARK_STYLES = arrayOf("GRAPHITE" to "Graphite", "OLED" to "True black", "SLATE" to "Slate", "WASH" to "Accent wash", "FLUENT" to "Fluent Mica")
    private val CORNER_STYLES = arrayOf("ROUND" to "Round", "SOFT" to "Soft", "SQUARE" to "Square", "FLUENT" to "Fluent")

    private fun choice(key: String, label: String, help: String, default: String, vararg options: Pair<String, String>, advanced: Boolean = false) =
        Def(key, Store.STRING, label, help, "choice", options.toList(), default = default, advanced = advanced)

    private fun intChoice(key: String, label: String, help: String, default: Int, vararg options: Pair<Int, String>, advanced: Boolean = false) =
        Def(key, Store.INT, label, help, "choice", options.map { it.first.toString() to it.second }, default = default, advanced = advanced)

    private fun time(key: String, label: String, help: String, default: Int) =
        Def(key, Store.INT, label, help, "time", min = 0.0, max = 1439.0, step = 5.0, default = default)

    val sections: List<Section> = listOf(
        Section("profile", "Profile & accounts", "person", "Who you are and how the Personal / Professional accounts are named.", listOf(
            text(Keys.USER_NAME, "Your name", "Used on documents, templates, photo copyright and greetings.", d.userName),
            text(Keys.JOB_TITLE, "Job title", "Shown under your name and on professional templates.", d.jobTitle),
            text(Keys.ORGANIZATION, "Organization", "Company or institution printed on professional templates.", d.organization),
            text(Keys.PERSONAL_NAME, "Personal account name", "Label for the Personal account.", d.personalName),
            text(Keys.PROFESSIONAL_NAME, "Professional account name", "Label for the Professional account.", d.professionalName),
            choice(Keys.DEFAULT_PROFILE, "Open in account", "Account BlackLab opens in after a cold start.", d.defaultProfile.name, "PERSONAL" to "Personal", "PROFESSIONAL" to "Professional"),
            choice(Keys.ACTIVE_PROFILE, "Active account", "Switches the account currently shown on the phone.", d.activeProfile.name, "PERSONAL" to "Personal", "PROFESSIONAL" to "Professional"),
        )),
        Section("appearance", "Appearance", "palette", "Theme and colors.", listOf(
            choice(Keys.THEME_MODE, "Theme", "Dark, light, follow the system, switch at sunset and sunrise, or on your own hours.", d.themeMode,
                "DARK" to "Dark", "LIGHT" to "Light", "SYSTEM" to "System", "AUTO" to "Sunset to sunrise", "SCHEDULE" to "Custom hours"),
            time(Keys.THEME_DARK_FROM, "Dark from", "Custom hours: when the dark theme starts.", d.themeDarkFrom),
            time(Keys.THEME_DARK_TO, "Dark until", "Custom hours: when the light theme comes back.", d.themeDarkTo),
            choice(Keys.LIGHT_STYLE, "Light mode style", "How the light theme's page and cards look.", d.lightStyle, *LIGHT_STYLES),
            choice(Keys.DARK_STYLE, "Dark mode style", "How the dark theme's page and cards look. True black is pure black for OLED screens.", d.darkStyle, *DARK_STYLES),
            choice(Keys.CORNER_STYLE, "Corners", "How rounded cards, buttons, fields and widgets are.", d.cornerStyle, *CORNER_STYLES),
            intChoice(Keys.UI_SCALE, "Interface size", "Compact fits more on screen. Works on top of the phone's display and font size.", d.uiScale, 100 to "Comfortable", 92 to "Compact", 85 to "Dense"),
            choice(Keys.FONT_FAMILY, "Font", "The app's typeface. Phone's font is Google Sans Flex on Pixel.", d.fontFamily, "INTER" to "Inter", "SYSTEM" to "Phone's font", "SERIF" to "Serif"),
            choice(Keys.READING_FONT, "Reading font", "For long reading: Knowledge, Journal, Summaries, text files and the document editor's zoom.", d.readingFont,
                "SAME" to "Same as the app", "SERIF" to "Serif", "SANS" to "Inter", "MONO" to "Monospace"),
            Def(Keys.READING_SIZE, Store.INT, "Reading size", "Text size for long reading.", "percent", min = 80.0, max = 160.0, step = 10.0, unit = "%", default = d.readingSize),
            choice(Keys.VISUAL_STYLE, "Visual style", "Fluent glass: Microsoft's Mica and acrylic look. Glass: a slowly moving backdrop in your palette colors with frosted cards. Solid: the classic flat look.", d.visualStyle,
                "FLUENT" to "Fluent glass", "GLASS" to "Glass", "SOLID" to "Solid"),
            choice(Keys.BACKDROP, "Backdrop", "Glass style background: Mica (still, Windows 11), moving aurora, still gradient, or plain.", d.backdrop, "MICA" to "Mica (still)", "AURORA" to "Aurora (moving)", "GRADIENT" to "Gradient (still)", "PLAIN" to "Plain"),
            Def(Keys.BACKDROP_INTENSITY, Store.INT, "Backdrop intensity", "How strongly your palette colors show behind the glass.", "percent", min = 0.0, max = 100.0, step = 5.0, unit = "%", default = d.backdropIntensity),
            Def(Keys.CARD_FROST, Store.INT, "Card frost", "How solid glass cards are. Lower lets more of the backdrop through.", "percent", min = 0.0, max = 100.0, step = 5.0, unit = "%", default = d.cardFrost),
            bool(Keys.HIGH_CONTRAST, "Stronger contrast", "Darker text and borders and deeper accents (WCAG AAA), in light and dark.", d.highContrast),
            bool(Keys.HAPTICS, "Haptic feedback", "Small vibrations when you complete, toggle, place or delete something.", d.haptics),
            bool(Keys.REDUCE_MOTION, "Reduce motion", "Shorter, simpler animations. Also follows the phone's \"Remove animations\" setting.", d.reduceMotion),
            bool(Keys.DYNAMIC_COLOR, "Material You colors", "Use wallpaper colors instead of the account accents.", d.dynamicColor),
            choice(Keys.ACCENT_PERSONAL, "Personal color", "Main color of the Personal account. Each comes with a complementary secondary color.", d.accentPersonal, *PALETTES),
            choice(Keys.SECONDARY_PERSONAL, "Personal secondary color", "Used for selections, highlights and the navigation bar. Auto picks the complement.", d.secondaryPersonal, "AUTO" to "Auto (complementary)", *PALETTES),
            choice(Keys.ACCENT_PROFESSIONAL, "Professional color", "Main color of the Professional account.", d.accentProfessional, *PALETTES),
            choice(Keys.SECONDARY_PROFESSIONAL, "Professional secondary color", "Auto picks the complement of the Professional color.", d.secondaryProfessional, "AUTO" to "Auto (complementary)", *PALETTES),
        )),
        Section("security", "Security & privacy", "lock", "App lock and account protection.", listOf(
            bool(Keys.APP_LOCK, "Lock BlackLab", "Require fingerprint, face or screen lock to open the app.", d.appLock),
            bool(Keys.LOCK_PROFESSIONAL, "Lock Professional account", "Require unlock when switching to the Professional account.", d.lockProfessional),
            intChoice(Keys.LOCK_TIMEOUT, "Lock after leaving", "Grace period before the app locks again.", d.lockTimeoutSec, 0 to "Immediately", 30 to "30 seconds", 60 to "1 minute", 300 to "5 minutes", 900 to "15 minutes"),
            choice(Keys.WIDGET_PRIVACY, "Widget details", "What home-screen widgets show. Widgets on the lock screen always hide details.", d.widgetPrivacy,
                "SHOW" to "Show titles and items", "COUNTS" to "Counts only"),
            bool(Keys.SIG_CONFIRM, "Confirm before signing", "Ask for your fingerprint or screen lock before your saved signature is placed on a document.", d.sigConfirm),
        )),
        Section("home", "Home dashboard", "home", "Choose which cards appear on Home. Reorder them on the phone in Settings › Home dashboard.",
            HomeLayout.cards.map { c -> bool(HomeLayout.showKey(c.id), "Show ${c.label}", c.help, true) } + listOf(
                Def(HomeLayout.ORDER_KEY, Store.STRING, "Card order", "Card ids, comma separated, top to bottom. Leave blank for the default order.", "text", default = "", advanced = true),
            )),
        Section("notes", "Notes", "note", "Keep-style notes: lists, reminders, labels and how they show on Home.", listOf(
            bool(Keys.NOTES_NEW_BOTTOM, "Add new items to bottom", "New list items go at the end of a list; off puts them at the top.", d.notesNewBottom),
            bool(Keys.NOTES_CHECKED_BOTTOM, "Move checked items to bottom", "Ticked items drop into a Checked section; off leaves them in place, crossed out.", d.notesCheckedBottom),
            choice(Keys.NOTES_HOME_MODE, "Which notes show on Home", "What the Home Notes card shows.", d.notesHomeMode, "PINNED_RECENT" to "Pinned, then latest", "PINNED" to "Pinned only", "RECENT" to "Latest only"),
            int(Keys.NOTES_HOME_COUNT, "How many notes on Home", "Number of notes on the Home Notes card.", d.notesHomeCount, 2, 12, 1, "notes"),
            bool(Keys.NOTES_HOME_BAR, "Take a note bar on Home", "Start a note, list, drawing, voice note or photo note right from Home.", d.notesHomeBar),
        )),
        Section("assistant", "Assistant", "assistant", "Your personal assistant: personality, brain and behavior.", listOf(
            text(Keys.ASST_NAME, "Assistant name", "What the assistant calls itself.", d.asstName),
            choice(Keys.ASST_PERSONA, "Personality", "How replies are worded.", d.asstPersona, "LAIDBACK" to "Laid-back & funny", "PROFESSIONAL" to "Professional", "CONCISE" to "Just the facts"),
            bool(Keys.ASST_USE_NANO, "On-device AI (Gemini Nano)", "Use the Pixel's built-in Gemini Nano for open questions. Runs fully offline.", d.asstUseNano),
            bool(Keys.ASST_DESKTOP_JOBS, "Hand off work to the computer", "New recordings are transcribed on the computer (meeting notes and tasks come back), nameplate photos go into its equipment registry, and it sends a morning brief and a Friday summary.", d.asstDesktopJobs),
            bool(Keys.ASST_DESKTOP_AI, "Use the desktop AI", "When the computer running BlackLab Desktop is reachable (USB or Wireless debugging), the assistant, summaries and Talk use its local model; otherwise Gemini Nano.", d.asstDesktopAi),
            choice(Keys.ASST_CLOUD_AI, "Cloud AI (Gemini)", "With a free Google AI Studio key: Fallback uses Gemini only when the desktop and Gemini Nano can't answer; Prefer uses it before Gemini Nano. Photo features ask first.", d.asstCloudAi, "OFF" to "Off", "FALLBACK" to "Fallback", "PREFER" to "Prefer"),
            text(Keys.ASST_GEMINI_MODEL, "Gemini model", "Model name for the Gemini API.", d.asstGeminiModel, advanced = true),
            text(Keys.ASST_MODEL, "Assistant model", "Who answers in the assistant: auto, claude:opus / claude:sonnet / claude:haiku / claude:fable (through your Claude subscription on the computer), gemini:<model>, nano:on-device or local:<model>. Easier: the model menu at the top of the assistant.", d.asstModel, advanced = true),
            bool(Keys.WAKE_WORD, "Wake word", "Listen for a wake word (Picovoice, on the phone) and answer hands-free. Starts when BlackLab is open.", d.wakeWord),
            choice(Keys.WAKE_KEYWORD, "Wake word phrase", "Built-in words, or your own .ppn file (e.g. “Hey Todd”) imported on the phone.", d.wakeKeyword, "JARVIS" to "Jarvis", "COMPUTER" to "Computer", "PORCUPINE" to "Porcupine", "BUMBLEBEE" to "Bumblebee", "TERMINATOR" to "Terminator", "PICOVOICE" to "Picovoice", "AMERICANO" to "Americano", "BLUEBERRY" to "Blueberry", "GRAPEFRUIT" to "Grapefruit", "GRASSHOPPER" to "Grasshopper", "CUSTOM" to "Custom (.ppn)"),
            pct(Keys.WAKE_SENSITIVITY, "Wake word sensitivity", "Higher catches more but may wake by mistake.", d.wakeSensitivity, advanced = true),
            bool(Keys.WEATHER_TASKS, "Weather prep tasks", "Freeze, heat, storm, wind, heavy rain and snow in the forecast become Professional tasks with checklists.", d.weatherTasks),
            text(Keys.WEATHER_SITE, "Weather site", "Leave blank to use the phone's location, or enter “lat, lon” for your facility.", d.weatherSite),
            pct(Keys.ASST_NANO_TEMP, "Creativity", "Gemini Nano temperature. Lower is more predictable.", d.asstNanoTemp, advanced = true),
            int(Keys.ASST_NANO_TOKENS, "Max reply length", "Upper bound on Gemini Nano output tokens.", d.asstNanoTokens, 64, 1024, 32, "tokens", advanced = true),
            bool(Keys.ASST_OFFLINE_ONLY, "Offline only", "Never use the network: no ElevenLabs, Gmail, Drive or docs search.", d.asstOfflineOnly),
            bool(Keys.ASST_CONFIRM, "Confirm before acting", "Ask before sending email, deleting or changing settings.", d.asstConfirm),
            int(Keys.ASST_HISTORY, "Conversation history", "Messages kept on the phone.", d.asstHistory, 20, 2000, 20, "messages", advanced = true),
            bool(Keys.ASST_BRIEF_ON_OPEN, "Brief me when I open it", "Speak the daily briefing the first time you open the assistant each day.", d.asstBriefOnOpen),
            text(Keys.ASST_WO_LIST, "Work-order list", "To-Do list that Snap-to-Work-Order and meeting actions file into.", d.asstWorkOrderList, advanced = true),
        )),
        Section("voice", "Assistant voice", "voice", "Speech output and listening.", listOf(
            bool(Keys.ASST_SPEAK, "Speak replies", "Read replies aloud.", d.asstSpeak),
            choice(Keys.ASST_VOICE_ENGINE, "Voice engine", "Auto uses ElevenLabs when online and within budget, then your home AI server's voice (free, private), then the on-device voice. Home AI voice never spends ElevenLabs credits.", d.asstVoiceEngine,
                "AUTO" to "Auto", "HOME" to "Home AI voice", "ELEVENLABS" to "ElevenLabs only", "DEVICE" to "On-device only"),
            choice(Keys.ASST_ELEVEN_VOICE, "ElevenLabs voice", "Laid-back, gravelly male voices work best for the default personality.", d.asstElevenVoice,
                "CwhRBWXzGAHq8TQ4Fs17" to "Roger · laid-back, casual, resonant",
                "N2lVS1w4EtoT3dr4eOWO" to "Callum · husky",
                "iP95p4xoKVk53GoZ742B" to "Chris · charming, down-to-earth",
                "bIHbv24MWmeRgasZH58o" to "Will · relaxed optimist",
                "nPczCjzI2devNBz1zQrb" to "Brian · deep, comforting",
                "cjVigY5qzO86Huf0OWal" to "Eric · smooth",
                "EXAVITQu4vr4xnSDxMaL" to "Sarah · warm, confident",
                "JBFqnCBsd6RMkjVDRZzb" to "George · British storyteller"),
            choice(Keys.ASST_ELEVEN_MODEL, "ElevenLabs model", "Flash is fastest and uses half the credits.", d.asstElevenModel,
                "eleven_flash_v2_5" to "Flash v2.5 (fast, cheap)", "eleven_turbo_v2_5" to "Turbo v2.5", "eleven_multilingual_v2" to "Multilingual v2 (richest)", advanced = true),
            pct(Keys.ASST_ELEVEN_STABILITY, "Stability", "Lower is more expressive, higher is more even.", d.asstElevenStability, advanced = true),
            pct(Keys.ASST_ELEVEN_SIMILARITY, "Clarity / similarity", "How closely to match the base voice.", d.asstElevenSimilarity, advanced = true),
            pct(Keys.ASST_ELEVEN_STYLE, "Style exaggeration", "Adds delivery and attitude.", d.asstElevenStyle, advanced = true),
            int(Keys.ASST_ELEVEN_BUDGET, "Monthly ElevenLabs budget", "Characters per month before falling back to the on-device voice (free tier is 10,000).", d.asstElevenBudget, 0, 500_000, 500, "chars"),
            pct(Keys.ASST_RATE, "On-device speech rate", "Speed of the offline voice.", d.asstSpeechRate, 50, 200),
            pct(Keys.ASST_PITCH, "On-device pitch", "Lower sounds deeper.", d.asstPitch, 50, 150),
            bool(Keys.ASST_AUTO_LISTEN, "Keep listening", "Start listening again after a spoken reply, for back-and-forth conversation.", d.asstAutoListen),
        )),
        Section("knowledge", "Assistant knowledge", "search", "What “Ask my files” indexes on the phone. All indexing is local.", listOf(
            bool(Keys.ASST_INDEX_DOCS, "Documents", "Index document text.", d.asstIndexDocs),
            bool(Keys.ASST_INDEX_JOURNAL, "Journal", "Index journal entries.", d.asstIndexJournal),
            bool(Keys.ASST_INDEX_TRANSCRIPTS, "Recordings & dictation", "Index transcripts.", d.asstIndexTranscripts),
            bool(Keys.ASST_INDEX_TASKS, "Tasks, events & courses", "Index titles and notes.", d.asstIndexTasks),
            bool(Keys.ASST_INDEX_OPS, "Facility", "Index assets, inspections and work orders.", d.asstIndexOps),
        )),
        Section("car", "Android Auto", "car", "BlackLab on your car's display (set up for the 2023 Hyundai Santa Fe).", listOf(
            bool(Keys.CAR_SPEAK, "Speak replies in the car", "Read answers, summaries and confirmations aloud through the car speakers.", d.carSpeak),
            bool(Keys.CAR_AUTO_LISTEN, "Hands-free conversations", "In Talk, listen again after each answer so you can keep the conversation going without touching the screen.", d.carAutoListen),
            bool(Keys.CAR_BRIEF_ON_START, "Brief me when I connect", "Speak the daily briefing the first time BlackLab opens in the car each day.", d.carBriefOnStart),
        )),
        Section("google", "Google services", "cloud", "Gmail, Drive and Keep through your Google account.", listOf(
            Def(Keys.GOOGLE_ACCOUNT, Store.STRING, "Signed-in account", "Sign in on the phone under Settings › Assistant.", "text", default = "", readOnly = true),
            int(Keys.ASST_GMAIL_MAX, "Emails per summary", "How many messages the assistant reads for an inbox summary.", d.asstGmailMax, 1, 50),
            text(Keys.ASST_DRIVE_FOLDER, "Drive folder", "Folder that “upload to Drive” files go into.", d.asstDriveFolder),
        )),
        Section("sync", "Desktop link & sync", "sync", "How the phone talks to BlackLab Desktop.", listOf(
            bool(Keys.LINK_ENABLED, "Desktop link", "Run the local link server so BlackLab Desktop can sync over USB or Wi-Fi.", d.linkEnabled),
            bool(Keys.LINK_LAN, "Allow Wi-Fi connections", "Listen on the local network, not just USB. Still requires the pairing code.", d.linkLan),
            bool(Keys.LINK_TAILNET, "Allow Tailscale connections", "Accept BlackLab Desktop from your own tailnet (encrypted, works away from home). Still requires the pairing code.", d.linkTailnet),
            int(Keys.LINK_PORT, "Link port", "TCP port of the link server.", d.linkPort, 1024, 65535, advanced = true),
            bool(Keys.CLOUD_SYNC, "Cloud sync (Google Drive)", "Mirror settings and a data snapshot to your Drive's hidden app folder so the web UI works from anywhere.", d.cloudSync),
            intChoice(Keys.CLOUD_SYNC_MIN, "Cloud sync interval", "Background sync period.", d.cloudSyncMinutes, 15 to "15 minutes", 30 to "30 minutes", 60 to "1 hour", 180 to "3 hours"),
        )),
        Section("vault", "Obsidian vault", "book", "Mirror BlackLab into your Obsidian vault on the computer (via BlackLab Desktop): linked notes, a daily timeline and 13 knowledge nodes. Behavioral Health, keys, the VIN and plate never go.", listOf(
            bool(Keys.VAULT_ENABLED, "Mirror to the vault", "Send BlackLab's data to the vault while the desktop link is up (every 15 minutes when something changed).", d.vaultEnabled),
            bool(Keys.VAULT_FACILITY, "Facility", "Assets, inspections & PM, the work log.", d.vaultFacility),
            bool(Keys.VAULT_TASKS, "Tasks & calendar", "Tasks, work orders and the next 30 days of events.", d.vaultTasks),
            bool(Keys.VAULT_NOTES, "Notes & notebooks", "Notes and notebook pages (locked sections stay on the phone).", d.vaultNotes),
            bool(Keys.VAULT_LEARNING, "Learning", "Courses, assignments and certifications.", d.vaultLearning),
            bool(Keys.VAULT_RECORDINGS, "Recordings", "Transcripts and notes of your recordings.", d.vaultRecordings),
            bool(Keys.VAULT_JOURNAL, "Journal", "Your journal entries. Off unless you want them there.", d.vaultJournal),
        )),
        Section("calendar", "Schedule", "calendar", "Calendar views, working hours and overlays.", listOf(
            Def(Keys.WEEK_START, Store.INT, "Week starts on", "First day of week in calendar grids.", "weekday",
                (1..7).map { it.toString() to java.time.DayOfWeek.of(it).name.lowercase().replaceFirstChar { c -> c.uppercase() } }, default = d.weekStart),
            choice(Keys.CALENDAR_VIEW, "Default view", "View the Schedule opens in.", d.calendarView, "MONTH" to "Month", "WEEK" to "Week", "THREE" to "3 days", "DAY" to "Day", "AGENDA" to "Schedule"),
            time(Keys.WORK_START, "Working hours start", "Used by Find a time and Plan my day.", d.workStartMinute),
            time(Keys.WORK_END, "Working hours end", "Used by Find a time and Plan my day.", d.workEndMinute),
            int(Keys.DEFAULT_EVENT_MIN, "Default event length", "Length of new events.", d.defaultEventMinutes, 5, 480, 5, "min"),
            int(Keys.DEFAULT_EVENT_REMINDER, "Default event reminder", "Minutes before new events.", d.defaultEventReminder, 0, 10080, 5, "min"),
            bool(Keys.SHOW_DEVICE_CALS, "Show phone calendars", "Overlay Google / Outlook calendars from the phone.", d.showDeviceCalendars),
            bool(Keys.SHOW_TASKS_IN_CAL, "Show dated tasks", "Show tasks with due dates in the calendar.", d.showTasksInCalendar),
            bool(Keys.SHOW_CLASSES_IN_CAL, "Show classes & deadlines", "Show class meetings, assignments and exams.", d.showClassesInCalendar),
            bool(Keys.SHOW_OTHER_PROFILE_CAL, "Overlay other account", "Show the other account's events too.", d.showOtherProfileInCalendar),
            Def(Keys.HIDDEN_DEVICE_CALS, Store.SET, "Hidden phone calendars", "Phone calendar IDs that are hidden.", "set", default = emptyList<String>(), advanced = true),
        )),
        Section("notifications", "Notifications", "bell", "Daily summaries and default reminders.", listOf(
            bool(Keys.AGENDA_NOTIFY, "Morning agenda", "Daily summary notification.", d.agendaNotify),
            time(Keys.AGENDA_MINUTE, "Agenda time", "When the morning agenda arrives.", d.agendaMinute),
            bool(Keys.JOURNAL_REMINDER, "Journal reminder", "Nudge if you haven't written today.", d.journalReminder),
            time(Keys.JOURNAL_MINUTE, "Journal reminder time", "When the journal nudge arrives.", d.journalMinute),
            int(Keys.CLASS_REMINDER, "Class reminder", "Minutes before each class meeting.", d.classReminderMinutes, 0, 240, 5, "min"),
            time(Keys.TASK_REMINDER_MINUTE, "Default task reminder time", "Time used when a task has a date but no time.", d.defaultTaskReminderMinute),
        )),
        Section("tasks", "To-Do", "tasks", "Task list behavior.", listOf(
            choice(Keys.TASK_SORT, "Sort tasks by", "Default ordering in lists.", d.taskSort, "DUE" to "Due date", "PRIORITY" to "Priority", "IMPORTANT" to "Importance", "CREATED" to "Creation date", "ALPHA" to "Alphabetically"),
            bool(Keys.SHOW_COMPLETED, "Show completed tasks", "Keep completed tasks visible at the bottom of lists.", d.showCompletedTasks),
        )),
        Section("documents", "Documents", "doc", "Document editor defaults.", listOf(
            choice(Keys.DOC_SORT, "Sort documents by", "Default ordering.", d.docSort, "UPDATED" to "Last modified", "CREATED" to "Date created", "TITLE" to "Title", "WORDS" to "Length"),
            choice(Keys.PAGE_SIZE, "Default page size", "Page setup for new documents.", d.defaultPageSize, "LETTER" to "Letter", "A4" to "A4", "LEGAL" to "Legal", "A5" to "A5"),
        )),
        Section("camera", "Camera", "camera", "Capture quality, video and photo metadata.", listOf(
            bool(Keys.CAM_GRID, "Grid lines", "Rule-of-thirds overlay.", d.camGrid),
            bool(Keys.CAM_SHUTTER, "Shutter sound", "Play the shutter sound.", d.camShutterSound),
            bool(Keys.CAM_ULTRA_HDR, "Ultra HDR photos", "Save JPEG_R with an HDR gain map.", d.camUltraHdr),
            bool(Keys.CAM_MAX_RES, "Maximum resolution", "Capture at full sensor resolution (slower, larger files).", d.camMaxResolution),
            choice(Keys.CAM_ASPECT, "Photo aspect ratio", "Frame shape.", d.camAspect, "4:3" to "4:3", "16:9" to "16:9"),
            choice(Keys.CAM_FILTER, "Default look", "Look applied to new photos.", d.camFilter,
                "NONE" to "Original", "SEVENTIES" to "1970s", "VIVID" to "Vivid", "NOIR" to "Noir", "SILVER" to "Silver", "GOLDEN" to "Golden hour",
                "ARCTIC" to "Arctic", "CINEMATIC" to "Cinematic", "MATTE" to "Matte fade", "CROSS" to "Cross-process"),
            bool(Keys.CAM_VINTAGE_DATE, "1970s date stamp", "Burn the orange date stamp into 1970s-look photos.", d.camVintageDate),
            choice(Keys.CAM_VIDEO_QUALITY, "Video resolution", "Recording resolution.", d.camVideoQuality, "UHD" to "4K", "FHD" to "1080p", "HD" to "720p"),
            intChoice(Keys.CAM_FPS, "Video frame rate", "Frames per second.", d.camVideoFps, 24 to "24 fps", 30 to "30 fps", 60 to "60 fps"),
            bool(Keys.CAM_STABILIZATION, "Stabilization", "Preview and video stabilization.", d.camStabilization),
            bool(Keys.CAM_HDR_VIDEO, "10-bit HDR video", "Record HLG HDR video when supported.", d.camHdrVideo),
            choice(Keys.CAM_PANO_QUALITY, "Panorama quality", "Ultra keeps more resolution but takes longer.", d.camPanoQuality, "HIGH" to "High", "ULTRA" to "Ultra"),
            bool(Keys.CAM_GEOTAG, "Geotag photos", "Write GPS location to EXIF.", d.camGeotag),
            bool(Keys.CAM_INFO_TAGS, "Detailed photo info", "Address, compass heading, altitude, author and copyright in EXIF.", d.camInfoTags),
            bool(Keys.CAM_INFO_STAMP, "Info stamp", "Burn date, place and GPS into the picture.", d.camInfoStamp),
        )),
        Section("recorder", "Recorder", "mic", "Audio format, source and processing.", listOf(
            choice(Keys.REC_FORMAT, "Format", "M4A (AAC) or lossless WAV.", d.recFormat, "M4A" to "M4A (AAC)", "WAV" to "WAV (lossless)"),
            intChoice(Keys.REC_RATE, "Sample rate", "Higher captures more detail.", d.recSampleRate, 16000 to "16 kHz", 22050 to "22.05 kHz", 32000 to "32 kHz", 44100 to "44.1 kHz", 48000 to "48 kHz", 96000 to "96 kHz"),
            intChoice(Keys.REC_CHANNELS, "Channels", "Mono or stereo.", d.recChannels, 1 to "Mono", 2 to "Stereo"),
            intChoice(Keys.REC_BITRATE, "AAC bitrate", "Only for M4A.", d.recBitrate, 64000 to "64 kbps", 96000 to "96 kbps", 128000 to "128 kbps", 192000 to "192 kbps", 256000 to "256 kbps", 320000 to "320 kbps"),
            choice(Keys.REC_SOURCE, "Microphone source", "Processing applied by Android.", d.recSource, *MIC_SOURCES),
            bool(Keys.REC_NS, "Noise suppression", "Reduce steady background noise.", d.recNoiseSuppress),
            bool(Keys.REC_AGC, "Automatic gain", "Level out loud and quiet speakers.", d.recAgc),
            bool(Keys.REC_AEC, "Echo cancellation", "Remove speaker echo.", d.recEchoCancel),
            int(Keys.REC_GAIN, "Digital gain", "Boost quiet recordings.", d.recGainDb, 0, 24, 1, "dB"),
            bool(Keys.REC_TRANSCRIPT, "Live transcription", "Transcribe on-device while recording (beta).", d.recLiveTranscript),
        )),
        Section("dictation", "Dictation", "dictation", "Transcription, voice commands and audio.", listOf(
            bool(Keys.DICT_COMMANDS, "Voice commands", "“pause recording”, “new paragraph”, “mark that”…", d.dictVoiceCommands),
            bool(Keys.DICT_HANDS_FREE, "Hands-free standby", "Wait for “start recording”.", d.dictHandsFree),
            bool(Keys.DICT_ON_DEVICE, "On-device recognition", "Keep speech on the phone.", d.dictOnDevice),
            bool(Keys.DICT_TIMESTAMPS, "Timestamps in transcript", "Prefix paragraphs with elapsed time.", d.dictTimestamps),
            bool(Keys.DICT_GEOTAG, "Save location", "Store GPS and address with each session.", d.dictGeotag),
            text(Keys.DICT_VOCAB, "Custom vocabulary", "Comma-separated names and jargon to bias recognition.", d.dictVocabulary),
            choice(Keys.DICT_SOURCE, "Microphone source", "Processing applied by Android.", d.dictSource, *MIC_SOURCES),
            bool(Keys.DICT_NS, "Noise suppression", "Reduce background noise.", d.dictNoiseSuppress),
            bool(Keys.DICT_AGC, "Automatic gain", "Level out speakers.", d.dictAgc),
        )),
        Section("education", "Education", "school", "Degree progress and study timer.", listOf(
            Def(Keys.TARGET_CREDITS, Store.FLOAT, "Degree credits", "Credits needed to graduate.", "float", min = 1.0, max = 400.0, step = 0.5, unit = "credits", default = d.targetCredits),
            int(Keys.POMO_WORK, "Focus length", "Pomodoro focus minutes.", d.pomodoroWork, 5, 120, 1, "min"),
            int(Keys.POMO_BREAK, "Short break", "Minutes.", d.pomodoroBreak, 1, 30, 1, "min"),
            int(Keys.POMO_LONG, "Long break", "Minutes.", d.pomodoroLongBreak, 5, 60, 1, "min"),
            int(Keys.STUDY_GOAL, "Weekly study goal", "Minutes per week.", d.weeklyStudyGoalMin, 0, 3000, 15, "min"),
        )),
        Section("storage", "Storage & backup", "storage", "Backups of the database and settings.", listOf(
            bool(Keys.AUTO_BACKUP, "Automatic daily backup", "Keeps the 14 most recent in BlackLab/Backups.", d.autoBackup),
        )),
        Section("updates", "App updates", "sync", "New versions from BlackLab's GitHub Releases, checked against the published checksum and your signing key.", listOf(
            bool(Keys.UPDATE_AUTO, "Check for updates weekly", "Asks GitHub once a week whether a newer release exists and notifies you. Nothing downloads without your OK.", d.updateAuto),
        )),
    )

    private val byKey: Map<String, Def> by lazy { sections.flatMap { it.items }.associateBy { it.key } }

    fun def(key: String): Def? = byKey[key]

    fun read(prefs: SharedPreferences, def: Def): Any? = when (def.store) {
        Store.BOOL -> prefs.getBoolean(def.key, def.default as Boolean)
        Store.INT -> prefs.getInt(def.key, (def.default as Number).toInt())
        Store.FLOAT -> prefs.getFloat(def.key, (def.default as Number).toFloat()).toDouble()
        Store.STRING -> prefs.getString(def.key, def.default as String?) ?: def.default
        Store.SET -> prefs.getStringSet(def.key, emptySet())?.toList() ?: emptyList<String>()
    }

    /** Current values for every setting, keyed by preference key. */
    fun values(prefs: SharedPreferences): JSONObject = JSONObject().apply {
        sections.flatMap { it.items }.forEach { def ->
            when (val v = read(prefs, def)) {
                is List<*> -> put(def.key, JSONArray(v))
                else -> put(def.key, v)
            }
        }
    }

    /**
     * Validates and writes a batch of changes. Returns the keys that were applied; unknown,
     * read-only or out-of-range values are skipped.
     */
    fun apply(repo: SettingsRepository, changes: JSONObject): List<String> {
        val applied = ArrayList<String>()
        repo.update {
            changes.keys().forEach { key ->
                val def = byKey[key] ?: return@forEach
                if (def.readOnly) return@forEach
                val raw = changes.opt(key)
                val ok = runCatching {
                    when (def.store) {
                        Store.BOOL -> putBoolean(key, raw as? Boolean ?: raw.toString().toBooleanStrict())
                        Store.INT -> {
                            val v = (raw as? Number)?.toInt() ?: raw.toString().toDouble().toInt()
                            if (def.ui == "choice" && def.options.none { it.first == v.toString() }) error("not an option")
                            if (def.min != null && v < def.min || def.max != null && v > def.max) error("out of range")
                            putInt(key, v)
                        }
                        Store.FLOAT -> {
                            val v = (raw as? Number)?.toDouble() ?: raw.toString().toDouble()
                            if (def.min != null && v < def.min || def.max != null && v > def.max) error("out of range")
                            putFloat(key, v.toFloat())
                        }
                        Store.STRING -> {
                            val v = raw.toString()
                            if (def.ui == "choice" && def.options.none { it.first == v }) error("not an option")
                            putString(key, v.take(2000))
                        }
                        Store.SET -> {
                            val arr = raw as? JSONArray ?: JSONArray()
                            putStringSet(key, (0 until arr.length()).map { arr.getString(it) }.toSet())
                        }
                    }
                }.isSuccess
                if (ok) applied += key
            }
        }
        return applied
    }

    fun toJson(): JSONArray = JSONArray().apply {
        sections.forEach { s ->
            put(JSONObject().apply {
                put("id", s.id); put("title", s.title); put("icon", s.icon); put("description", s.description)
                put("items", JSONArray().apply {
                    s.items.forEach { def ->
                        put(JSONObject().apply {
                            put("key", def.key); put("store", def.store.name.lowercase()); put("label", def.label); put("help", def.help)
                            put("ui", def.ui); put("advanced", def.advanced); put("readOnly", def.readOnly); put("unit", def.unit)
                            def.min?.let { put("min", it) }; def.max?.let { put("max", it) }; def.step?.let { put("step", it) }
                            put("default", when (val v = def.default) { is List<*> -> JSONArray(v); null -> JSONObject.NULL; else -> v })
                            if (def.options.isNotEmpty()) put("options", JSONArray().apply {
                                def.options.forEach { (value, label) -> put(JSONObject().put("value", value).put("label", label)) }
                            })
                        })
                    }
                })
            })
        }
    }
}

private val MIC_SOURCES = arrayOf(
    "MIC" to "Standard microphone",
    "CAMCORDER" to "Camcorder (directional / stereo)",
    "VOICE_RECOGNITION" to "Voice (minimal processing)",
    "VOICE_COMMUNICATION" to "Meeting / call (echo & noise cancel)",
    "UNPROCESSED" to "Raw / unprocessed",
    "VOICE_PERFORMANCE" to "Music / performance",
)
