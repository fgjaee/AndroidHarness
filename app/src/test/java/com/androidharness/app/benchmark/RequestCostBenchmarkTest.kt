package com.androidharness.app.benchmark

import com.androidharness.app.agent.AutoCompaction
import com.androidharness.app.agent.ContextHygiene
import com.androidharness.app.agent.ContextPressure
import com.androidharness.app.agent.ExecutionProfile
import com.androidharness.app.agent.ExecutionProfiles
import com.androidharness.app.agent.HygienePolicy
import com.androidharness.app.agent.PromptLayout
import com.androidharness.app.agent.TodoItem
import com.androidharness.app.agent.TodoPrompt
import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import com.androidharness.app.core.ToolCallData
import com.androidharness.app.llm.ModelPrices
import com.androidharness.app.llm.ModelsDev
import com.androidharness.app.llm.OpenAiCompatProvider
import com.androidharness.app.llm.ProviderConfig
import com.androidharness.app.llm.ProviderType
import com.androidharness.app.llm.RequestOptions
import com.androidharness.app.llm.ToolSchema
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.random.Random

/**
 * Reproducible before/after comparison of what the Code agent sends per task.
 *
 * What is real: the request layout code paths (TodoPrompt, ContextHygiene,
 * PromptLayout, ToolOutputDigest, ExecutionProfiles, AutoCompaction thresholds),
 * the OpenAI-compatible wire body from [OpenAiCompatProvider.buildRequestBody]
 * (which folds history system notes into the system prompt, as DeepSeek and
 * other compatible endpoints receive them) and the app's own price table.
 *
 * What is simulated, and so must not be read as a provider invoice:
 * - Workloads are scripted, seeded tool-output sizes, not live model runs.
 *   The number of rounds is held equal, so this measures request construction,
 *   not whether a model needs fewer steps.
 * - Tokens are characters / 4, the heuristic the app's context meter uses.
 * - The prefix cache is modeled like DeepSeek's: the longest common prefix with
 *   the previous request, in 64-token units. Real hit rates can be lower.
 * - Prompt and tool sizes are measured from the sources: ~89 tools with ~50K
 *   characters of description and schema text, ~45K characters of system
 *   prompt for the full profile.
 * - Compaction requests are counted at the HistoryCompactor's chunk size
 *   (24K characters in, 1,500 tokens out per chunk), uncached.
 *
 * Writes build/reports/request-cost-benchmark.md.
 */
class RequestCostBenchmarkTest {

    @Before fun shippedPrices() { ModelsDev.replaceForTesting(emptyMap()) }

