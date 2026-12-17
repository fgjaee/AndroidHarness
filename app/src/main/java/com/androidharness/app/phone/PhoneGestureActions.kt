package com.androidharness.app.phone

/** Keep physical pinch names backward-compatible while accepting unambiguous zoom intents. */
internal fun normalizePhoneAction(action: String): String = when (action) {
    "zoom_in" -> "pinch_out"
    "zoom_out" -> "pinch_in"
    else -> action
}
