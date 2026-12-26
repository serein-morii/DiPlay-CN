package com.shilapi.xcertplay

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.update.UpdateRelease
import com.shilapi.xcertplay.update.UpdateReleaseNotes
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** One native-graphics sandbox for the About update row, separate from the behaviour tests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpdateRowScreenshotsTest {
    // The shape and length of a real release body: only its first paragraph reaches the screen.
    private val releaseBody = """
        # DiPlay 0.2.23 — notes

        Public preview for compatible BYD Android head units. Android 7.0+ (API 24); on Android 7.0–8.1, wired CarPlay is confirmed on one car and wireless still needs vehicle testing. This update fixes wireless CarPlay over the car hotspot on **DiLink 3.0 and 4.0** and music playing too fast, makes USB voice recordings work, has the CarPlay screen and Home say why a connection fails, adds Korean and Turkish, and hardens DiPlay against bad input from other devices and apps. [#936](https://github.com/serein-morii/DiPlay-CN/pull/936)

        ## Highlights

        - Wireless CarPlay over the car hotspot connects again.
    """.trimIndent()

    private data class Case(val name: String, val widthDp: Int, val language: String, val ready: Boolean)

    @Test fun updateRowFitsLargeFontsInCompactFullAndRtlLayouts() {
        val activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        // Match mobile's manifest; this library's test manifest does not declare RTL support.
        activity.applicationInfo.flags = activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        // Cards get the shared Settings spacing only on the Settings page.
        ReflectionHelpers.setField(activity, "page", "settings")
        val release = UpdateRelease(
            tagName = "v0.2.23-cn.1",
            apkName = "DiPlay-cn-v0.2.23-cn.1.apk",
            apkUrl = "https://github.com/serein-morii/DiPlay-CN/releases/download/v0.2.23-cn.1/DiPlay-cn-v0.2.23-cn.1.apk",
            checksumsUrl = "https://github.com/serein-morii/DiPlay-CN/releases/download/v0.2.23-cn.1/SHA256SUMS.txt",
            releaseNotes = UpdateReleaseNotes.summary(releaseBody),
        )
        assertTrue(release.releaseNotes.length in 400..UpdateReleaseNotes.MAXIMUM_CHARACTERS)
        try {
            for (case in listOf(
                Case("available-compact-en", 320, "en-US", ready = false),
                Case("available-full-en", 960, "en-US", ready = false),
                Case("ready-compact-en", 320, "en-US", ready = true),
                Case("ready-full-en", 960, "en-US", ready = true),
                Case("available-compact-ar-rtl", 320, "ar-SA", ready = false),
            )) {
                val locale = Locale.forLanguageTag(case.language)
                val configuration = Configuration(activity.resources.configuration).apply {
                    fontScale = 1.5f
                    densityDpi = 320
                    setLocale(locale)
                    setLayoutDirection(locale)
                }
                @Suppress("DEPRECATION")
                activity.resources.updateConfiguration(configuration, activity.resources.displayMetrics)
                // Available: the release the background check saved. Ready: a finished, verified download.
                setStage(activity, if (case.ready) "READY" else "IDLE")
                ReflectionHelpers.setField(activity, "availableUpdate", release)
                ReflectionHelpers.setField(activity, "updateRelease", if (case.ready) release else null)
                ReflectionHelpers.setField(activity, "updateSavedPath",
                    if (case.ready) "/storage/emulated/0/Download/DiPlay-cn-v0.2.23-cn.1.apk" else null)

                val content = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = configuration.layoutDirection
                }
                DiPlayActivity::class.java.getDeclaredMethod("about", LinearLayout::class.java)
                    .apply { isAccessible = true }
                    .invoke(activity, content)
                val card = (0 until content.childCount).map(content::getChildAt).first { it is LinearLayout } as ViewGroup
                val width = (case.widthDp * activity.resources.displayMetrics.density).toInt()
                content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                content.layout(0, 0, width, content.measuredHeight)

                val texts = descendants(card).filterIsInstance<TextView>().filter { it !is Switch }.toList()
                val shown = texts.map { it.text.toString() }
                assertTrue(case.name, activity.getString(R.string.update_latest_version, "v0.2.23-cn.1") in shown)
                assertTrue(case.name, release.releaseNotes in shown)
                assertTrue(case.name, activity.getString(R.string.update_check) in shown)
                assertEquals(case.name, case.ready, activity.getString(R.string.update_install, "v0.2.23-cn.1") in shown)
                assertEquals(case.name, !case.ready, activity.getString(R.string.update_download) in shown)
                for (text in texts) {
                    val layout = text.layout ?: error("Missing text layout: ${text.text}")
                    assertTrue(text.text.toString(), layout.lineCount > 0)
                    assertEquals(text.text.toString(), text.text.length, layout.getLineEnd(layout.lineCount - 1))
                    for (line in 0 until layout.lineCount) assertEquals(text.text.toString(), 0, layout.getEllipsisCount(line))
                    assertTrue(text.text.toString(),
                        text.height >= layout.height + text.compoundPaddingTop + text.compoundPaddingBottom)
                }
                // Every button keeps the Settings minimum height, however long its translation is.
                val minimumButtonHeight = (60 * activity.resources.displayMetrics.density).toInt()
                for (button in texts.filterIsInstance<Button>()) {
                    assertTrue(button.text.toString(), button.height >= minimumButtonHeight)
                    assertEquals(button.text.toString(), card.width - card.paddingLeft - card.paddingRight, button.width)
                }

                val bitmap = Bitmap.createBitmap(card.width, card.height, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(DiPlayPalette.DARK.background)
                    card.draw(canvas)
                    val folder = File("build/reports/update-row-ui").apply { mkdirs() }
                    FileOutputStream(File(folder, "${case.name}.png")).use {
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            activity.finish()
        }
    }

    private fun setStage(activity: DiPlayActivity, name: String) {
        val stage = DiPlayActivity::class.java.getDeclaredField("updateStage").apply { isAccessible = true }
        stage.set(activity, stage.type.enumConstants!!.single { it.toString() == name })
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }
}
