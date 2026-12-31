package com.blacklab.app.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Settings(
    val onboarded: Boolean = false,
    val activeProfile: Profile = Profile.PERSONAL,
    val defaultProfile: Profile = Profile.PERSONAL,
    val userName: String = "",
    val jobTitle: String = "",
    val personalName: String = "Personal",
    val professionalName: String = "Professional",
    val organization: String = "",
    // appearance
    val themeMode: String = "DARK", // DARK, LIGHT, SYSTEM, AUTO (sunset→sunrise), SCHEDULE
    val themeDarkFrom: Int = 19 * 60, // minutes after midnight, for SCHEDULE (and AUTO without a location)
    val themeDarkTo: Int = 7 * 60,
    val dynamicColor: Boolean = false,
    // security
    val appLock: Boolean = false,
    val lockProfessional: Boolean = false,
    val lockTimeoutSec: Int = 60,
    // calendar
    val weekStart: Int = 7, // java.time.DayOfWeek value; 7 = Sunday
    val workStartMinute: Int = 7 * 60,
    val workEndMinute: Int = 17 * 60,
    val defaultEventMinutes: Int = 60,
    val defaultEventReminder: Int = 15,
    val showDeviceCalendars: Boolean = false,
    val hiddenDeviceCalendars: Set<String> = emptySet(),
    val showTasksInCalendar: Boolean = true,
    val showClassesInCalendar: Boolean = true,
    val showOtherProfileInCalendar: Boolean = false,
    val calendarView: String = "MONTH",
    // notifications
    val agendaNotify: Boolean = true,
    val agendaMinute: Int = 7 * 60,
    val journalReminder: Boolean = false,
    val journalMinute: Int = 21 * 60,
    val classReminderMinutes: Int = 15,
    val defaultTaskReminderMinute: Int = 9 * 60,
    // recorder
    val recFormat: String = "M4A", // M4A, WAV
    val recSampleRate: Int = 48000,
    val recChannels: Int = 1,
    val recBitrate: Int = 192_000,
    val recSource: String = "MIC",
    val recNoiseSuppress: Boolean = false,
    val recAgc: Boolean = false,
    val recEchoCancel: Boolean = false,
    val recGainDb: Int = 0,
    val recLiveTranscript: Boolean = false,
    // camera
    val camGrid: Boolean = true,
    val camShutterSound: Boolean = true,
    val camUltraHdr: Boolean = true,
    val camMaxResolution: Boolean = false,
    val camVideoQuality: String = "UHD",
    val camStabilization: Boolean = true,
    val camHdrVideo: Boolean = false,
    val camVideoFps: Int = 30,
    val camAspect: String = "4:3",
    val camGeotag: Boolean = true,
    val camInfoTags: Boolean = true, // address, compass heading, altitude, author & copyright in EXIF
    val camInfoStamp: Boolean = false, // burn date / place / GPS into the picture
    val camFilter: String = "NONE",
    val camVintageDate: Boolean = true,
    val camPanoQuality: String = "HIGH", // HIGH, ULTRA
    // dictation
    val dictVoiceCommands: Boolean = true,
    val dictHandsFree: Boolean = false,
    val dictGeotag: Boolean = true,
    val dictVocabulary: String = "",
    val dictSource: String = "MIC",
    val dictNoiseSuppress: Boolean = true,
    val dictAgc: Boolean = true,
    val dictTimestamps: Boolean = true,
    val dictOnDevice: Boolean = true,
    // education
    val targetCredits: Double = 120.0,
    val pomodoroWork: Int = 25,
    val pomodoroBreak: Int = 5,
    val pomodoroLongBreak: Int = 15,
    val weeklyStudyGoalMin: Int = 300,
    // tasks
    val taskSort: String = "DUE",
    val showCompletedTasks: Boolean = true,
    // documents
    val docSort: String = "UPDATED",
    val defaultPageSize: String = "LETTER",
    // storage
    val autoBackup: Boolean = true,
    val lastBackupDay: Long = 0,
    // assistant
    val asstName: String = "BlackLab",
    val asstPersona: String = "LAIDBACK", // LAIDBACK, PROFESSIONAL, CONCISE
    val asstSpeak: Boolean = true,
    val asstVoiceEngine: String = "AUTO", // AUTO, HOME (Kokoro on the AI server), ELEVENLABS, DEVICE
    val asstElevenVoice: String = "CwhRBWXzGAHq8TQ4Fs17",
    val asstElevenModel: String = "eleven_flash_v2_5",
    val asstElevenStability: Int = 40,
    val asstElevenSimilarity: Int = 75,
    val asstElevenStyle: Int = 35,
    val asstElevenBudget: Int = 9000,
    val asstSpeechRate: Int = 100,
    val asstPitch: Int = 88,
    val asstAutoListen: Boolean = false,
    val asstConfirm: Boolean = true,
    val asstUseNano: Boolean = true,
    /** Use the desktop's local AI (Ollama via BlackLab Desktop) whenever the computer is reachable. */
    val asstDesktopAi: Boolean = true,
    val asstDesktopJobs: Boolean = true,
    /** Gemini API (cloud): OFF, FALLBACK (only when the desktop and Gemini Nano can't) or PREFER (before Gemini Nano). */
    val asstCloudAi: String = "FALLBACK",
    val asstGeminiModel: String = "gemini-2.5-flash",
    /** The assistant's chosen model: "auto", "claude:opus|sonnet|haiku|fable" (on the computer, your Claude subscription),
     *  "gemini:<model>" (Gemini API from the phone), "nano:on-device" or "local:<ollama model>" (the computer). */
    val asstModel: String = "auto",
    /** Picovoice wake word. */
    val wakeWord: Boolean = false,
    val wakeKeyword: String = "JARVIS",
    val wakeSensitivity: Int = 60,
    /** OpenWeatherMap: facility prep tasks from forecast alerts, and an optional fixed site "lat, lon". */
    val weatherTasks: Boolean = true,
    val weatherSite: String = "",
    val asstNanoTemp: Int = 30,
    val asstNanoTokens: Int = 320,
    val asstOfflineOnly: Boolean = false,
    val asstIndexDocs: Boolean = true,
    val asstIndexJournal: Boolean = true,
    val asstIndexTranscripts: Boolean = true,
    val asstIndexTasks: Boolean = true,
    val asstIndexOps: Boolean = true,
    val vaultEnabled: Boolean = true,
    val vaultFacility: Boolean = true,
    val vaultTasks: Boolean = true,
    val vaultNotes: Boolean = true,
    val vaultLearning: Boolean = true,
    val vaultRecordings: Boolean = true,
    val vaultJournal: Boolean = false,
    val asstHistory: Int = 200,
    val asstGmailMax: Int = 8,
    val asstDriveFolder: String = "BlackLab",
    val asstWorkOrderList: String = "Work Orders",
    val asstBriefOnOpen: Boolean = false,
    // Android Auto
    val carSpeak: Boolean = true,
    val carAutoListen: Boolean = true,
    val carBriefOnStart: Boolean = false,
    // desktop link & cloud sync
    val linkEnabled: Boolean = false,
    val linkLan: Boolean = false,
    /** Accept the desktop over Tailscale (both ends on the tailnet; WireGuard-encrypted). */
    val linkTailnet: Boolean = false,
    val linkPort: Int = 8765,
    val cloudSync: Boolean = false,
    val cloudSyncMinutes: Int = 15,
    val googleAccount: String = "",
    // widgets
    val widgetPrivacy: String = "SHOW", // SHOW, COUNTS
    // app updates
    val updateAuto: Boolean = false,
    val updateLastCheck: Long = 0,
    val updateSkip: String = "",
    // colors (ui/theme/Theme.kt AccentPalette names; secondary "AUTO" = the palette's complement)
    val accentPersonal: String = "MINT",
    val accentProfessional: String = "COBALT",
    val secondaryPersonal: String = "AUTO",
    val secondaryProfessional: String = "AUTO",
    /** ui/theme LightStyle name: how light mode's page and cards look. */
    val lightStyle: String = "CLEAN",
    /** AAA-level text and accent contrast with darker borders, in light and dark. */
    val highContrast: Boolean = false,
    /** GLASS (aurora backdrop + frosted cards) or SOLID. */
    val visualStyle: String = "GLASS",
    /** AURORA (moving), GRADIENT (still) or PLAIN. */
    val backdrop: String = "AURORA",
    /** 0–100: how strongly the palette shows in the backdrop. */
    val backdropIntensity: Int = 60,
    /** Glass card opacity, 0–100. */
    val cardFrost: Int = 50,
    /** ui/theme DarkStyle name: GRAPHITE, OLED (true black), SLATE, WASH. */
    val darkStyle: String = "GRAPHITE",
    /** ui/theme CornerStyle name: ROUND, SOFT, SQUARE. */
    val cornerStyle: String = "ROUND",
    /** Interface size in percent (100 = comfortable; 90 compact; 85 dense). */
    val uiScale: Int = 100,
    /** ui/theme FontChoice name: INTER, SYSTEM, SERIF. */
    val fontFamily: String = "INTER",
    /** Long reading: SAME (the app font), SERIF, SANS, MONO. */
    val readingFont: String = "SAME",
    /** Long reading size in percent. */
    val readingSize: Int = 100,
    // signatures
    val sigConfirm: Boolean = true,
    // feel
    val haptics: Boolean = true,
    val reduceMotion: Boolean = false,
    // Home dashboard: card order and the cards you've hidden (see HomeLayout)
    val homeOrder: List<String> = HomeLayout.order(""),
    val homeHidden: Set<String> = emptySet(),
    // Sections: bottom tabs, side-menu order, hidden sections and your names for them (see NavLayout)
    val nav: NavLayout.Layout = NavLayout.parse(null, null, null, null),
    // Notes (Keep-style)
    val notesNewBottom: Boolean = true,
    val notesCheckedBottom: Boolean = true,
    val notesHomeCount: Int = 4,
    /** PINNED_RECENT (pinned first, then latest), PINNED (pinned only) or RECENT. */
    val notesHomeMode: String = "PINNED_RECENT",
    val notesHomeBar: Boolean = true,
) {
    /** Visible dashboard cards in order. */
    val homeCards: List<String> get() = homeOrder.filter { it !in homeHidden }
}

