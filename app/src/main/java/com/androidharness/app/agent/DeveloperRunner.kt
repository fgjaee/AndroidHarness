package com.androidharness.app.agent

import android.content.Context
import com.androidharness.app.core.ToolCallData
import com.androidharness.app.workspace.ChatWorkspaceFs
import com.androidharness.app.workspace.SshFs
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The normal Code turn owns the workspace, tool permissions, cancellation and spending budget. */
internal class DeveloperRunner(
    private val context: Context,
    private val controls: TaskControlStore,
    private val engine: AgentEngine,
) {
    suspend fun verify(
        sid: String, turn: String, initial: GoalState, allowed: MutableSet<String>,
        permission: suspend () -> PermissionMode, emit: suspend (AgentEvent) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val plan = initial.developer ?: return@withContext
        val test = initial.checkCommand.orEmpty()
        val side = engine.sideContexts[sid]?.takeIf { it.turnId == turn } ?: return@withContext
        fun active(): Boolean {
            val record = controls.flow(sid).value
            val goal = record.goal ?: return false
            return goal.setAt == initial.setAt && goal.checking && record.queue.isEmpty() &&
                side.runContext?.stopRequested?.get() == null
        }
        fun save(report: DeveloperReport) {
            controls.update(sid) { record ->
                val goal = record.goal
                if (goal != null && goal.setAt == initial.setAt && goal.checking)
                    record.copy(goal = goal.copy(report = report))
                else record
            }
        }
        suspend fun call(name: String, args: JsonObject, approval: String? = null): DevResult {
            if (!active()) return DevResult(false, "Paused", true)
            val data = ToolCallData("dev_" + UUID.randomUUID().toString().replace("-", "").take(24), name, args.toString())
            if (approval != null) {
                val request = ApprovalRequest(data, "Install developer build", approval, "developer-install:${data.id}")
                emit(AgentEvent.ApprovalNeeded(request))
                if (!request.response.await() || !active()) return DevResult(false, "Installation declined.", true)
            }
            return engine.developerTool(side, data, permission(), allowed, emit)
        }
        suspend fun shell(command: String, approval: String? = null) = call("shell", buildJsonObject {
            put("command", command)
            put("timeout_seconds", 600)
            if (approval != null) put("access", "root")
        }, approval)
        DeveloperLoop.run(plan, test, turn, initial.report, ::active, ::save) { stage ->
            try {
                when (stage) {
                    "Tests" -> shell(test)
                    "Build" -> shell(plan.build)
                    "Install" -> {
                        val ws = (side.workspace as? ChatWorkspaceFs)?.primary?.fs ?: side.workspace
                        DeveloperDevice.install(context, if (ws is SshFs) null else ws.shellRoot, plan) { command, prompt ->
                            shell(command, prompt)
                        }
                    }
                    "Phone access" -> call("phone_start", buildJsonObject {
                        put("packages", plan.pkg)
                        if (plan.route.isNotEmpty()) put("route", plan.route)
                    })
                    "Launch" -> call("phone_action", buildJsonObject {
                        put("action", "open_app")
                        put("package_name", plan.pkg)
                    })
                    "Replay" -> call("phone_action", buildJsonObject { put("action", "replay") })
                    "Screen check" -> call("phone_action", buildJsonObject {
                        put("action", "assert_visible")
                        put("marker", plan.marker)
                    })
                    "Logs" -> call("read_logcat", buildJsonObject { put("package_name", plan.pkg); put("lines", 60) })
                    else -> DevResult(false, "Unknown stage.", true)
                }
            } catch (ce: CancellationException) { throw ce }
            catch (pause: TaskPaused) { throw pause }
            catch (e: Exception) {
                emit(AgentEvent.Notice("$stage could not run: ${e.javaClass.simpleName}"))
                DevResult(false, e.javaClass.simpleName, true)
            }
        }
        controls.flow(sid).value.goal?.report?.takeIf { it.turn == turn && active() }?.let {
            emit(AgentEvent.Notice("Autonomous Developer · " + it.summary() +
                if (it.detail.isBlank()) "" else "\n" + it.detail))
        }
    }
}
