package com.shilapi.xcertplay

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.content.Intent
import android.os.Looper
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf

/** Compact/full and RTL screenshots of the Permissions page at 1.5x text size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], shadows = [AdaptiveSettingsUiTest.HotspotSearchProbe::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PermissionsPageScreenshotsTest {
    @Test fun permissionsPageRendersAtLargeFontsInThreeLayouts() {
        val activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        DiPlayActivity::class.java.getDeclaredField("settingsCategory").apply { isAccessible = true }
            .set(activity, SettingsCategory.PERMISSIONS)
        // Cards get their spacing rhythm only on the settings page.
        DiPlayActivity::class.java.getDeclaredField("page").apply { isAccessible = true }.set(activity, "settings")
        try {
            for ((filename, widthDp, language) in listOf(
                Triple("compact-ja", 320, "ja-JP"),
                Triple("full-en", 960, "en-US"),
                Triple("compact-ar-rtl", 320, "ar-SA"),
            )) {
                val locale = Locale.forLanguageTag(language)
                val config = Configuration(activity.resources.configuration).apply {
                    fontScale = 1.5f
                    setLocale(locale)
                    setLayoutDirection(locale)
                }
                @Suppress("DEPRECATION")
                activity.resources.updateConfiguration(config, activity.resources.displayMetrics)
                val page = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = if (language.startsWith("ar")) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                }
                val probe = AdaptiveSettingsUiTest.HotspotSearchProbe
                probe.workers.clear()
                probe.entered = CountDownLatch(1)
                DiPlayActivity::class.java.getDeclaredMethod("permissionsSettings", LinearLayout::class.java)
                    .apply { isAccessible = true }.invoke(activity, page)
                // Capture the settled page: the ADB line is filled in by a worker.
                assertTrue(probe.entered.await(10, TimeUnit.SECONDS))
                probe.workers.forEach { it.join(10_000) }
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue(allViews(page).filterIsInstance<TextView>().any {
                    it.text.toString() == activity.getString(R.string.settings_permission_grant_adb)
                })
                val width = (widthDp * activity.resources.displayMetrics.density).toInt()
                page.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                page.layout(0, 0, width, page.measuredHeight)
                val bitmap = Bitmap.createBitmap(width, page.measuredHeight, Bitmap.Config.ARGB_8888)
                try {
                    page.draw(Canvas(bitmap))
                    val directory = File("build/reports/permissions-page-ui").apply { mkdirs() }
                    FileOutputStream(File(directory, "$filename.png")).use { output ->
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            activity.finish()
        }
    }

    // The whole screen as a driver sees it: Overview with its Permissions link, then the page itself.
    @Test
    @Config(qualifiers = "en-w1000dp-h700dp")
    fun settingsScreenLinksToPermissions() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), DiPlayActivity::class.java).putExtra("page", "settings")).setup()
        val screen = controller.get()
        try {
            capture(screen, "settings-overview")
            val probe = AdaptiveSettingsUiTest.HotspotSearchProbe
            probe.workers.clear()
            probe.entered = CountDownLatch(1)
            allViews(screen.window.decorView).first {
                it.contentDescription == screen.getString(R.string.settings_open_category,
                    screen.getString(R.string.settings_permissions))
            }.performClick()
            assertTrue(probe.entered.await(10, TimeUnit.SECONDS))
            probe.workers.forEach { it.join(10_000) }
            shadowOf(Looper.getMainLooper()).idle()
            capture(screen, "settings-permissions")
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun capture(screen: DiPlayActivity, filename: String) {
        val root = screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val metrics = screen.resources.displayMetrics
        root.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
        shadowOf(Looper.getMainLooper()).idle()
        val bitmap = Bitmap.createBitmap(metrics.widthPixels, metrics.heightPixels, Bitmap.Config.ARGB_8888)
        try {
            screen.window.decorView.draw(Canvas(bitmap))
            val directory = File("build/reports/permissions-page-ui").apply { mkdirs() }
            FileOutputStream(File(directory, "$filename.png")).use { output ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun allViews(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(allViews(view.getChildAt(i)))
    }
}