object Keys {
    const val ONBOARDED = "onboarded"
    const val ACTIVE_PROFILE = "active_profile"
    const val DEFAULT_PROFILE = "default_profile"
    const val USER_NAME = "user_name"
    const val JOB_TITLE = "job_title"
    const val PERSONAL_NAME = "personal_name"
    const val PROFESSIONAL_NAME = "professional_name"
    const val ORGANIZATION = "organization"
    const val THEME_MODE = "theme_mode"
    const val THEME_DARK_FROM = "theme_dark_from"
    const val THEME_DARK_TO = "theme_dark_to"
    const val DYNAMIC_COLOR = "dynamic_color"
    const val APP_LOCK = "app_lock"
    const val LOCK_PROFESSIONAL = "lock_professional"
    const val LOCK_TIMEOUT = "lock_timeout"
    const val WEEK_START = "week_start"
    const val WORK_START = "work_start"
    const val WORK_END = "work_end"
    const val DEFAULT_EVENT_MIN = "default_event_min"
    const val DEFAULT_EVENT_REMINDER = "default_event_reminder"
    const val SHOW_DEVICE_CALS = "show_device_cals"
    const val HIDDEN_DEVICE_CALS = "hidden_device_cals"
    const val SHOW_TASKS_IN_CAL = "show_tasks_in_cal"
    const val SHOW_CLASSES_IN_CAL = "show_classes_in_cal"
    const val SHOW_OTHER_PROFILE_CAL = "show_other_profile_cal"
    const val CALENDAR_VIEW = "calendar_view"
    const val AGENDA_NOTIFY = "agenda_notify"
    const val AGENDA_MINUTE = "agenda_minute"
    const val JOURNAL_REMINDER = "journal_reminder"
    const val JOURNAL_MINUTE = "journal_minute"
    const val CLASS_REMINDER = "class_reminder"
    const val TASK_REMINDER_MINUTE = "task_reminder_minute"
    const val REC_FORMAT = "rec_format"
    const val REC_RATE = "rec_rate"
    const val REC_CHANNELS = "rec_channels"
    const val REC_BITRATE = "rec_bitrate"
    const val REC_SOURCE = "rec_source"
    const val REC_NS = "rec_ns"
    const val REC_AGC = "rec_agc"
    const val REC_AEC = "rec_aec"
    const val REC_GAIN = "rec_gain"
    const val REC_TRANSCRIPT = "rec_transcript"
    const val CAM_GRID = "cam_grid"
    const val CAM_SHUTTER = "cam_shutter"
    const val CAM_ULTRA_HDR = "cam_ultra_hdr"
    const val CAM_MAX_RES = "cam_max_res"
    const val CAM_VIDEO_QUALITY = "cam_video_quality"
    const val CAM_STABILIZATION = "cam_stabilization"
    const val CAM_HDR_VIDEO = "cam_hdr_video"
    const val CAM_FPS = "cam_fps"
    const val CAM_ASPECT = "cam_aspect"
    const val CAM_GEOTAG = "cam_geotag"
    const val CAM_INFO_TAGS = "cam_info_tags"
    const val CAM_INFO_STAMP = "cam_info_stamp"
    const val CAM_FILTER = "cam_filter"
    const val CAM_VINTAGE_DATE = "cam_vintage_date"
    const val CAM_PANO_QUALITY = "cam_pano_quality"
    const val DICT_COMMANDS = "dict_commands"
    const val DICT_HANDS_FREE = "dict_hands_free"
    const val DICT_GEOTAG = "dict_geotag"
    const val DICT_VOCAB = "dict_vocab"
    const val DICT_SOURCE = "dict_source"
    const val DICT_NS = "dict_ns"
    const val DICT_AGC = "dict_agc"
    const val DICT_TIMESTAMPS = "dict_timestamps"
    const val DICT_ON_DEVICE = "dict_on_device"
    const val TARGET_CREDITS = "target_credits"
    const val POMO_WORK = "pomo_work"
    const val POMO_BREAK = "pomo_break"
    const val POMO_LONG = "pomo_long"
    const val STUDY_GOAL = "study_goal"
    const val TASK_SORT = "task_sort"
    const val SHOW_COMPLETED = "show_completed"
    const val DOC_SORT = "doc_sort"
    const val PAGE_SIZE = "page_size"
    const val AUTO_BACKUP = "auto_backup"
    const val LAST_BACKUP_DAY = "last_backup_day"
    const val ASST_NAME = "asst_name"
    const val ASST_PERSONA = "asst_persona"
    const val ASST_SPEAK = "asst_speak"
    const val ASST_VOICE_ENGINE = "asst_voice_engine"
    const val ASST_ELEVEN_VOICE = "asst_eleven_voice"
    const val ASST_ELEVEN_MODEL = "asst_eleven_model"
    const val ASST_ELEVEN_STABILITY = "asst_eleven_stability"
    const val ASST_ELEVEN_SIMILARITY = "asst_eleven_similarity"
    const val ASST_ELEVEN_STYLE = "asst_eleven_style"
    const val ASST_ELEVEN_BUDGET = "asst_eleven_budget"
    const val ASST_RATE = "asst_rate"
    const val ASST_PITCH = "asst_pitch"
    const val ASST_AUTO_LISTEN = "asst_auto_listen"
    const val ASST_CONFIRM = "asst_confirm"
    const val ASST_USE_NANO = "asst_use_nano"
    const val ASST_DESKTOP_AI = "asst_desktop_ai"
    const val ASST_DESKTOP_JOBS = "asst_desktop_jobs"
    const val ASST_CLOUD_AI = "asst_cloud_ai"
    const val ASST_GEMINI_MODEL = "asst_gemini_model"
    const val ASST_MODEL = "asst_model"
    const val WAKE_WORD = "wake_word"
    const val WAKE_KEYWORD = "wake_keyword"
    const val WAKE_SENSITIVITY = "wake_sensitivity"
    const val WEATHER_TASKS = "weather_tasks"
    const val WEATHER_SITE = "weather_site"
    const val ASST_NANO_TEMP = "asst_nano_temp"
    const val ASST_NANO_TOKENS = "asst_nano_tokens"
    const val ASST_OFFLINE_ONLY = "asst_offline_only"
    const val ASST_INDEX_DOCS = "asst_index_docs"
    const val ASST_INDEX_JOURNAL = "asst_index_journal"
    const val ASST_INDEX_TRANSCRIPTS = "asst_index_transcripts"
    const val ASST_INDEX_TASKS = "asst_index_tasks"
    const val ASST_INDEX_OPS = "asst_index_ops"
    const val VAULT_ENABLED = "vault_enabled"
    const val VAULT_FACILITY = "vault_facility"
    const val VAULT_TASKS = "vault_tasks"
    const val VAULT_NOTES = "vault_notes"
    const val VAULT_LEARNING = "vault_learning"
    const val VAULT_RECORDINGS = "vault_recordings"
    const val VAULT_JOURNAL = "vault_journal"
    const val ASST_HISTORY = "asst_history"
    const val ASST_GMAIL_MAX = "asst_gmail_max"
    const val ASST_DRIVE_FOLDER = "asst_drive_folder"
    const val ASST_WO_LIST = "asst_wo_list"
    const val ASST_BRIEF_ON_OPEN = "asst_brief_on_open"
    const val CAR_SPEAK = "car_speak"
    const val CAR_AUTO_LISTEN = "car_auto_listen"
    const val CAR_BRIEF_ON_START = "car_brief_on_start"
    const val LINK_ENABLED = "link_enabled"
    const val LINK_LAN = "link_lan"
    const val LINK_TAILNET = "link_tailnet"
    const val LINK_PORT = "link_port"
    const val CLOUD_SYNC = "cloud_sync"
    const val CLOUD_SYNC_MIN = "cloud_sync_min"
    const val GOOGLE_ACCOUNT = "google_account"
    const val WIDGET_PRIVACY = "widget_privacy"
    const val UPDATE_AUTO = "update_auto"
    const val UPDATE_LAST_CHECK = "update_last_check"
    const val UPDATE_SKIP = "update_skip"
    const val ACCENT_PERSONAL = "accent_personal"
    const val ACCENT_PROFESSIONAL = "accent_professional"
    const val SECONDARY_PERSONAL = "secondary_personal"
    const val SECONDARY_PROFESSIONAL = "secondary_professional"
    const val LIGHT_STYLE = "light_style"
    const val HIGH_CONTRAST = "high_contrast"
    const val VISUAL_STYLE = "visual_style"
    const val BACKDROP = "backdrop"
    const val BACKDROP_INTENSITY = "backdrop_intensity"
    const val CARD_FROST = "card_frost"
    const val DARK_STYLE = "dark_style"
    const val CORNER_STYLE = "corner_style"
    const val UI_SCALE = "ui_scale"
    const val FONT_FAMILY = "font_family"
    const val READING_FONT = "reading_font"
    const val READING_SIZE = "reading_size"
    const val SIG_CONFIRM = "sig_confirm"
    const val HAPTICS = "haptics"
    const val REDUCE_MOTION = "reduce_motion"
    const val NOTES_NEW_BOTTOM = "notes_new_bottom"
    const val NOTES_CHECKED_BOTTOM = "notes_checked_bottom"
    const val NOTES_HOME_COUNT = "notes_home_count"
    const val NOTES_HOME_MODE = "notes_home_mode"
    const val NOTES_HOME_BAR = "notes_home_bar"
}

