package com.shilapi.xcertplay.compat

import android.os.Build
import java.lang.reflect.Method

/**
 * Lifts Android 9 and 10's non-SDK checks for named members only.
 *
 * VMRuntime.setHiddenApiExemptions replaces the whole list, so the prefixes of every caller are kept here
 * and always passed together: a second caller must not take away the first one's members. An exemption
 * lasts for the process's life and DiPlay's process also runs CarPlay, so each caller names the exact
 * members it calls and nothing wider.
 */
internal object HiddenApiExemptions {
    private val granted = linkedSetOf<String>()

    /**
     * Adds [prefixes] to this process's exemptions. False when this Android has no such list (before 9,
     * after 10) or the call failed; the exemptions granted before stay as they were then.
     */
    @Synchronized
    fun add(
        prefixes: Array<String>,
        sdk: Int = Build.VERSION.SDK_INT,
        apply: (Array<String>) -> Unit = ::setExemptions,
    ): Boolean {
        if (sdk !in Build.VERSION_CODES.P..Build.VERSION_CODES.Q) return false
        if (granted.containsAll(prefixes.asList())) return true
        val next = LinkedHashSet(granted).apply { addAll(prefixes) }
        if (runCatching { apply(next.toTypedArray()) }.isFailure) return false
        granted.clear()
        granted.addAll(next)
        return true
    }

    /** For tests: the prefixes this process holds now. */
    @Synchronized
    internal fun current(): List<String> = granted.toList()

    @Synchronized
    internal fun resetForTest() = granted.clear()

    /** Meta-reflection reaches VMRuntime.setHiddenApiExemptions on Android 9 and 10 only. */
    private fun setExemptions(prefixes: Array<String>) {
        val forName = Class::class.java.getDeclaredMethod("forName", String::class.java)
        val getDeclaredMethod = Class::class.java.getDeclaredMethod(
            "getDeclaredMethod", String::class.java, arrayOf<Class<*>>()::class.java)
        val vmRuntime = forName.invoke(null, "dalvik.system.VMRuntime") as Class<*>
        val getRuntime = getDeclaredMethod.invoke(vmRuntime, "getRuntime", null) as Method
        val setExemptions = getDeclaredMethod.invoke(
            vmRuntime, "setHiddenApiExemptions", arrayOf<Class<*>>(Array<String>::class.java)) as Method
        setExemptions.invoke(getRuntime.invoke(null), prefixes)
    }
}
