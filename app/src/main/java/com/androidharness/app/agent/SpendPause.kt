package com.androidharness.app.agent

/** Recognises pause reasons written by the spending limits, so Resume can grant an override. */
internal object SpendPause {
    fun isSpendingPause(reason: String?): Boolean =
        reason != null && (reason.startsWith("Daily spending limit reached") || reason.startsWith("Chat spending limit reached"))
}
