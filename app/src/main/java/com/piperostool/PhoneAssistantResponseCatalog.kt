package com.piperostool

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

internal object PhoneAssistantResponseCatalog {
    @Volatile private var cached: JSONObject? = null

    fun missedCall(
        context: Context,
        caller: String,
        eventAt: Long,
        count: Int,
        unknownNumber: Boolean,
        followUp: Boolean,
        minutes: Int
    ): String? {
        val data = load(context)?.optJSONObject("missed_call") ?: return null
        val profile = PhoneAssistantStore.profile(context)
        val time = PhoneAssistantStore.formattedEventTime(context, eventAt)
        val hour = Calendar.getInstance().apply { timeInMillis = eventAt }.get(Calendar.HOUR_OF_DAY)

        val candidates = when {
            followUp -> {
                val reminder = data.optJSONObject("smart_reminder")
                val tone = if (profile.gender == "female" || profile.age in 1..17) "gentle" else "funny"
                listOfNotNull(
                    strings(data.optJSONObject("friendly_humor"), "followup_reminder"),
                    strings(reminder, tone)
                ).flatten()
            }
            count > 1 -> strings(data.optJSONObject("friendly_humor"), "multiple_urgent")
            unknownNumber -> strings(data.optJSONObject("friendly_humor"), "unknown_number")
            hour in 6..10 -> strings(data.optJSONObject("time_aware"), "morning")
            hour in 11..13 -> strings(data.optJSONObject("time_aware"), "noon")
            hour >= 22 || hour <= 3 -> strings(data.optJSONObject("time_aware"), "night")
            profile.age >= 50 -> strings(data, "professional_work")
            profile.gender == "female" || profile.gender == "other" || profile.age in 1..17 -> strings(data, "family_warm")
            else -> strings(data.optJSONObject("friendly_humor"), "normal")
        }
        if (candidates.isEmpty()) return null
        val template = candidates.random()
        var result = template
            .replace("{caller}", caller)
            .replace("{time}", time)
            .replace("{count}", count.toString())
            .replace("{minutes}", minutes.coerceAtLeast(0).toString())
        val name = profile.firstName
        if (name.isNotBlank()) {
            val prefix = if (profile.gender == "male" && profile.age in 18..49) "Ê $name, " else "$name ơi, "
            result = prefix + result.replaceFirstChar { it.lowercase() }
        }
        return result.toTtsFriendlyText()
    }

    private fun load(context: Context): JSONObject? {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: runCatching {
                JSONObject(context.assets.open("responses.json").bufferedReader().use { it.readText() })
            }.getOrNull()?.also { cached = it }
        }
    }

    private fun strings(parent: JSONObject?, key: String): List<String> {
        val value = parent?.opt(key) ?: return emptyList()
        if (value !is JSONArray) return emptyList()
        return (0 until value.length()).mapNotNull { index -> value.optString(index).takeIf(String::isNotBlank) }
    }
}

internal fun String.toTtsFriendlyText(): String {
    val replacements = listOf(
        "\\bngta\\b" to "người ta",
        "\\bsđt\\b" to "số điện thoại",
        "\\bbjo\\b" to "bây giờ",
        "\\bktra\\b" to "kiểm tra",
        "\\b30s\\b" to "30 giây",
        "\\b15p\\b" to "15 phút",
        "\\b30p\\b" to "30 phút",
        "\\bko\\b" to "không",
        "\\bk\\b" to "không",
        "\\bđc\\b" to "được",
        "\\bdc\\b" to "được",
        "\\br\\b" to "rồi",
        "\\bj\\b" to "gì",
        "\\bng\\b" to "người",
        "\\bđt\\b" to "điện thoại",
        "\\bh\\b" to "giờ",
        "\\bb\\b" to "bạn"
    )
    var result = this
    replacements.forEach { (pattern, replacement) ->
        result = result.replace(Regex(pattern, RegexOption.IGNORE_CASE), replacement)
    }
    return result
}
