package com.androidharness.app.phone

/** Replay only an exact, approved chain of visible resource IDs. No recorded text or coordinates. */
internal data class PhonePlan(val apps: Set<String>, val steps: List<Pair<String,String>>) {
    companion object {
        private val pkg = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
        private val id = Regex("[A-Za-z_][A-Za-z0-9_]{0,79}")
        fun parse(packages: String, route: String): PhonePlan? {
            val apps = packages.split(',').map { it.trim() }.toSet()
            if (apps.size !in 1..6 || apps.any { it.length > 150 || !pkg.matches(it) }) return null
            if (route.isEmpty()) return PhonePlan(apps, emptyList())
            val ids = route.split('>')
            if (apps.size != 1 || ids.size !in 2..13 || ids.distinct().size != ids.size ||
                ids.any { !id.matches(it) }) return null
            return PhonePlan(apps, ids.zipWithNext())
        }
    }
    fun permits(actual: String?, expected: String?, interrupted: Boolean) =
        !interrupted && actual != null && actual == expected && actual in apps
}
