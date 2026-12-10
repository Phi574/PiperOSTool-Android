package com.piperostool

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class BrowserSavedTab(
    val id: Long,
    val title: String,
    val url: String,
    val history: List<String> = emptyList(),
    val historyIndex: Int = -1
)

data class BrowserHistoryEntry(
    val title: String,
    val url: String,
    val visitedAt: Long
)

data class BrowserUserAgent(
    val id: String,
    val label: String,
    val value: String?
)

data class BrowserLocation(val latitude: Double, val longitude: Double, val label: String)

enum class BrowserThemeMode(val preferenceValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromPreference(value: String?): BrowserThemeMode =
            entries.firstOrNull { it.preferenceValue == value } ?: SYSTEM
    }
}

data class BrowserSearchEngine(
    val id: String,
    val label: String,
    val queryUrl: String
) {
    fun searchUrl(encodedQuery: String): String = queryUrl.replace("%s", encodedQuery)
}

class BrowserSessionStore(context: Context) {
    private val preferences =
        AccountDataScope.preferences(context, PREFERENCES_NAME)

    fun saveTabs(tabs: List<BrowserSavedTab>, activeTabId: Long) {
        val json = JSONArray()
        tabs.forEach { tab ->
            json.put(
                    JSONObject()
                        .put("id", tab.id)
                        .put("title", tab.title)
                        .put("url", tab.url)
                        .put("history", JSONArray(tab.history))
                        .put("historyIndex", tab.historyIndex)
            )
        }
        preferences.edit()
            .putString(KEY_TABS, json.toString())
            .putLong(KEY_ACTIVE_TAB, activeTabId)
            .putLong(KEY_SYNC_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    fun loadTabs(): List<BrowserSavedTab> {
        val source = preferences.getString(KEY_TABS, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(source)
            buildList {
                for (index in 0 until json.length()) {
                    val item = json.getJSONObject(index)
                    add(
                        BrowserSavedTab(
                            id = item.optLong("id", System.nanoTime()),
                            title = item.optString("title", DEFAULT_TAB_TITLE),
                            url = item.optString("url", HOME_URL),
                            history = item.optJSONArray("history")?.let { history ->
                                buildList {
                                    for (historyIndex in 0 until history.length()) {
                                        history.optString(historyIndex).takeIf(::isBrowserUrl)?.let(::add)
                                    }
                                }.takeLast(MAX_TAB_HISTORY)
                            }.orEmpty(),
                            historyIndex = item.optInt("historyIndex", -1)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun loadActiveTabId(): Long = preferences.getLong(KEY_ACTIVE_TAB, -1L)

    fun addHistory(title: String, url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return

        val entries = loadHistory().toMutableList()
        entries.removeAll { it.url == url }
        entries.add(
            0,
            BrowserHistoryEntry(
                title = title.ifBlank { url },
                url = url,
                visitedAt = System.currentTimeMillis()
            )
        )
        saveHistory(entries.take(MAX_HISTORY_ITEMS))
    }

    fun loadHistory(): List<BrowserHistoryEntry> {
        val source = preferences.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(source)
            buildList {
                for (index in 0 until json.length()) {
                    val item = json.getJSONObject(index)
                    add(
                        BrowserHistoryEntry(
                            title = item.optString("title"),
                            url = item.optString("url"),
                            visitedAt = item.optLong("visitedAt")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun clearHistory() {
        preferences.edit().remove(KEY_HISTORY).apply()
    }

    fun cloudUpdatedAt(): Long = preferences.getLong(KEY_SYNC_UPDATED_AT, 0L)

    fun cloudSnapshot(originDevice: String): Map<String, Any> = mapOf(
        "schema" to 1,
        "originDevice" to originDevice,
        "updatedAt" to cloudUpdatedAt(),
        "activeTabId" to loadActiveTabId(),
        "tabs" to JSONArray().apply {
            loadTabs().take(MAX_CLOUD_TABS).forEach { tab ->
                put(JSONObject().put("id", tab.id).put("title", tab.title.take(300)).put("url", tab.url)
                    .put("history", JSONArray(tab.history.takeLast(MAX_TAB_HISTORY)))
                    .put("historyIndex", tab.historyIndex))
            }
        }.toString(),
        "history" to JSONArray().apply {
            loadHistory().take(MAX_HISTORY_ITEMS).forEach { item ->
                put(JSONObject().put("title", item.title.take(300)).put("url", item.url).put("visitedAt", item.visitedAt))
            }
        }.toString(),
        "desktopMode" to isDesktopMode(),
        "userAgent" to selectedUserAgentId(),
        "theme" to browserThemeMode().preferenceValue,
        "searchEngine" to selectedSearchEngine().id
    )

    fun applyCloudSnapshot(data: Map<String, Any>): Boolean {
        if ((data["schema"] as? Number)?.toInt() != 1) return false
        val remoteUpdatedAt = (data["updatedAt"] as? Number)?.toLong() ?: return false
        val tabs = runCatching {
            val array = JSONArray(data["tabs"] as? String ?: "[]")
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val url = item.optString("url")
                    if (url != HOME_URL && !isBrowserUrl(url)) continue
                    val history = item.optJSONArray("history")?.let { historyJson ->
                        buildList { for (i in 0 until historyJson.length()) historyJson.optString(i).takeIf(::isBrowserUrl)?.let(::add) }
                    }.orEmpty().takeLast(MAX_TAB_HISTORY)
                    add(BrowserSavedTab(item.optLong("id", System.nanoTime()), item.optString("title", DEFAULT_TAB_TITLE).take(300), url, history, item.optInt("historyIndex", -1)))
                    if (size >= MAX_CLOUD_TABS) break
                }
            }
        }.getOrNull() ?: return false
        val active = (data["activeTabId"] as? Number)?.toLong() ?: tabs.firstOrNull()?.id ?: -1L
        val history = runCatching {
            val array = JSONArray(data["history"] as? String ?: "[]")
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val url = item.optString("url")
                    if (isBrowserUrl(url)) add(BrowserHistoryEntry(item.optString("title").take(300), url, item.optLong("visitedAt")))
                    if (size >= MAX_HISTORY_ITEMS) break
                }
            }
        }.getOrNull() ?: return false
        saveTabs(tabs, active)
        saveHistory(history)
        setDesktopMode(data["desktopMode"] as? Boolean ?: false)
        setSelectedUserAgent(data["userAgent"] as? String ?: USER_AGENT_DEFAULT)
        setBrowserThemeMode(BrowserThemeMode.fromPreference(data["theme"] as? String))
        setSelectedSearchEngine(data["searchEngine"] as? String ?: "google")
        preferences.edit().putLong(KEY_SYNC_UPDATED_AT, remoteUpdatedAt).apply()
        return true
    }

    fun isDesktopMode(): Boolean =
        preferences.getBoolean(KEY_DESKTOP_MODE, false)

    fun setDesktopMode(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_DESKTOP_MODE, enabled).apply()
    }

    fun selectedUserAgentId(): String =
        preferences.getString(KEY_USER_AGENT, USER_AGENT_DEFAULT) ?: USER_AGENT_DEFAULT

    fun setSelectedUserAgent(id: String) {
        preferences.edit().putString(KEY_USER_AGENT, id).apply()
    }

    fun customUserAgent(): BrowserUserAgent? {
        val value = preferences.getString(KEY_CUSTOM_USER_AGENT, null) ?: return null
        return BrowserUserAgent("custom", preferences.getString(KEY_CUSTOM_LABEL, "Tùy chỉnh") ?: "Tùy chỉnh", value)
    }

    fun customUserAgentSignature(): String? = preferences.getString(KEY_CUSTOM_SIGNATURE, null)
    fun customUserAgentRow(): Int = preferences.getInt(KEY_CUSTOM_ROW, -1)
    fun customUserAgentChoices(): String? = preferences.getString(KEY_CUSTOM_CHOICES, null)

    fun setCustomUserAgent(label: String, value: String, signature: String, row: Int, choices: String) {
        preferences.edit().putString(KEY_CUSTOM_LABEL, label).putString(KEY_CUSTOM_USER_AGENT, value)
            .putString(KEY_CUSTOM_SIGNATURE, signature).putInt(KEY_CUSTOM_ROW, row)
            .putString(KEY_CUSTOM_CHOICES, choices).putString(KEY_USER_AGENT, "custom").commit()
    }

    fun clearCustomUserAgent() {
        preferences.edit().remove(KEY_CUSTOM_LABEL).remove(KEY_CUSTOM_USER_AGENT)
            .remove(KEY_CUSTOM_SIGNATURE).remove(KEY_CUSTOM_ROW).remove(KEY_CUSTOM_CHOICES)
            .putString(KEY_USER_AGENT, USER_AGENT_DEFAULT).commit()
    }

    fun browserLocation(): BrowserLocation? {
        val raw = preferences.getString(KEY_BROWSER_LOCATION, null) ?: return null
        return runCatching {
            val data = JSONObject(raw)
            BrowserLocation(data.getDouble("lat"), data.getDouble("lon"), data.optString("label"))
        }.getOrNull()
    }

    fun setBrowserLocation(location: BrowserLocation) {
        val data = JSONObject().put("lat", location.latitude).put("lon", location.longitude)
            .put("label", location.label)
        preferences.edit().putString(KEY_BROWSER_LOCATION, data.toString()).commit()
    }

    fun clearBrowserLocation() {
        preferences.edit().remove(KEY_BROWSER_LOCATION).commit()
    }

    fun browserThemeMode(): BrowserThemeMode = BrowserThemeMode.fromPreference(
        preferences.getString(KEY_BROWSER_THEME, BrowserThemeMode.SYSTEM.preferenceValue)
    )

    fun setBrowserThemeMode(mode: BrowserThemeMode) {
        preferences.edit().putString(KEY_BROWSER_THEME, mode.preferenceValue).apply()
    }

    fun selectedSearchEngine(): BrowserSearchEngine {
        val selectedId = preferences.getString(KEY_SEARCH_ENGINE, SEARCH_ENGINE_GOOGLE)
        return searchEngines().firstOrNull { it.id == selectedId } ?: searchEngines().first()
    }

    fun setSelectedSearchEngine(id: String) {
        val safeId = searchEngines().firstOrNull { it.id == id }?.id ?: SEARCH_ENGINE_GOOGLE
        preferences.edit().putString(KEY_SEARCH_ENGINE, safeId).apply()
    }

    private fun saveHistory(entries: List<BrowserHistoryEntry>) {
        val json = JSONArray()
        entries.forEach { entry ->
            json.put(
                JSONObject()
                    .put("title", entry.title)
                    .put("url", entry.url)
                    .put("visitedAt", entry.visitedAt)
            )
        }
        preferences.edit().putString(KEY_HISTORY, json.toString()).apply()
    }

    companion object {
        const val HOME_URL = "piperos://home"
        const val DEFAULT_TAB_TITLE = "Tab mới"
        const val USER_AGENT_DEFAULT = "default"

        private const val PREFERENCES_NAME = "PiperBrowserSession"
        private const val KEY_TABS = "tabs"
        private const val KEY_ACTIVE_TAB = "active_tab"
        private const val KEY_HISTORY = "history"
        private const val KEY_DESKTOP_MODE = "desktop_mode"
        private const val KEY_USER_AGENT = "user_agent"
        private const val KEY_CUSTOM_USER_AGENT = "custom_user_agent"
        private const val KEY_CUSTOM_LABEL = "custom_label"
        private const val KEY_CUSTOM_SIGNATURE = "custom_signature"
        private const val KEY_CUSTOM_ROW = "custom_row"
        private const val KEY_CUSTOM_CHOICES = "custom_choices"
        private const val KEY_BROWSER_LOCATION = "browser_location"
        private const val KEY_BROWSER_THEME = "browser_theme"
        private const val KEY_SEARCH_ENGINE = "search_engine"
        private const val KEY_SYNC_UPDATED_AT = "cloud_updated_at"
        private const val MAX_HISTORY_ITEMS = 250
        private const val MAX_TAB_HISTORY = 50
        private const val MAX_CLOUD_TABS = 40
        private const val SEARCH_ENGINE_GOOGLE = "google"

        private fun isBrowserUrl(value: String): Boolean =
            value.startsWith("https://", ignoreCase = true) || value.startsWith("http://", ignoreCase = true)

        fun searchEngines(): List<BrowserSearchEngine> = listOf(
            BrowserSearchEngine(SEARCH_ENGINE_GOOGLE, "Google", "https://www.google.com/search?q=%s"),
            BrowserSearchEngine("bing", "Microsoft Bing", "https://www.bing.com/search?q=%s"),
            BrowserSearchEngine("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
            BrowserSearchEngine("brave", "Brave Search", "https://search.brave.com/search?q=%s"),
            BrowserSearchEngine("yahoo", "Yahoo", "https://search.yahoo.com/search?p=%s"),
            BrowserSearchEngine("ecosia", "Ecosia", "https://www.ecosia.org/search?q=%s"),
            BrowserSearchEngine("startpage", "Startpage", "https://www.startpage.com/sp/search?query=%s"),
            BrowserSearchEngine("qwant", "Qwant", "https://www.qwant.com/?q=%s"),
            BrowserSearchEngine("yandex", "Yandex", "https://yandex.com/search/?text=%s"),
            BrowserSearchEngine("baidu", "Baidu", "https://www.baidu.com/s?wd=%s")
        )

        fun userAgents(): List<BrowserUserAgent> = listOf(
            BrowserUserAgent(USER_AGENT_DEFAULT, "Mặc định của thiết bị", null),
            BrowserUserAgent(
                "android",
                "Android Chrome",
                "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"
            ),
            BrowserUserAgent(
                "iphone",
                "iPhone Safari",
                "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) " +
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 " +
                    "Mobile/15E148 Safari/604.1"
            ),
            BrowserUserAgent(
                "ipad",
                "iPad Safari",
                "Mozilla/5.0 (iPad; CPU OS 18_5 like Mac OS X) " +
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 " +
                    "Mobile/15E148 Safari/604.1"
            ),
            BrowserUserAgent(
                "mac",
                "macOS Safari",
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) " +
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Safari/605.1.15"
            ),
            BrowserUserAgent(
                "windows",
                "Windows Chrome",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"
            )
        )
    }
}
