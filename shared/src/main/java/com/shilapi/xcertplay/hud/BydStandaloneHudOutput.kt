package com.shilapi.xcertplay.hud

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.util.Log
import com.shilapi.xcertplay.DiLink51Firmware
import java.security.MessageDigest

/** Ordinary-app IPC to the real stock receiver. No shell, local socket or permission grant. */
internal class BydStandaloneHudOutput private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("byd_standalone_hud", Context.MODE_PRIVATE)
    private val session = BydStandaloneSession(
        send = { packet ->
            app.sendBroadcast(Intent("byd.hud.NAVIGATION").setComponent(TARGET)
                .putExtra("normal", packet).addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
            Log.d(TAG, "dispatch uid=${Process.myUid()} bytes=${packet.split(',').size}")
        },
        rememberPendingClear = { pending ->
            check(prefs.edit().putBoolean("pending_clear", pending).commit()) { "Cannot persist HUD cleanup" }
        },
        needsRecovery = prefs.getBoolean("pending_clear", false),
    )

    init {
        Log.i(TAG, "Standalone navigation ready uid=${Process.myUid()} helper=none")
        // Retain the journal if dispatch fails; the next scheduled tick retries.
        runCatching { session.clear() }.onFailure { Log.w(TAG, "Startup clear will retry", it) }
    }

    fun update(icon: Int, exit: Int, distanceMeters: Int, road: String) =
        session.update(icon, exit, distanceMeters, road)
    fun showText(text: String) = session.showText(text)
    fun clear() = session.clear()

    companion object {
        private const val TAG = "BYD-Standalone-Live"
        const val RECEIVER_PACKAGE = "com.byd.clusterdebug"
        private val TARGET = ComponentName(RECEIVER_PACKAGE, "com.byd.clusterdebug.BroadcastReceiverCAN")
        @Volatile var syntheticHold = false

        fun create(context: Context): BydStandaloneHudOutput? =
            if (available(context)) BydStandaloneHudOutput(context) else null

        fun diagnostics(context: Context): String = buildString {
            appendLine("standaloneHudAvailable=${available(context)} sdk=${Build.VERSION.SDK_INT}")
            if (DiLink51Firmware.hudReceiverNeedsOptIn()) {
                appendLine("directHud=${BydOutputSettings.directHud(context)} receiverVerified=${supported(context)}")
            }
            appendLine("firmware=${Build.FINGERPRINT}")
            // The receiver only exists on the inspected Android 13 firmware; signingInfo needs API 28.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return@buildString
            runCatching {
                val info = context.packageManager.getPackageInfo(TARGET.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val receiver = context.packageManager.getReceiverInfo(TARGET, 0)
                appendLine("receiver=${TARGET.flattenToString()} version=${info.longVersionCode} system=${(info.applicationInfo?.flags?.and(ApplicationInfo.FLAG_SYSTEM) ?: 0) != 0}")
                appendLine("receiverEnabled=${receiver.enabled} exported=${receiver.exported} permission=${receiver.permission}")
                info.signingInfo?.apkContentsSigners?.forEach { signer ->
                    appendLine("signerSha256=" + MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
                        .joinToString("") { "%02x".format(it.toInt() and 255) })
                }
            }.onFailure { appendLine("receiverMetadataUnavailable=${it.javaClass.simpleName}") }
        }

        /** [supported], and turned on by the driver where the firmware needs that. */
        fun available(context: Context): Boolean =
            BydOutputSettings.standaloneHudAllowed(context) && supported(context)

        /** Only on the DiLink 5.1 builds listed for the receiver, and only with the verified receiver installed. */
        fun supported(context: Context): Boolean = DiLink51Firmware.hudReceiverSupported() && receiverCheck(context)

        /**
         * The app and the installed receiver. Tests replace this, as they cannot install a receiver signed with
         * the stock certificate; the firmware lists above stay in force for them.
         */
        @Volatile internal var receiverCheck: (Context) -> Boolean = ::verifiedReceiver

        /** Production and diagnostic packages only, with the stock receiver's version, flags and certificate. */
        private fun verifiedReceiver(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            if (context.packageName !in setOf(
                    "com.andrerinas.headunitrevived", "com.shihab.diplay",
                    "com.andrerinas.headunitrevived.bydhudtest", "com.shihab.diplay.hudtest",
                    "com.shihab.diplay.cn")) return false
                return runCatching {
                val manager = context.packageManager
                val info = manager.getPackageInfo(TARGET.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val receiver = manager.getReceiverInfo(TARGET, 0)
                val signers = info.signingInfo?.apkContentsSigners ?: return false
                info.longVersionCode == 10601004L &&
                    info.applicationInfo!!.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                    receiver.enabled && receiver.exported && receiver.permission.isNullOrEmpty() &&
                    signers.size == 1 && MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray())
                        .joinToString("") { "%02x".format(it.toInt() and 255) } ==
                        "efe3ca8ada0d10c655c3df9910ad2ebc121a47d9a6358434eb24074309933efc"
            }.getOrDefault(false)
        }
    }
}
