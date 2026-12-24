package dev.appharbor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class PreferencesStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun settings(): AppSettings = AppSettings(
        includeSystem = preferences.getBoolean(KEY_INCLUDE_SYSTEM, true),
        includeDisabled = preferences.getBoolean(KEY_INCLUDE_DISABLED, true),
        sortByRecent = preferences.getBoolean(KEY_SORT_RECENT, false),
        themeMode = runCatching {
            ThemeMode.valueOf(preferences.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name) ?: "")
        }.getOrDefault(ThemeMode.SYSTEM),
        dynamicColor = preferences.getBoolean(KEY_DYNAMIC_COLOR, true)
    )

    fun saveSettings(settings: AppSettings) {
        preferences.edit()
            .putBoolean(KEY_INCLUDE_SYSTEM, settings.includeSystem)
            .putBoolean(KEY_INCLUDE_DISABLED, settings.includeDisabled)
            .putBoolean(KEY_SORT_RECENT, settings.sortByRecent)
            .putString(KEY_THEME_MODE, settings.themeMode.name)
            .putBoolean(KEY_DYNAMIC_COLOR, settings.dynamicColor)
            .apply()
    }

    fun savedLists(): List<SavedList> {
        val raw = preferences.getString(KEY_SAVED_LISTS, "[]")
        val array = runCatching { JSONArray(raw) }.getOrElse {
            // Keep the unreadable payload under a backup key instead of
            // letting the next save silently overwrite the only copy.
            if (!raw.isNullOrBlank() && raw != "[]" &&
                !preferences.contains(KEY_SAVED_LISTS_CORRUPT)
            ) {
                preferences.edit()
                    .putString(KEY_SAVED_LISTS_CORRUPT, raw)
                    .commit()
            }
            JSONArray()
        }
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val packages = item.optJSONArray("packages") ?: JSONArray()
                add(
                    SavedList(
                        name = item.optString("name", "List"),
                        packages = (0 until packages.length())
                            .map { packages.optString(it) }
                            .filter { it.isNotBlank() }
                    )
                )
            }
        }
    }

    data class InstallFeedback(
        val success: Boolean,
        val message: String,
        val timestamp: Long,
        val id: Long = timestamp
    )

    // Committed synchronously: install feedback must survive the process
    // being killed while Android's installer is in the foreground.
    fun saveInstallFeedback(feedback: InstallFeedback) {
        preferences.edit()
            .putBoolean(KEY_INSTALL_SUCCESS, feedback.success)
            .putString(KEY_INSTALL_MESSAGE, feedback.message)
            .putLong(KEY_INSTALL_TIMESTAMP, feedback.timestamp)
            .putLong(KEY_INSTALL_ID, feedback.id)
            .commit()
    }

    fun consumeInstallFeedback(expectedId: Long? = null): InstallFeedback? {
        val timestamp = preferences.getLong(KEY_INSTALL_TIMESTAMP, 0L)
        if (timestamp == 0L) return null
        val id = preferences.getLong(KEY_INSTALL_ID, timestamp)
        if (expectedId != null && expectedId != id) return null
        val feedback = InstallFeedback(
            success = preferences.getBoolean(KEY_INSTALL_SUCCESS, false),
            message = preferences.getString(KEY_INSTALL_MESSAGE, null)
                ?: "Install finished.",
            timestamp = timestamp,
            id = id
        )
        preferences.edit()
            .remove(KEY_INSTALL_SUCCESS)
            .remove(KEY_INSTALL_MESSAGE)
            .remove(KEY_INSTALL_TIMESTAMP)
            .remove(KEY_INSTALL_ID)
            .commit()
        val expired = System.currentTimeMillis() - timestamp >
            INSTALL_FEEDBACK_MAX_AGE_MS
        return if (expired) null else feedback
    }

    fun saveLists(lists: List<SavedList>) {
        val array = JSONArray()
        lists.forEach { list ->
            val packages = JSONArray()
            list.packages.forEach(packages::put)
            array.put(JSONObject().put("name", list.name).put("packages", packages))
        }
        // Committed synchronously: a saved list the user just created must
        // survive the process being killed right after.
        preferences.edit().putString(KEY_SAVED_LISTS, array.toString()).commit()
    }

    private companion object {
        const val PREFERENCES_NAME = "appharbor"
        const val KEY_INCLUDE_SYSTEM = "include_system"
        const val KEY_INCLUDE_DISABLED = "include_disabled"
        const val KEY_SORT_RECENT = "sort_recent"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_SAVED_LISTS = "saved_lists"
        const val KEY_SAVED_LISTS_CORRUPT = "saved_lists_corrupt_backup"
        const val KEY_INSTALL_SUCCESS = "install_feedback_success"
        const val KEY_INSTALL_MESSAGE = "install_feedback_message"
        const val KEY_INSTALL_TIMESTAMP = "install_feedback_timestamp"
        const val KEY_INSTALL_ID = "install_feedback_id"
        const val INSTALL_FEEDBACK_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    }
}
