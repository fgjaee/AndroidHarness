package com.androidharness.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Daily and per-chat spending limits. Costs here are the app's estimates from
 * provider-reported token counts and catalog prices, never a provider invoice;
 * the UI labels them as estimates.
 */
object SpendingLimits {

    fun parseDollars(raw: String?): Double = raw?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: 0.0

    fun formatDollars(value: Double): String = if (!value.isFinite() || value <= 0) "0" else "%.4f".format(java.util.Locale.ROOT, value)

    /** 0 (Automatic) or at least the smallest usable window. */
    fun cleanBudget(tokens: Int): Int = when {
        tokens <= 0 -> 0
        else -> tokens.coerceIn(com.androidharness.app.agent.ExecutionProfiles.MIN_CONTEXT_BUDGET, 2_000_000)
    }

    sealed interface Verdict {
        data object Ok : Verdict
        data class Warn(val message: String) : Verdict
        data class Stop(val message: String) : Verdict
    }

    /**
     * Compares spend against the limits. [override] is the user's explicit
     * permission for this task to continue past them; it never comes from the model.
     */
    fun check(daySpent: Double, chatSpent: Double, settings: AppSettings, override: Boolean): Verdict {
        if (override) return Verdict.Ok
        val warnAt = settings.spendWarnPercent.coerceIn(1, 100) / 100.0
        fun money(v: Double) = "$" + "%.2f".format(java.util.Locale.ROOT, v)
        if (settings.dailySpendLimit > 0 && daySpent >= settings.dailySpendLimit)
            return Verdict.Stop("Daily spending limit reached (${money(daySpent)} of ${money(settings.dailySpendLimit)}, estimated). Resume to continue with your permission, or raise the limit in Settings.")
        if (settings.sessionSpendLimit > 0 && chatSpent >= settings.sessionSpendLimit)
            return Verdict.Stop("Chat spending limit reached (${money(chatSpent)} of ${money(settings.sessionSpendLimit)}, estimated). Resume to continue with your permission, or raise the limit in Settings.")
        if (settings.dailySpendLimit > 0 && daySpent >= settings.dailySpendLimit * warnAt)
            return Verdict.Warn("Estimated spend today is ${money(daySpent)} of the ${money(settings.dailySpendLimit)} daily limit.")
        if (settings.sessionSpendLimit > 0 && chatSpent >= settings.sessionSpendLimit * warnAt)
            return Verdict.Warn("Estimated spend in this chat is ${money(chatSpent)} of the ${money(settings.sessionSpendLimit)} chat limit.")
        return Verdict.Ok
    }
}

/**
 * Estimated spend per local calendar day across every chat, persisted so the
 * daily limit survives restarts. One small file; no prompts or model output.
 */
class SpendLedger(private val file: File?, private val zone: () -> ZoneId = { ZoneId.systemDefault() },
                  private val today: () -> LocalDate = { LocalDate.now(zone()) }) {

    @Serializable
    data class Day(val day: String = "", val cost: Double = 0.0, val requests: Int = 0, val inputTokens: Long = 0, val outputTokens: Long = 0)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var current: Day = load()

    private fun load(): Day = file?.takeIf { it.isFile }?.let { f ->
        runCatching { json.decodeFromString(Day.serializer(), f.readText()) }.getOrNull()
    } ?: Day()

    @Synchronized
    fun today(): Day {
        val key = today.invoke().toString()
        if (current.day != key) current = Day(day = key)
        return current
    }

    @Synchronized
    fun add(dollars: Double?, input: Int, output: Int): Day {
        val day = today()
        current = day.copy(cost = day.cost + (dollars?.takeIf { it.isFinite() && it > 0 } ?: 0.0),
            requests = day.requests + 1, inputTokens = day.inputTokens + input, outputTokens = day.outputTokens + output)
        file?.let { f ->
            runCatching {
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(json.encodeToString(Day.serializer(), current))
                if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
            }
        }
        return current
    }

    companion object {
        const val FILE_NAME = "spend-ledger.json"
    }
}
