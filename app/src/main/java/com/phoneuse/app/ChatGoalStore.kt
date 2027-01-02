package com.phoneuse.app

import android.content.Context

/** A per-chat goal prompt. The draft key supports enabling Goal Mode before a new chat has an id. */
data class ChatGoal(val enabled: Boolean = false, val text: String = "")

object ChatGoalStore {
    private const val PREFS = "chat_goals"
    private const val DRAFT = "draft"

    fun load(context: Context, conversationId: Long?): ChatGoal {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = conversationId?.toString() ?: DRAFT
        return ChatGoal(p.getBoolean("$key.enabled", false), p.getString("$key.goal", "").orEmpty())
    }

    fun save(context: Context, conversationId: Long?, goal: ChatGoal) {
        val key = conversationId?.toString() ?: DRAFT
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("$key.enabled", goal.enabled)
            .putString("$key.goal", goal.text.take(MAX_GOAL_CHARS))
            .apply()
    }

    fun promoteDraft(context: Context, conversationId: Long) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean("$DRAFT.enabled", false)) return
        val goal = p.getString("$DRAFT.goal", "").orEmpty()
        p.edit()
            .putBoolean("$conversationId.enabled", true)
            .putString("$conversationId.goal", goal)
            .remove("$DRAFT.enabled")
            .remove("$DRAFT.goal")
            .apply()
    }

    const val MAX_GOAL_CHARS = 2_000
}
