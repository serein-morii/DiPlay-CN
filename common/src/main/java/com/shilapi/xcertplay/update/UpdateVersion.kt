package com.shilapi.xcertplay.update

internal object UpdateVersion {
    private val VERSION = Regex("(\\d+)\\.(\\d+)\\.(\\d+)(?:\\.(\\d+))?")

    internal fun parse(value: String): Triple<Int, Int, Int>? {
        // tag_name comes from the GitHub API. A field wider than Int would throw in toInt().
        if (components(value) == null || cnRevision(value) == null) return null
        val match = VERSION.find(value) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val patch = match.groupValues[3].toIntOrNull() ?: return null
        return Triple(major, minor, patch)
    }

    internal fun isNewer(remote: String, installed: String): Boolean {
        val target = components(remote) ?: return false
        val revision = cnRevision(remote) ?: return false
        val current = components(installed) ?: return true
        for (index in target.indices) {
            if (target[index] != current[index]) return target[index] > current[index]
        }
        // CN releases share the upstream patch number. Compare their own revision as well.
        return revision > (cnRevision(installed) ?: return false)
    }

    private fun components(value: String): List<Int>? = VERSION.find(value)?.groupValues?.let { parts ->
        (1..4).map { parts[it].toIntOrNull() ?: if (parts[it].isEmpty()) 0 else return null }
    }

    private fun cnRevision(value: String): Int? =
        Regex("-cn\\.(\\d+)(?:$|[^\\d])").find(value)?.groupValues?.get(1).orEmpty().ifEmpty { "0" }.toIntOrNull()
}
