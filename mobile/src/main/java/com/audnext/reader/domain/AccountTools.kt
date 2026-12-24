package com.audnext.reader.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class Listening(
    val totals: ListeningRow,
    val previous: ListeningRow,
    val series: List<ListeningRow>,
    val top: List<ListeningRow>,
    val startDate: String? = null,
    val days: Int? = null,
    val timeZone: String? = null,
)

@Serializable
data class ListeningRow(
    val listenedMs: Long,
    val label: String = "",
    val title: String = "",
    val books: Int = 0,
    val itemId: String? = null,
)

@Serializable
data class Feedback(
    val feedbackId: String,
    val message: String,
    val status: String,
    val createdAt: String,
    val reply: String? = null,
    val category: String = "general",
    val revision: Long? = null,
    val itemId: String? = null,
)

@Serializable data class Claim(val task: String, val day: String, val geetest: JsonObject? = null)

@Serializable data class Redeem(val days: Int, val maxPoints: Long)

@Serializable
data class RewardProgress(
    val day: String,
    val checkedIn: Boolean,
    val streak: Int,
    val listenedMs: Long,
    val listeningClaimed: Boolean,
)

@Serializable
data class Rewards(
    val checkinPoints: Int,
    val listenMinutes: Int,
    val listenPoints: Int,
    val weekDiscount: Int,
    val monthDiscount: Int,
    val yearDiscount: Int,
)

@Serializable
data class Wallet(
    val enabled: Boolean,
    val pointsPerDay: Long,
    val balance: Long,
    val membershipStatus: String,
    val membershipExpiresAt: String? = null,
    val rewards: Rewards,
    val progress: RewardProgress? = null,
) {
    fun cost(days: Int): Long {
        val discount =
            when (days) {
                7 -> rewards.weekDiscount
                30 -> rewards.monthDiscount
                365 -> rewards.yearDiscount
                else -> 0
            }
        return (pointsPerDay * days * (100 - discount) + 99) / 100
    }
}

@Serializable
data class EmailStatus(
    val email: String? = null,
    val pendingEmail: String? = null,
    val enabled: Boolean,
    val deliveryAvailable: Boolean,
)

@Serializable data class SecurityEvent(val eventId: Long, val action: String, val occurredAt: String)

@Serializable
data class Notice(
    val notificationId: String,
    val feedbackId: String? = null,
    val status: String? = null,
    val createdAt: String,
    val readAt: String? = null,
    val kind: String? = null,
    val title: String? = null,
) {
    val isMessage
        get() = kind == "message"

    val label: String
        get() =
            when {
                isMessage -> title?.takeIf(String::isNotBlank) ?: "站内消息"
                status == "resolved" -> "反馈已解决"
                status == "working" -> "管理员正在处理你的反馈"
                else -> "反馈有新进展"
            }
}

@Serializable
data class SiteMessage(
    val messageId: String,
    val title: String,
    val body: String,
    val createdAt: String,
)

@Serializable data class NotificationList(val unread: Int, val items: List<Notice>)

@Serializable
data class TelegramAccount(
    val revision: Long,
    val subscribed: Boolean,
    val username: String? = null,
    val registeredAt: String,
    val schedule: ReminderSchedule? = null,
)

@Serializable data class ReminderSchedule(val leadDays: Int, val hour: Int, val endHour: Int)

@Serializable data class ReminderSetting(val revision: Long, val subscribed: Boolean)
