package com.androidharness.app.agent

import com.androidharness.app.llm.LlmProvider
import com.androidharness.app.llm.ProviderConfig

/**
 * Opt-in routing of inexpensive substeps (compaction summaries) to a model the
 * user picked. It never applies unless the user turned it on and chose a model,
 * never picks a model on its own, and refuses a model whose known list price is
 * higher than the run's model, so a substep can only get cheaper.
 */
object SubstepRouting {
    /** A resolved substep model: its config, key and a provider that talks to it directly. */
    class Route(val config: ProviderConfig, val apiKey: String, val provider: LlmProvider)

    /** The user's setting and, when it resolves, the route. */
    class Lookup(val enabled: Boolean, val chosenModel: String, val route: Route?)

    /** A routed summary never assumes a window larger than this; cheap models are rarely smaller. */
    const val MAX_ROUTED_CONTEXT = 65_536

    sealed interface Decision {
        /** Use the routed model. [note] says which model summarized, for the progress line. */
        data class Use(val note: String) : Decision
        /** Keep the run's model. [note] explains why when the user's choice could not be used. */
        data class Main(val note: String?) : Decision
    }

    /** Blended list price per million tokens (input-heavy, like a summary request); null when unknown. */
    fun blendedPrice(perMillionInput: Double?, perMillionOutput: Double?): Double? =
        if (perMillionInput == null || perMillionOutput == null) null else perMillionInput * 0.9 + perMillionOutput * 0.1

    /**
     * Whether a configured substep model should replace [main] for one summary.
     * [route] is null when the chosen provider or model is unavailable or has no key.
     */
    fun decide(
        enabled: Boolean,
        chosenModel: String,
        main: ProviderConfig,
        route: ProviderConfig?,
        mainPrice: Double?,
        routePrice: Double?,
    ): Decision {
        if (!enabled || chosenModel.isBlank()) return Decision.Main(null)
        if (route == null) return Decision.Main("Summary model $chosenModel is unavailable; summarizing with ${main.model}.")
        if (route.id == main.id && route.model == main.model) return Decision.Main(null)
        if (mainPrice != null && routePrice != null && routePrice > mainPrice)
            return Decision.Main("${route.model} costs more than ${main.model}; summarizing with ${main.model}.")
        return Decision.Use("Summarizing with ${route.model}")
    }
}
