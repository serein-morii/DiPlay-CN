package com.shilapi.xcertplay

import android.app.Activity
import android.content.Intent
import android.util.Log

/**
 * Shows the car's own home screen for the Car home button in DiPlay's header.
 *
 * Without FLAG_ACTIVITY_NEW_TASK, Android adds a home screen that is not declared singleTask to DiPlay's own task.
 * Two head units (Android 9 in #610, Android 10 in #1408) refused such a start with IllegalStateException "Can't
 * change activity type once set", and the uncaught exception closed DiPlay. The car icon in CarPlay already starts the
 * home screen with the flag. If the head unit still refuses, DiPlay goes to the back, so the button leaves it anyway.
 */
internal object CarHomeStart {
    private const val TAG = "DiPlay"
    @Volatile private var lastRefusal: String? = null

    fun open(activity: Activity) {
        try {
            activity.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (refused: RuntimeException) {
            val movedToBack = runCatching { activity.moveTaskToBack(true) }.getOrDefault(false)
            Log.w(TAG, "car home screen did not open; DiPlay movedToBack=$movedToBack", refused)
            // The message can name the car's home screen app, so the report gets only the exception's class.
            lastRefusal = "Car home button: last refused atEpochMs=${System.currentTimeMillis()} " +
                "failureClass=${refused.javaClass.simpleName} movedToBack=$movedToBack"
        }
    }

    /** One diagnostic-report line, or null while no start has been refused since the app process started. */
    fun report(): String? = lastRefusal

    internal fun reset() {
        lastRefusal = null
    }
}
