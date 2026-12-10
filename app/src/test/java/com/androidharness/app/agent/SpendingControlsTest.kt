package com.androidharness.app.agent

import com.androidharness.app.data.AppSettings
import com.androidharness.app.data.SpendLedger
import com.androidharness.app.data.SpendingLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class SpendingControlsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `limits off means always ok`() {
        assertEquals(SpendingLimits.Verdict.Ok, SpendingLimits.check(1_000.0, 1_000.0, AppSettings(), override = false))
    }

    @Test fun `daily limit stops, warns before, and an override lets the task continue`() {
        val s = AppSettings(dailySpendLimit = 1.0, spendWarnPercent = 80)
        assertEquals(SpendingLimits.Verdict.Ok, SpendingLimits.check(0.5, 0.0, s, false))
        assertTrue(SpendingLimits.check(0.85, 0.0, s, false) is SpendingLimits.Verdict.Warn)
        val stop = SpendingLimits.check(1.0, 0.0, s, false)
        assertTrue(stop is SpendingLimits.Verdict.Stop)
        assertTrue(SpendPause.isSpendingPause((stop as SpendingLimits.Verdict.Stop).message))
        assertEquals(SpendingLimits.Verdict.Ok, SpendingLimits.check(5.0, 0.0, s, override = true))
    }

    @Test fun `chat limit stops independently of the daily one`() {
        val s = AppSettings(sessionSpendLimit = 0.25)
        val stop = SpendingLimits.check(0.0, 0.3, s, false)
        assertTrue(stop is SpendingLimits.Verdict.Stop)
        assertTrue(SpendPause.isSpendingPause((stop as SpendingLimits.Verdict.Stop).message))
        assertFalse(SpendPause.isSpendingPause("Token limit reached"))
    }

    @Test fun `dollar values round trip and reject junk`() {
        assertEquals(1.5, SpendingLimits.parseDollars(SpendingLimits.formatDollars(1.5)), 1e-9)
        assertEquals(0.0, SpendingLimits.parseDollars("-3"), 0.0)
        assertEquals(0.0, SpendingLimits.parseDollars("NaN"), 0.0)
        assertEquals(0.0, SpendingLimits.parseDollars(null), 0.0)
        assertEquals(0, SpendingLimits.cleanBudget(-1))
        assertEquals(ExecutionProfiles.MIN_CONTEXT_BUDGET, SpendingLimits.cleanBudget(5))
    }

    @Test fun `ledger persists per day and rolls over at midnight`() {
        var day = LocalDate.of(2026, 12, 10)
        val file = tmp.root.resolve(SpendLedger.FILE_NAME)
        val ledger = SpendLedger(file, today = { day })
        ledger.add(0.10, 1_000, 100)
        ledger.add(null, 500, 50)
        assertEquals(0.10, ledger.today().cost, 1e-9)
        assertEquals(2, ledger.today().requests)
        // A new process reads the same day back.
        val reloaded = SpendLedger(file, today = { day })
        assertEquals(0.10, reloaded.today().cost, 1e-9)
        assertEquals(1_500L, reloaded.today().inputTokens)
        day = day.plusDays(1)
        assertEquals(0.0, reloaded.today().cost, 0.0)
    }

    @Test fun `task budget pauses on its request limit and on the guard`() {
        val budget = TaskBudget(TaskLimits(), 0, 0.0, 0, requestLimit = 2)
        budget.add(10, 1, 0.0)
        budget.check()
        budget.add(10, 1, 0.0)
        try { budget.check(); fail("expected pause") } catch (p: TaskPaused) { assertTrue(p.reasonText.startsWith("Request limit reached")) }

        var reason: String? = null
        val guarded = TaskBudget(TaskLimits(), 0, 0.0, 0, guard = { reason })
        guarded.check()
        reason = "Daily spending limit reached (x)"
        try { guarded.check(); fail("expected pause") } catch (p: TaskPaused) { assertEquals(reason, p.reasonText) }
    }

    @Test fun `old saved task limits without a request field still load`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val record = json.decodeFromString(TaskRecord.serializer(), """{"status":"paused","limits":{"tokens":5,"cost":1.0,"minutes":3}}""")
        assertEquals(0, record.limits.requests)
        assertEquals(0.0, record.sessionCost, 0.0)
        assertFalse(record.budgetOverride)
    }
}
