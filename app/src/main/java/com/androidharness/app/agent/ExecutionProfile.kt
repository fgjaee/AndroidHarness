package com.androidharness.app.agent

/**
 * How much context, reasoning and orchestration a run may spend.
 *
 * Every profile keeps the cache-stable request layout (see [PromptLayout]); the
 * profiles differ in how much they send, not in whether the prefix is stable.
 * BALANCED is the default for new and existing installs.
 */
@kotlinx.serialization.Serializable
enum class ExecutionProfile {
    /** Lite Agent: minimal prompt, core tools only, small context, capped reasoning. */
    ECONOMY,
    /** Capped context with automatic compaction, digested tool output, full tool set. */
    BALANCED,
    /** The model's whole window, larger tool output, no reasoning cap. */
    PERFORMANCE,
    ;

    companion object {
        val DEFAULT = BALANCED
        fun parse(value: String?): ExecutionProfile = entries.firstOrNull { it.name == value } ?: DEFAULT
    }
}

/** Everything a profile changes, resolved once per run. */
data class ProfilePolicy(
    val profile: ExecutionProfile,
    /** Context window the run budgets against when the user picked Automatic; 0 means the model's own window. */
    val autoContextBudget: Int,
    val hygiene: HygienePolicy,
    /** Characters of repository map in the system prompt; 0 leaves the map out. */
    val repoMapChars: Int,
    /** Strongest reasoning level a request may ask for; null leaves the user's choice alone. */
    val maxThinking: ThinkingLevel?,
    /** Model requests per task when the task sets no limit of its own; 0 is unlimited. */
    val defaultTaskRequests: Int,
    /** Short system prompt without rich-response, artifact and browser guidance. */
    val litePrompt: Boolean,
    /** Only [ExecutionProfiles.LITE_TOOLS] plus connected MCP tools are offered. */
    val liteTools: Boolean,
)

object ExecutionProfiles {
    /** Choices offered for the context budget; 0 is Automatic (the profile decides). */
    val CONTEXT_BUDGET_CHOICES = listOf(0, 8_192, 16_384, 32_768, 65_536, 131_072)

    /** Smallest window a run accepts: below this the system prompt and one tool round do not fit. */
    const val MIN_CONTEXT_BUDGET = 8_192

    /**
     * Core tools for the Lite Agent. Enough to investigate, run commands, edit,
     * verify and report; everything else is one profile switch away.
     *
     * Tools that carry their own approval card or undo record stay in, so Lite
     * mode never pushes the model toward a raw shell equivalent with weaker
     * safeguards: file moves and deletes keep file history, installs keep their
     * install card, and storage access is still requested through Android's
     * permission flow.
     */
    val LITE_TOOLS = setOf(
        "read_file", "list_dir", "search_files", "grep", "file_info",
        "edit_file", "multi_edit", "write_file", "apply_patch",
        "create_dir", "move_file", "delete_file", "file_history", "file_restore",
        "shell", "shell_background", "bg_list", "bg_kill",
        "env_status", "doctor", "read_logcat",
        "pkg_install", "pkg_search", "pkg_list", "android_sdk_install",
        "request_storage_access",
        // Native phone control retains run-specific consent and observation checks in Lite.
        "phone_start", "phone_observe", "phone_action",
        "git_status", "git_diff", "git_log", "git_commit",
        "todo_write", "ask_user", "read_tool_output",
        "web_search", "web_fetch", "skill_view",
        "drive_status", "drive_list", "drive_upload", "drive_verify", "skills_list",
    )

    /** Request caps per run when a task sets none: a stop for runaway loops, not a work limit. Resume continues. */
    const val ECONOMY_TASK_REQUESTS = 60
    const val BALANCED_TASK_REQUESTS = 120
    const val PERFORMANCE_TASK_REQUESTS = 250

    fun policy(profile: ExecutionProfile): ProfilePolicy = when (profile) {
        ExecutionProfile.ECONOMY -> ProfilePolicy(
            profile = profile,
            autoContextBudget = 32_768,
            hygiene = HygienePolicy(recentFull = 3, freshMaxChars = 8_000, staleMaxChars = 1_500, staleBatch = 4, maxImages = 1),
            repoMapChars = 0,
            maxThinking = ThinkingLevel.LOW,
            defaultTaskRequests = ECONOMY_TASK_REQUESTS,
            litePrompt = true,
            liteTools = true,
        )
        ExecutionProfile.BALANCED -> ProfilePolicy(
            profile = profile,
            autoContextBudget = 131_072,
            hygiene = HygienePolicy(recentFull = ContextHygiene.RECENT_FULL_TOOLS, freshMaxChars = 24_000,
                staleMaxChars = ContextHygiene.STALE_TOOL_CHARS, staleBatch = 4, maxImages = ContextHygiene.MAX_CONTEXT_IMAGES),
            repoMapChars = 6_000,
            maxThinking = null,
            defaultTaskRequests = BALANCED_TASK_REQUESTS,
            litePrompt = false,
            liteTools = false,
        )
        ExecutionProfile.PERFORMANCE -> ProfilePolicy(
            profile = profile,
            autoContextBudget = 0,
            hygiene = HygienePolicy(recentFull = 8, freshMaxChars = 0, staleMaxChars = 8_000, staleBatch = 4,
                maxImages = ContextHygiene.MAX_CONTEXT_IMAGES),
            repoMapChars = 10_000,
            maxThinking = null,
            defaultTaskRequests = PERFORMANCE_TASK_REQUESTS,
            litePrompt = false,
            liteTools = false,
        )
    }

    /**
     * The window a run budgets against. [limit] is what the model and settings
     * allow; [budgetSetting] is the user's context budget (0 = Automatic, which
     * uses the profile's). A budget never raises the window, only lowers it.
     */
    fun contextLimit(limit: Int, profile: ExecutionProfile, budgetSetting: Int): Int {
        val budget = if (budgetSetting > 0) budgetSetting else policy(profile).autoContextBudget
        if (budget <= 0) return limit
        return minOf(limit, budget.coerceAtLeast(MIN_CONTEXT_BUDGET))
    }

    /** The user's reasoning choice, lowered to the profile's ceiling when it has one. */
    fun thinking(requested: ThinkingLevel, profile: ExecutionProfile): ThinkingLevel {
        val cap = policy(profile).maxThinking ?: return requested
        return if (requested.rank > cap.rank) cap else requested
    }

    /** Developer goals already have a turn limit and may have time, token and spend budgets. */
    fun taskRequests(taskLimit: Int, profile: ExecutionProfile, developer: Boolean = false): Int =
        when {
            taskLimit > 0 -> taskLimit
            developer -> 0
            else -> policy(profile).defaultTaskRequests
        }
}
