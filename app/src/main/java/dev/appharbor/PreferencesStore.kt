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
        val array = runCatching {
            JSONArray(preferences.getString(KEY_SAVED_LISTS, "[]"))
        }.getOrDefault(JSONArray())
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

    fun saveLists(lists: List<SavedList>) {
        val array = JSONArray()
        lists.forEach { list ->
            val packages = JSONArray()
            list.packages.forEach(packages::put)
            array.put(JSONObject().put("name", list.name).put("packages", packages))
        }
        preferences.edit().putString(KEY_SAVED_LISTS, array.toString()).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "appharbor"
        const val KEY_INCLUDE_SYSTEM = "include_system"
        const val KEY_INCLUDE_DISABLED = "include_disabled"
        const val KEY_SORT_RECENT = "sort_recent"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_SAVED_LISTS = "saved_lists"
    }
}
