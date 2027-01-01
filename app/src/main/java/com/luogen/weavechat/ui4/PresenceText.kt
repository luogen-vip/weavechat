package com.luogen.weavechat.ui4

/** 在线状态统一文案，会话、成员列表、资料页共用，避免一处显示“离开”另一处显示“away”。 */
object PresenceText {
    fun state(p: String): String = when (p) {
        "online" -> "在线"
        "away" -> "离开"
        "busy", "dnd" -> "忙碌"
        "offline" -> "离线"
        "invisible" -> "不公开"
        else -> ""
    }

    fun full(p: String, status: String): String {
        val st = state(p)
        val text = status.trim()
        return when {
            st.isEmpty() && text.isEmpty() -> ""
            st.isEmpty() -> text
            text.isEmpty() -> st
            else -> "$st · $text"
        }
    }

    fun color(p: String): Int = when (p) {
        "online" -> Theme.ACCENT
        "away" -> 0xFFC98A00.toInt()
        "busy", "dnd" -> Theme.DANGER
        else -> Theme.SUB
    }
}
