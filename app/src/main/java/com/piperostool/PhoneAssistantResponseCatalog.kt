package com.piperostool

import android.content.Context
import android.app.Notification
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

internal object PhoneAssistantResponseCatalog {
    @Volatile private var cached: JSONObject? = null

    fun appNotificationReminder(
        context: Context,
        packageName: String,
        appLabel: String,
        notificationCategory: String,
        sender: String,
        content: String,
        eventAt: Long,
        advanced: Boolean,
        followUp: Boolean
    ): Pair<String, String> {
        val kind = notificationKind(packageName, notificationCategory)
        val root = load(context)?.optJSONObject("app_notification")
        val locales = context.resources.configuration.locales
        val appLocale = if (locales.isEmpty) Locale.getDefault() else locales[0]
        val language = if (appLocale.language.startsWith("en", ignoreCase = true)) "en" else "vi"
        val templateSet = root?.optJSONObject(language)?.optJSONObject(kind)
            ?: root?.optJSONObject("vi")?.optJSONObject(kind)
        val titleRes = when (kind) {
            "message" -> R.string.phone_assistant_notification_message_title
            "social" -> R.string.phone_assistant_notification_social_title
            "email" -> R.string.phone_assistant_notification_email_title
            else -> R.string.phone_assistant_notification_generic_title
        }
        val titleTemplate = templateSet?.optString("title")?.takeIf(String::isNotBlank)
            ?: context.getString(titleRes, appLabel)
        val cleanSender = sender.trim().takeIf {
            it.isNotBlank() && !it.equals(appLabel, ignoreCase = true) && !it.equals(packageName, ignoreCase = true)
        } ?: context.getString(R.string.phone_assistant_notification_unknown_sender)
        val cleanContent = content.trim().take(260)
        val bucket = when {
            !advanced -> "basic"
            followUp && cleanContent.isNotBlank() -> "follow_up_with_content"
            followUp -> "follow_up_without_content"
            cleanContent.isNotBlank() -> "with_content"
            else -> "without_content"
        }
        val period = PhoneAssistantStore.periodOfDay(context, eventAt)
        val time = PhoneAssistantStore.formattedEventTime(context, eventAt)
        val profile = PhoneAssistantStore.profile(context)
        fun String.expand(): String = replace("{app}", appLabel)
            .replace("{event_type}", context.getString(notificationTypeLabel(kind)))
            .replace("{sender}", cleanSender)
            .replace("{summary}", cleanContent)
            .replace("{content}", cleanContent)
            .replace("{time}", time)
            .replace("{period}", period)
            .replace("{name}", profile.firstName.ifBlank { context.getString(R.string.phone_assistant_you) })
            .replace("{full_name}", profile.fullName.ifBlank { context.getString(R.string.phone_assistant_you) })
            .replace("{gender}", PhoneAssistantStore.genderLabel(context, profile.gender))
            .replace("{age}", profile.age.takeIf { it > 0 }?.toString().orEmpty())
            .trim()

        val template = strings(templateSet, bucket).randomOrNull()
        val fallbackBody = when {
            !advanced -> context.getString(
                R.string.phone_assistant_notification_basic_body,
                appLabel,
                context.getString(notificationTypeLabel(kind))
            )
            followUp -> context.getString(
                R.string.phone_assistant_notification_follow_up_body,
                context.getString(notificationTypeLabel(kind)),
                cleanSender
            )
            cleanContent.isNotBlank() -> context.getString(
                R.string.phone_assistant_notification_context_body,
                period,
                time,
                cleanSender,
                appLabel,
                cleanContent
            )
            else -> context.getString(R.string.phone_assistant_notification_no_preview_body, period, time, appLabel)
        }
        val body = template?.expand()?.takeIf(String::isNotBlank) ?: fallbackBody
        return titleTemplate.expand() to body.toTtsFriendlyText()
    }

    fun notificationTypeLabel(kind: String): Int = when (kind) {
        "message" -> R.string.phone_assistant_event_type_message
        "social" -> R.string.phone_assistant_event_type_social
        "email" -> R.string.phone_assistant_event_type_email
        else -> R.string.phone_assistant_event_type_notification
    }

    fun notificationKind(packageName: String, notificationCategory: String): String {
        val packageId = packageName.lowercase(Locale.ROOT)
        val category = notificationCategory.lowercase(Locale.ROOT)
        if (category == Notification.CATEGORY_EMAIL || packageId.contains("gmail") || packageId == "com.google.android.gm" ||
            packageId.contains("outlook") || packageId.contains("proton") || packageId.contains("mail") || packageId.contains("yahoo.mail")
        ) return "email"
        if (category == Notification.CATEGORY_MESSAGE || packageId in MESSAGING_PACKAGES ||
            listOf("messenger", "zalo", "whatsapp", "telegram", "signal", "viber", "wechat", "line", "discord", "slack")
                .any { token -> packageId.contains(token) }
        ) return "message"
        if (category == "social" || packageId in SOCIAL_PACKAGES ||
            listOf("instagram", "tiktok", "twitter", "facebook", "snapchat", "pinterest")
                .any { token -> packageId.contains(token) }
        ) return "social"
        return "generic"
    }

    fun notificationKindLabel(context: Context, packageName: String, notificationCategory: String): String =
        context.getString(notificationTypeLabel(notificationKind(packageName, notificationCategory)))

    private val MESSAGING_PACKAGES = setOf(
        "com.facebook.orca",
        "com.zing.zalo",
        "com.whatsapp",
        "org.telegram.messenger",
        "org.thoughtcrime.securesms",
        "com.viber.voip",
        "com.tencent.mm",
        "jp.naver.line.android",
        "com.discord",
        "com.google.android.apps.messaging"
    )

    private val SOCIAL_PACKAGES = setOf(
        "com.facebook.katana",
        "com.instagram.android",
        "com.zhiliaoapp.musically",
        "com.twitter.android",
        "com.snapchat.android",
        "com.pinterest"
    )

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
