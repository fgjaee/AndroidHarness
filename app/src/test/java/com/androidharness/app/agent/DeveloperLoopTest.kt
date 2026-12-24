package com.androidharness.app.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DeveloperLoopTest {
    private val plan = DeveloperPlan("build", "app/debug.apk", "app.demo", "Success", "first>done")
    private fun checkRun(fail: String = "", previous: DeveloperReport? = null, diagnostic: String = "error A",
                         p: DeveloperPlan = plan): Pair<List<String>,DeveloperReport> = runBlocking {
        val ran = mutableListOf<String>()
        val reports = mutableListOf<DeveloperReport>()
        DeveloperLoop.run(p, "tests", "new", previous, { true }, { reports += it }) {
            ran += it
            if (it == fail) DevResult(false, diagnostic) else DevResult(true, "ok")
        }
        ran to reports.last()
    }

    @Test fun orderAndFreshEvidence() {
        val (ran, report) = checkRun()
        assertEquals(listOf("Tests","Build","Install","Phone access","Launch","Replay","Screen check"), ran)
        assertEquals(ran, report.passed)
        assertNull(report.gate("new"))
        assertEquals(GoalVerdict.Outcome.BLOCKED, report.gate("another")?.outcome)
        assertEquals(GoalVerdict.Outcome.BLOCKED, DeveloperReport("new").gate("new")?.outcome)
    }
    @Test fun noDeviceByDefault() {
        assertEquals(listOf("Tests"), checkRun(p = DeveloperPlan()).first)
        assertEquals(listOf("Tests","Build"), checkRun(p = DeveloperPlan("build")).first)
    }
    @Test fun failedTestsSkipEveryLaterStageAndCanRecover() {
        val (ran, bad) = checkRun("Tests")
        assertEquals(listOf("Tests"), ran)
        assertEquals(GoalVerdict.Outcome.CONTINUE, bad.gate("new")?.outcome)
        assertNull(checkRun(previous = bad).second.gate("new"))
    }
    @Test fun repeatedFailureStopsAndDistinctErrorsReset() {
        val one = checkRun("Build").second
        val two = checkRun("Build", one).second
        assertEquals("retry", two.state)
        assertEquals("blocked", checkRun("Build", two).second.state)
        assertEquals(1, checkRun("Build", two, "error B").second.repeats)
    }
    @Test fun denialIsNeverRetried() {
        assertEquals("blocked", checkRun("Tests", diagnostic = "The user denied permission").second.state)
        for (stage in listOf("Install", "Phone access", "Replay")) {
            val (ran, report) = checkRun(stage)
            assertEquals(stage, ran.last())
            assertEquals("blocked", report.state)
        }
    }
    @Test fun failedAssertionCollectsLogsWithoutClaimingSuccess() {
        val (ran, report) = checkRun("Screen check")
        assertEquals("Logs", ran.last())
        assertFalse("Screen check" in report.passed)
        assertEquals("retry", report.state)
    }
    @Test fun stoppingPreventsAnotherAction() = runBlocking {
        var active = true
        val events = mutableListOf<String>()
        DeveloperLoop.run(plan, "test", "new", null, { active }, {}) {
            events += it
            active = false
            DevResult(true,"ok")
        }
        assertEquals(listOf("Tests"), events)
    }
    @Test fun rejectMalformedTargetsAndUnboundInstalls() {
        for (bad in listOf(plan.copy(pkg = "app.demo;id"), plan.copy(pkg = "app.demo,app.other"),
            plan.copy(apk = "../debug.apk"), plan.copy(apk = "/external.apk"), plan.copy(build = ""),
            plan.copy(marker = ""), plan.copy(route = "go>go"))) {
            assertFalse(bad.valid("tests"))
            assertTrue(checkRun(p = bad).first.isEmpty())
        }
        assertFalse(plan.valid("  "))
        assertFalse(plan.valid("one\ntwo"))
    }
}