    private val provider = OpenAiCompatProvider(OkHttpClient(), Json { ignoreUnknownKeys = true })
    private val config = ProviderConfig(id = "deepseek", name = "DeepSeek", type = ProviderType.OPENAI_COMPAT,
        baseUrl = "https://api.deepseek.com/v1", model = "deepseek-v4.1-flash")
    /** A weekday peak-hour timestamp, so prices do not depend on when the test runs. */
    private val priceTime = LocalDateTime.of(2026, 10, 19, 2, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val model = "deepseek-v4.1-flash"

    // ---- Workloads ------------------------------------------------------------------

    private data class Round(val toolName: String, val args: Int, val output: Int, val errors: Boolean,
                             val editsFile: Boolean, val updatesTodo: Boolean,
                             /** Re-runs an earlier round's call with identical output (re-reading an unchanged file). */
                             val repeatOf: Int? = null)
    private data class Workload(val name: String, val rounds: List<Round>)

    private fun workload(name: String, seed: Int, rounds: Int, mix: List<Triple<String, IntRange, Double>>, repeatRate: Double = 0.0): Workload {
        val r = Random(seed)
        val list = mutableListOf<Round>()
        repeat(rounds) { i ->
            val (tool, size, errorRate) = mix[r.nextInt(mix.size)]
            val repeatable = list.withIndex().filter { !it.value.editsFile && it.value.repeatOf == null }
            list += if (repeatRate > 0 && repeatable.isNotEmpty() && r.nextDouble() < repeatRate) {
                val earlier = repeatable[r.nextInt(repeatable.size)]
                earlier.value.copy(updatesTodo = i % 4 == 0, repeatOf = earlier.index)
            } else Round(tool, args = 120 + r.nextInt(600), output = size.first + r.nextInt(size.last - size.first + 1),
                errors = r.nextDouble() < errorRate, editsFile = tool == "edit_file" || tool == "write_file",
                updatesTodo = i % 4 == 0)
        }
        return Workload(name, list)
    }

    private val workloads = listOf(
        workload("Simple shell command", 1, 2, listOf(Triple("shell", 300..2_000, 0.0))),
        workload("Multi-step Android diagnostics", 2, 14, listOf(
            Triple("shell", 2_000..40_000, 0.2), Triple("read_logcat", 20_000..65_000, 0.6), Triple("shell", 500..6_000, 0.1))),
        workload("Source code investigation", 3, 24, listOf(
            Triple("grep", 1_000..12_000, 0.0), Triple("read_file", 4_000..30_000, 0.0), Triple("list_dir", 500..4_000, 0.0))),
        workload("File modifications", 4, 18, listOf(
            Triple("read_file", 3_000..20_000, 0.0), Triple("edit_file", 200..800, 0.05), Triple("shell", 1_000..8_000, 0.2))),
        workload("Application debugging (build/fix loop)", 5, 36, listOf(
            Triple("shell", 20_000..100_000, 0.7), Triple("read_file", 3_000..25_000, 0.0),
            Triple("edit_file", 200..900, 0.0), Triple("read_logcat", 10_000..65_000, 0.5))),
        workload("Long-running autonomous task", 6, 90, listOf(
            Triple("shell", 5_000..100_000, 0.4), Triple("read_file", 3_000..30_000, 0.0), Triple("grep", 1_000..12_000, 0.0),
            Triple("edit_file", 200..900, 0.0), Triple("read_logcat", 10_000..65_000, 0.4))),
        workload("Repeated inspection (re-reads, status checks)", 7, 40, listOf(
            Triple("read_file", 4_000..30_000, 0.0), Triple("shell", 2_000..20_000, 0.2), Triple("git_diff", 1_000..15_000, 0.0),
            Triple("edit_file", 200..900, 0.0)), repeatRate = 0.35),
    )

    // ---- Synthetic content with measured sizes -----------------------------------

    private fun text(seed: Int, chars: Int, errors: Boolean): String {
        val r = Random(seed)
        val sb = StringBuilder()
        var line = 0
        while (sb.length < chars) {
            line++
            when {
                errors && r.nextInt(40) == 0 -> sb.append("e: file:///src/Mod$seed.kt:$line:5 Unresolved reference: sym$line\n")
                r.nextInt(6) == 0 -> repeat(3) { sb.append("W/Harness( 1234): repeated warning about state $seed\n") }
                else -> sb.append("line $line of output ${r.nextLong().toString(36)} ${"abcdefghij".repeat(r.nextInt(1, 6))}\n")
            }
        }
        return sb.substring(0, chars)
    }

    private fun tools(count: Int): List<ToolSchema> = List(count) { i ->
        ToolSchema("tool_$i", "Tool $i. " + text(10_000 + i, 380, false), buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                repeat(3) { p -> putJsonObject("arg$p") { put("type", "string"); put("description", text(20_000 + i * 7 + p, 60, false)) } }
            }
        })
    }

    private val fullTools = tools(89)
    private val liteTools = tools(ExecutionProfiles.LITE_TOOLS.size)
    private val rules = text(1, 6_000, false)
    private val richResponse = text(2, 15_400, false)
    private val skills = text(3, 3_000, false) + text(4, 2_900, false)
    private val environment = text(5, 5_000, false)
    private val memory = text(6, 2_000, false)
    private fun repoMap(version: Int, chars: Int) = if (chars == 0) "" else text(1_000 + version, chars, false)

    // ---- Strategies ---------------------------------------------------------------

    private data class Strategy(val label: String, val legacy: Boolean, val profile: ExecutionProfile,
                                /** Adaptive trimming and relief before compaction (ContextPressure). */
                                val adaptive: Boolean = true)

    private data class Totals(var requests: Int = 0, var input: Long = 0, var cached: Long = 0, var output: Long = 0,
                              var compactionRequests: Int = 0, var cost: Double = 0.0, var maxInput: Long = 0,
                              var reliefs: Int = 0) {
        val uncached get() = input - cached
        val hitRate get() = if (input == 0L) 0.0 else cached.toDouble() / input
    }

    private fun render(system: String, messages: List<ChatMessage>, tools: List<ToolSchema>): String {
        val body = provider.buildRequestBody(config, system, messages, tools, RequestOptions())
        val msgs = body["messages"]!!.jsonArray
        // Providers render tool definitions right after the system message.
        return buildString {
            append(msgs.first().toString())
            append(body["tools"]?.toString().orEmpty())
            msgs.drop(1).forEach { append(it.toString()) }
        }
    }

    private fun commonPrefix(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }

    private fun run(w: Workload, s: Strategy): Totals {
        val t = Totals()
        val policy = ExecutionProfiles.policy(s.profile)
        val hygiene = if (s.legacy) HygienePolicy.LEGACY else policy.hygiene
        val tools = if (!s.legacy && policy.liteTools) liteTools else fullTools
        val contextLimit = if (s.legacy) 1_000_000 else ExecutionProfiles.contextLimit(1_000_000, s.profile, 0)
        val threshold = AutoCompaction.threshold(0, contextLimit, 32_768)
        val mapChars = if (s.legacy) 10_000 else policy.repoMapChars
        val staticPrompt = rules + (if (!s.legacy && policy.litePrompt) "" else richResponse) + skills + memory
        var mapVersion = 0
        val startMap = repoMap(0, mapChars)
        val working = mutableListOf(ChatMessage(role = Role.USER, text = "Task: ${w.name}. Investigate, fix and verify."))
        val todos = mutableListOf<TodoItem>()
        var roundsWithoutTodo = 0
        var previous = ""
        var lastEstimate = 0

        fun request(system: String, messages: List<ChatMessage>, out: Int, toolList: List<ToolSchema>) {
            val rendered = render(system, messages, toolList)
            val input = rendered.length / 4L
            val cachedChars = (commonPrefix(previous, rendered) / 256) * 256
            previous = rendered
            t.requests++
            t.input += input
            t.cached += cachedChars / 4L
            t.output += out
            t.maxInput = maxOf(t.maxInput, input)
            t.cost += ModelPrices.estimateAt(model, input, out.toLong(), cachedTokens = cachedChars / 4L, atMillis = priceTime) ?: 0.0
        }

        val toolTokens = tools.sumOf { it.description.length + it.parametersJson.toString().length } / 4
        for ((i, round) in w.rounds.withIndex()) {
            val roundHygiene = if (s.adaptive && !s.legacy) ContextPressure.policyFor(hygiene, lastEstimate, threshold) else hygiene
            val shrunk = ContextHygiene.shrinkToolResults(working, roundHygiene)
            working.clear(); working.addAll(shrunk)
            val todoText = TodoPrompt.format(todos, roundsWithoutTodo)
            fun compose(): Pair<String, List<ChatMessage>> = if (s.legacy) {
                // Old layout: rebuilt every round, repo map re-read after edits, todo list in the system prompt.
                (staticPrompt + repoMap(mapVersion, mapChars) + environment + (if (todoText.isBlank()) "" else "\n\n$todoText")) to working.toList()
            } else {
                PromptLayout.compose(staticPrompt + startMap + environment, working.toList(), PromptLayout.block(listOf(todoText)))
            }
            // Measured the way AgentEngine estimates context.
            fun estimateOf(system: String, msgs: List<ChatMessage>) =
                (system.length + msgs.sumOf { it.text.length + it.toolCalls.sumOf { c -> c.argumentsJson.length } }) / 4 + toolTokens + 256
            var (system, messages) = compose()
            var estimate = estimateOf(system, working)
            lastEstimate = estimate
            if (s.adaptive && !s.legacy && estimate >= threshold && working.size > 8) {
                val relieved = ContextPressure.relieve(working, hygiene)
                val after = estimateOf(system, relieved)
                if (after < threshold * ContextPressure.RELIEF_TARGET) {
                    working.clear(); working.addAll(relieved)
                    t.reliefs++
                    compose().let { system = it.first; messages = it.second }
                    estimate = after
                    lastEstimate = after
                }
            }
            if (estimate >= threshold && working.size > 8) {
                val keep = 8
                val older = working.dropLast(keep)
                val olderChars = older.sumOf { it.text.length }
                val chunks = (olderChars + 23_999) / 24_000
                repeat(chunks.coerceAtLeast(1)) {
                    t.compactionRequests++
                    t.requests++
                    val input = 24_000L / 4 + 400
                    t.input += input
                    t.output += 1_500
                    t.cost += ModelPrices.estimateAt(model, input, 1_500, atMillis = priceTime) ?: 0.0
                }
                val tail = working.takeLast(keep)
                working.clear()
                working += ContextHygiene.summaryMessage(text(9_000 + i, 6_000, false))
                working += tail
                continue
            }
            request(system, messages, out = round.args / 4 + 150, toolList = tools)
            val callId = "call_$i"
            working += ChatMessage(role = Role.ASSISTANT, text = "", toolCalls = listOf(
                ToolCallData(callId, round.toolName, JsonObject(mapOf("input" to JsonPrimitive(text(5_000 + i, round.args, false)))).toString())))
            val source = round.repeatOf ?: i
            working += ChatMessage(role = Role.TOOL, text = text(source * 31 + w.name.length, round.output, round.errors),
                toolCallId = callId, toolName = round.toolName)
            if (round.editsFile) mapVersion++
            if (round.updatesTodo) {
                todos.clear()
                repeat(5) { k -> todos += TodoItem(content = "Step $k of ${w.name}",
                    status = if (k < i / 10) TodoItem.Status.COMPLETED else if (k == i / 10) TodoItem.Status.IN_PROGRESS else TodoItem.Status.PENDING) }
                roundsWithoutTodo = 0
            } else roundsWithoutTodo++
        }
        // The final answer request.
        val final = if (s.legacy) (staticPrompt + repoMap(mapVersion, mapChars) + environment) to working.toList()
            else PromptLayout.compose(staticPrompt + startMap + environment, working.toList(), "")
        request(final.first, final.second, out = 600, toolList = tools)
        return t
    }

    @Test fun `request construction benchmark`() {
        val strategies = listOf(
            Strategy("Before (upstream 4.1)", legacy = true, profile = ExecutionProfile.BALANCED),
            Strategy("Balanced, no adaptive trimming (first round)", legacy = false, profile = ExecutionProfile.BALANCED, adaptive = false),
            Strategy("Performance", legacy = false, profile = ExecutionProfile.PERFORMANCE),
            Strategy("Balanced (default)", legacy = false, profile = ExecutionProfile.BALANCED),
            Strategy("Economy (Lite Agent)", legacy = false, profile = ExecutionProfile.ECONOMY),
        )
        val report = StringBuilder()
        report.append("# Request construction benchmark\n\n")
        report.append("Generated by `RequestCostBenchmarkTest`. Simulated workloads, real request-building code, ")
        report.append("real OpenAI-compatible wire bodies, app price table for `$model` at peak rates. ")
        report.append("Tokens are chars/4; cache is modeled as DeepSeek-style longest common prefix with the previous request (64-token units). ")
        report.append("Rounds are held equal across strategies, so this does not measure task success or step count.\n\n")
        report.append("| Workload | Strategy | Requests | Input tok | Avg input/req | Max input | Modeled cache hit | Uncached input | Est. cost | Input vs before | Cost vs before |\n")
        report.append("|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n")
        val sums = strategies.associateWith { Totals() }
        for (w in workloads) {
            val base = run(w, strategies.first())
            for (s in strategies) {
                val r = if (s === strategies.first()) base else run(w, s)
                sums.getValue(s).apply { requests += r.requests; input += r.input; cached += r.cached; output += r.output; cost += r.cost; compactionRequests += r.compactionRequests; reliefs += r.reliefs; maxInput = maxOf(maxInput, r.maxInput) }
                report.append("| ${w.name} | ${s.label} | ${r.requests}${if (r.compactionRequests > 0) " (${r.compactionRequests} compaction)" else ""}${if (r.reliefs > 0) " [${r.reliefs} trimmed instead]" else ""} | ${"%,d".format(r.input)} | ${"%,d".format(r.input / r.requests)} | ${"%,d".format(r.maxInput)} | ${"%.1f%%".format(r.hitRate * 100)} | ${"%,d".format(r.uncached)} | ${"$%.4f".format(r.cost)} | ${pct(r.input, base.input)} | ${pct(r.cost, base.cost)} |\n")
            }
        }
        val before = sums.getValue(strategies.first())
        report.append("\n## All workloads\n\n| Strategy | Requests | Input tok | Uncached input | Modeled cache hit | Est. cost | Input vs before | Uncached vs before | Cost vs before |\n|---|---:|---:|---:|---:|---:|---:|---:|---:|\n")
        for (s in strategies) {
            val r = sums.getValue(s)
            report.append("| ${s.label} | ${r.requests}${if (r.compactionRequests > 0) " (${r.compactionRequests} compaction)" else ""} | ${"%,d".format(r.input)} | ${"%,d".format(r.uncached)} | ${"%.1f%%".format(r.hitRate * 100)} | ${"$%.4f".format(r.cost)} | ${pct(r.input, before.input)} | ${pct(r.uncached, before.uncached)} | ${pct(r.cost, before.cost)} |\n")
        }
        val out = File("build/reports/request-cost-benchmark.md")
        out.parentFile.mkdirs()
        out.writeText(report.toString())
        println(report)

        // Guard rails so a regression in the layout shows up as a failing test.
        val firstRound = sums.getValue(strategies[1])
        val balanced = sums.getValue(strategies[3])
        val economy = sums.getValue(strategies[4])
        assertTrue("Adaptive trimming should not cost more than the first round's Balanced", balanced.cost <= firstRound.cost * 1.001)
        assertTrue("Balanced should cost less than before", balanced.cost < before.cost)
        assertTrue("Balanced should send less uncached input than before", balanced.uncached < before.uncached)
        assertTrue("Economy should send the least input", economy.input < balanced.input)
    }

    private fun pct(now: Long, before: Long) = if (before == 0L) "n/a" else "%+.0f%%".format((now - before) * 100.0 / before)
    private fun pct(now: Double, before: Double) = if (before == 0.0) "n/a" else "%+.0f%%".format((now - before) * 100.0 / before)
}