class SettingsRepository(context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("blacklab_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Settings> = _state.asStateFlow()
    val current: Settings get() = _state.value

    fun update(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
        _state.value = read()
    }

    fun setProfile(profile: Profile) = update { putString(Keys.ACTIVE_PROFILE, profile.name) }

    fun profileName(profile: Profile): String = when (profile) {
        Profile.PERSONAL -> current.personalName.ifBlank { "Personal" }
        Profile.PROFESSIONAL -> current.professionalName.ifBlank { "Professional" }
    }

    private fun read(): Settings = with(prefs) {
        val d = Settings()
        Settings(
            onboarded = getBoolean(Keys.ONBOARDED, d.onboarded),
            activeProfile = Profile.from(getString(Keys.ACTIVE_PROFILE, null)),
            defaultProfile = Profile.from(getString(Keys.DEFAULT_PROFILE, null)),
            userName = getString(Keys.USER_NAME, d.userName) ?: "",
            jobTitle = getString(Keys.JOB_TITLE, d.jobTitle) ?: "",
            personalName = getString(Keys.PERSONAL_NAME, d.personalName) ?: d.personalName,
            professionalName = getString(Keys.PROFESSIONAL_NAME, d.professionalName) ?: d.professionalName,
            organization = getString(Keys.ORGANIZATION, d.organization) ?: "",
            themeMode = getString(Keys.THEME_MODE, d.themeMode) ?: d.themeMode,
            dynamicColor = getBoolean(Keys.DYNAMIC_COLOR, d.dynamicColor),
            themeDarkFrom = getInt(Keys.THEME_DARK_FROM, d.themeDarkFrom),
            themeDarkTo = getInt(Keys.THEME_DARK_TO, d.themeDarkTo),
            appLock = getBoolean(Keys.APP_LOCK, d.appLock),
            lockProfessional = getBoolean(Keys.LOCK_PROFESSIONAL, d.lockProfessional),
            lockTimeoutSec = getInt(Keys.LOCK_TIMEOUT, d.lockTimeoutSec),
            weekStart = getInt(Keys.WEEK_START, d.weekStart),
            workStartMinute = getInt(Keys.WORK_START, d.workStartMinute),
            workEndMinute = getInt(Keys.WORK_END, d.workEndMinute),
            defaultEventMinutes = getInt(Keys.DEFAULT_EVENT_MIN, d.defaultEventMinutes),
            defaultEventReminder = getInt(Keys.DEFAULT_EVENT_REMINDER, d.defaultEventReminder),
            showDeviceCalendars = getBoolean(Keys.SHOW_DEVICE_CALS, d.showDeviceCalendars),
            hiddenDeviceCalendars = getStringSet(Keys.HIDDEN_DEVICE_CALS, emptySet())?.toSet() ?: emptySet(),
            showTasksInCalendar = getBoolean(Keys.SHOW_TASKS_IN_CAL, d.showTasksInCalendar),
            showClassesInCalendar = getBoolean(Keys.SHOW_CLASSES_IN_CAL, d.showClassesInCalendar),
            showOtherProfileInCalendar = getBoolean(Keys.SHOW_OTHER_PROFILE_CAL, d.showOtherProfileInCalendar),
            calendarView = getString(Keys.CALENDAR_VIEW, d.calendarView) ?: d.calendarView,
            agendaNotify = getBoolean(Keys.AGENDA_NOTIFY, d.agendaNotify),
            agendaMinute = getInt(Keys.AGENDA_MINUTE, d.agendaMinute),
            journalReminder = getBoolean(Keys.JOURNAL_REMINDER, d.journalReminder),
            journalMinute = getInt(Keys.JOURNAL_MINUTE, d.journalMinute),
            classReminderMinutes = getInt(Keys.CLASS_REMINDER, d.classReminderMinutes),
            defaultTaskReminderMinute = getInt(Keys.TASK_REMINDER_MINUTE, d.defaultTaskReminderMinute),
            recFormat = getString(Keys.REC_FORMAT, d.recFormat) ?: d.recFormat,
            recSampleRate = getInt(Keys.REC_RATE, d.recSampleRate),
            recChannels = getInt(Keys.REC_CHANNELS, d.recChannels),
            recBitrate = getInt(Keys.REC_BITRATE, d.recBitrate),
            recSource = getString(Keys.REC_SOURCE, d.recSource) ?: d.recSource,
            recNoiseSuppress = getBoolean(Keys.REC_NS, d.recNoiseSuppress),
            recAgc = getBoolean(Keys.REC_AGC, d.recAgc),
            recEchoCancel = getBoolean(Keys.REC_AEC, d.recEchoCancel),
            recGainDb = getInt(Keys.REC_GAIN, d.recGainDb),
            recLiveTranscript = getBoolean(Keys.REC_TRANSCRIPT, d.recLiveTranscript),
            camGrid = getBoolean(Keys.CAM_GRID, d.camGrid),
            camShutterSound = getBoolean(Keys.CAM_SHUTTER, d.camShutterSound),
            camUltraHdr = getBoolean(Keys.CAM_ULTRA_HDR, d.camUltraHdr),
            camMaxResolution = getBoolean(Keys.CAM_MAX_RES, d.camMaxResolution),
            camVideoQuality = getString(Keys.CAM_VIDEO_QUALITY, d.camVideoQuality) ?: d.camVideoQuality,
            camStabilization = getBoolean(Keys.CAM_STABILIZATION, d.camStabilization),
            camHdrVideo = getBoolean(Keys.CAM_HDR_VIDEO, d.camHdrVideo),
            camVideoFps = getInt(Keys.CAM_FPS, d.camVideoFps),
            camAspect = getString(Keys.CAM_ASPECT, d.camAspect) ?: d.camAspect,
            camGeotag = getBoolean(Keys.CAM_GEOTAG, d.camGeotag),
            camInfoTags = getBoolean(Keys.CAM_INFO_TAGS, d.camInfoTags),
            camInfoStamp = getBoolean(Keys.CAM_INFO_STAMP, d.camInfoStamp),
            camFilter = getString(Keys.CAM_FILTER, d.camFilter) ?: d.camFilter,
            camVintageDate = getBoolean(Keys.CAM_VINTAGE_DATE, d.camVintageDate),
            camPanoQuality = getString(Keys.CAM_PANO_QUALITY, d.camPanoQuality) ?: d.camPanoQuality,
            dictVoiceCommands = getBoolean(Keys.DICT_COMMANDS, d.dictVoiceCommands),
            dictHandsFree = getBoolean(Keys.DICT_HANDS_FREE, d.dictHandsFree),
            dictGeotag = getBoolean(Keys.DICT_GEOTAG, d.dictGeotag),
            dictVocabulary = getString(Keys.DICT_VOCAB, d.dictVocabulary) ?: "",
            dictSource = getString(Keys.DICT_SOURCE, d.dictSource) ?: d.dictSource,
            dictNoiseSuppress = getBoolean(Keys.DICT_NS, d.dictNoiseSuppress),
            dictAgc = getBoolean(Keys.DICT_AGC, d.dictAgc),
            dictTimestamps = getBoolean(Keys.DICT_TIMESTAMPS, d.dictTimestamps),
            dictOnDevice = getBoolean(Keys.DICT_ON_DEVICE, d.dictOnDevice),
            targetCredits = getFloat(Keys.TARGET_CREDITS, d.targetCredits.toFloat()).toDouble(),
            pomodoroWork = getInt(Keys.POMO_WORK, d.pomodoroWork),
            pomodoroBreak = getInt(Keys.POMO_BREAK, d.pomodoroBreak),
            pomodoroLongBreak = getInt(Keys.POMO_LONG, d.pomodoroLongBreak),
            weeklyStudyGoalMin = getInt(Keys.STUDY_GOAL, d.weeklyStudyGoalMin),
            taskSort = getString(Keys.TASK_SORT, d.taskSort) ?: d.taskSort,
            showCompletedTasks = getBoolean(Keys.SHOW_COMPLETED, d.showCompletedTasks),
            docSort = getString(Keys.DOC_SORT, d.docSort) ?: d.docSort,
            defaultPageSize = getString(Keys.PAGE_SIZE, d.defaultPageSize) ?: d.defaultPageSize,
            autoBackup = getBoolean(Keys.AUTO_BACKUP, d.autoBackup),
            lastBackupDay = getLong(Keys.LAST_BACKUP_DAY, d.lastBackupDay),
            asstName = getString(Keys.ASST_NAME, d.asstName)?.ifBlank { null } ?: d.asstName,
            asstPersona = getString(Keys.ASST_PERSONA, d.asstPersona) ?: d.asstPersona,
            asstSpeak = getBoolean(Keys.ASST_SPEAK, d.asstSpeak),
            asstVoiceEngine = getString(Keys.ASST_VOICE_ENGINE, d.asstVoiceEngine) ?: d.asstVoiceEngine,
            asstElevenVoice = getString(Keys.ASST_ELEVEN_VOICE, d.asstElevenVoice)?.ifBlank { null } ?: d.asstElevenVoice,
            asstElevenModel = getString(Keys.ASST_ELEVEN_MODEL, d.asstElevenModel) ?: d.asstElevenModel,
            asstElevenStability = getInt(Keys.ASST_ELEVEN_STABILITY, d.asstElevenStability),
            asstElevenSimilarity = getInt(Keys.ASST_ELEVEN_SIMILARITY, d.asstElevenSimilarity),
            asstElevenStyle = getInt(Keys.ASST_ELEVEN_STYLE, d.asstElevenStyle),
            asstElevenBudget = getInt(Keys.ASST_ELEVEN_BUDGET, d.asstElevenBudget),
            asstSpeechRate = getInt(Keys.ASST_RATE, d.asstSpeechRate),
            asstPitch = getInt(Keys.ASST_PITCH, d.asstPitch),
            asstAutoListen = getBoolean(Keys.ASST_AUTO_LISTEN, d.asstAutoListen),
            asstConfirm = getBoolean(Keys.ASST_CONFIRM, d.asstConfirm),
            asstUseNano = getBoolean(Keys.ASST_USE_NANO, d.asstUseNano),
            asstDesktopAi = getBoolean(Keys.ASST_DESKTOP_AI, d.asstDesktopAi),
            asstDesktopJobs = getBoolean(Keys.ASST_DESKTOP_JOBS, d.asstDesktopJobs),
            asstCloudAi = getString(Keys.ASST_CLOUD_AI, d.asstCloudAi) ?: d.asstCloudAi,
            asstGeminiModel = getString(Keys.ASST_GEMINI_MODEL, d.asstGeminiModel) ?: d.asstGeminiModel,
            asstModel = getString(Keys.ASST_MODEL, d.asstModel) ?: d.asstModel,
            wakeWord = getBoolean(Keys.WAKE_WORD, d.wakeWord),
            wakeKeyword = getString(Keys.WAKE_KEYWORD, d.wakeKeyword) ?: d.wakeKeyword,
            wakeSensitivity = getInt(Keys.WAKE_SENSITIVITY, d.wakeSensitivity).coerceIn(10, 95),
            weatherTasks = getBoolean(Keys.WEATHER_TASKS, d.weatherTasks),
            weatherSite = getString(Keys.WEATHER_SITE, d.weatherSite) ?: "",
            asstNanoTemp = getInt(Keys.ASST_NANO_TEMP, d.asstNanoTemp),
            asstNanoTokens = getInt(Keys.ASST_NANO_TOKENS, d.asstNanoTokens),
            asstOfflineOnly = getBoolean(Keys.ASST_OFFLINE_ONLY, d.asstOfflineOnly),
            asstIndexDocs = getBoolean(Keys.ASST_INDEX_DOCS, d.asstIndexDocs),
            asstIndexJournal = getBoolean(Keys.ASST_INDEX_JOURNAL, d.asstIndexJournal),
            asstIndexTranscripts = getBoolean(Keys.ASST_INDEX_TRANSCRIPTS, d.asstIndexTranscripts),
            asstIndexTasks = getBoolean(Keys.ASST_INDEX_TASKS, d.asstIndexTasks),
            asstIndexOps = getBoolean(Keys.ASST_INDEX_OPS, d.asstIndexOps),
            vaultEnabled = getBoolean(Keys.VAULT_ENABLED, d.vaultEnabled),
            vaultFacility = getBoolean(Keys.VAULT_FACILITY, d.vaultFacility),
            vaultTasks = getBoolean(Keys.VAULT_TASKS, d.vaultTasks),
            vaultNotes = getBoolean(Keys.VAULT_NOTES, d.vaultNotes),
            vaultLearning = getBoolean(Keys.VAULT_LEARNING, d.vaultLearning),
            vaultRecordings = getBoolean(Keys.VAULT_RECORDINGS, d.vaultRecordings),
            vaultJournal = getBoolean(Keys.VAULT_JOURNAL, d.vaultJournal),
            asstHistory = getInt(Keys.ASST_HISTORY, d.asstHistory),
            asstGmailMax = getInt(Keys.ASST_GMAIL_MAX, d.asstGmailMax),
            asstDriveFolder = getString(Keys.ASST_DRIVE_FOLDER, d.asstDriveFolder) ?: d.asstDriveFolder,
            asstWorkOrderList = getString(Keys.ASST_WO_LIST, d.asstWorkOrderList) ?: d.asstWorkOrderList,
            asstBriefOnOpen = getBoolean(Keys.ASST_BRIEF_ON_OPEN, d.asstBriefOnOpen),
            carSpeak = getBoolean(Keys.CAR_SPEAK, d.carSpeak),
            carAutoListen = getBoolean(Keys.CAR_AUTO_LISTEN, d.carAutoListen),
            carBriefOnStart = getBoolean(Keys.CAR_BRIEF_ON_START, d.carBriefOnStart),
            linkEnabled = getBoolean(Keys.LINK_ENABLED, d.linkEnabled),
            linkLan = getBoolean(Keys.LINK_LAN, d.linkLan),
            linkTailnet = getBoolean(Keys.LINK_TAILNET, d.linkTailnet),
            linkPort = getInt(Keys.LINK_PORT, d.linkPort),
            cloudSync = getBoolean(Keys.CLOUD_SYNC, d.cloudSync),
            cloudSyncMinutes = getInt(Keys.CLOUD_SYNC_MIN, d.cloudSyncMinutes),
            googleAccount = getString(Keys.GOOGLE_ACCOUNT, d.googleAccount) ?: "",
            widgetPrivacy = getString(Keys.WIDGET_PRIVACY, d.widgetPrivacy) ?: d.widgetPrivacy,
            updateAuto = getBoolean(Keys.UPDATE_AUTO, d.updateAuto),
            updateLastCheck = getLong(Keys.UPDATE_LAST_CHECK, d.updateLastCheck),
            updateSkip = getString(Keys.UPDATE_SKIP, d.updateSkip) ?: "",
            accentPersonal = getString(Keys.ACCENT_PERSONAL, d.accentPersonal) ?: d.accentPersonal,
            accentProfessional = getString(Keys.ACCENT_PROFESSIONAL, d.accentProfessional) ?: d.accentProfessional,
            secondaryPersonal = getString(Keys.SECONDARY_PERSONAL, d.secondaryPersonal) ?: d.secondaryPersonal,
            secondaryProfessional = getString(Keys.SECONDARY_PROFESSIONAL, d.secondaryProfessional) ?: d.secondaryProfessional,
            lightStyle = getString(Keys.LIGHT_STYLE, d.lightStyle) ?: d.lightStyle,
            highContrast = getBoolean(Keys.HIGH_CONTRAST, d.highContrast),
            visualStyle = getString(Keys.VISUAL_STYLE, d.visualStyle) ?: d.visualStyle,
            backdrop = getString(Keys.BACKDROP, d.backdrop) ?: d.backdrop,
            backdropIntensity = getInt(Keys.BACKDROP_INTENSITY, d.backdropIntensity).coerceIn(0, 100),
            cardFrost = getInt(Keys.CARD_FROST, d.cardFrost).coerceIn(0, 100),
            darkStyle = getString(Keys.DARK_STYLE, d.darkStyle) ?: d.darkStyle,
            cornerStyle = getString(Keys.CORNER_STYLE, d.cornerStyle) ?: d.cornerStyle,
            uiScale = getInt(Keys.UI_SCALE, d.uiScale).coerceIn(80, 110),
            fontFamily = getString(Keys.FONT_FAMILY, d.fontFamily) ?: d.fontFamily,
            readingFont = getString(Keys.READING_FONT, d.readingFont) ?: d.readingFont,
            readingSize = getInt(Keys.READING_SIZE, d.readingSize).coerceIn(80, 160),
            sigConfirm = getBoolean(Keys.SIG_CONFIRM, d.sigConfirm),
            haptics = getBoolean(Keys.HAPTICS, d.haptics),
            reduceMotion = getBoolean(Keys.REDUCE_MOTION, d.reduceMotion),
            homeOrder = HomeLayout.order(getString(HomeLayout.ORDER_KEY, "")),
            homeHidden = HomeLayout.cards.map { it.id }.filter { !getBoolean(HomeLayout.showKey(it), true) }.toSet(),
            nav = NavLayout.parse(getString(NavLayout.TABS_KEY, null), getString(NavLayout.ORDER_KEY, null), getString(NavLayout.HIDDEN_KEY, null), getString(NavLayout.NAMES_KEY, null)),
            notesNewBottom = getBoolean(Keys.NOTES_NEW_BOTTOM, d.notesNewBottom),
            notesCheckedBottom = getBoolean(Keys.NOTES_CHECKED_BOTTOM, d.notesCheckedBottom),
            notesHomeCount = getInt(Keys.NOTES_HOME_COUNT, d.notesHomeCount).coerceIn(2, 12),
            notesHomeMode = getString(Keys.NOTES_HOME_MODE, d.notesHomeMode) ?: d.notesHomeMode,
            notesHomeBar = getBoolean(Keys.NOTES_HOME_BAR, d.notesHomeBar),
        )
    }
}
