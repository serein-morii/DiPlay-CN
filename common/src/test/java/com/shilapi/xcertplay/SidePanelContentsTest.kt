package com.shilapi.xcertplay

import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.shilapi.xcertplay.panel.TilePalette
import java.time.Duration
import java.util.concurrent.ExecutorService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Every session builds the hidden side panel view; its tiles are composed only once the panel opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@LooperMode(LooperMode.Mode.PAUSED)
class SidePanelContentsTest {
    private lateinit var activity: CarPlayHostActivity
    private lateinit var panel: LinearLayout

    @Before fun setup() {
        activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        panel = call("buildSidePanel") as LinearLayout
        set("sidePanel", panel)
    }

    @After fun cleanup() {
        (get("mainHandler") as Handler).removeCallbacksAndMessages(null)
        (get("teardownExecutor") as ExecutorService).shutdownNow()
        (get("airPlayCommandExecutor") as ExecutorService).shutdownNow()
    }

    @Test fun aHostThatNeverOpensThePanelComposesNoTiles() {
        call("resetSidePanel")
        assertEquals(0, panel.childCount)
        assertNull(get("sidePanelCompose"))
        assertNull(get("sidePanelModel"))
    }

    @Test fun theTilesAreBuiltOnceWhenThePanelFirstOpens() {
        call("ensureSidePanelContents")
        call("ensureSidePanelContents")
        assertEquals(1, panel.childCount)
        assertTrue(panel.getChildAt(0) is ComposeView)
        assertNotNull(get("sidePanelModel"))
    }

    @Test fun aDayNightChangeRepaintsTheComposedTiles() {
        set("appNight", true)
        call("ensureSidePanelContents")
        val night = palette()
        set("appNight", false)
        call("repaintSidePanel")
        val day = palette()
        assertNotEquals(night, day)
        assertEquals(Color(DiPlayPalette.of(false).overlayPrimaryText), day.primary)
    }

    @Test fun aSidewaysDragFromTheEdgeFacingCarPlayStillMovesThePanelOverItsTiles() {
        showComposedPanel()
        val edge = dp(10).toFloat()
        val down = SystemClock.uptimeMillis()
        assertTrue(touch(down, MotionEvent.ACTION_DOWN, edge, 300f))
        // The tiles keep the touch until it is a drag across the edge; the touch already shows the edge's grip.
        assertNull(get("sidePanelDrag"))
        assertTrue((get("mainHandler") as Handler).hasCallbacks(get("sidePanelGripFade") as Runnable))
        touch(down, MotionEvent.ACTION_MOVE, edge + dp(40), 302f)
        assertNotNull("the edge drag must reach onSidePanelTouch through the tiles", get("sidePanelDrag"))
        touch(down, MotionEvent.ACTION_MOVE, edge + dp(80), 302f)
        assertEquals(PANEL_LEFT + dp(80), (panel.layoutParams as FrameLayout.LayoutParams).leftMargin)
        touch(down, MotionEvent.ACTION_CANCEL, edge + dp(80), 302f)
        assertNull(get("sidePanelDrag"))
    }

    @Test fun tilesKeepTapsScrollsAndDragsAwayFromThatEdge() {
        showComposedPanel()
        val slop = ViewConfiguration.get(activity).scaledTouchSlop
        // A tap at the edge stays with the tiles.
        var down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, dp(10).toFloat(), 300f)
        touch(down, MotionEvent.ACTION_UP, dp(10).toFloat(), 300f)
        assertNull(get("sidePanelDrag"))
        // A scroll that starts at the edge stays with the tiles.
        down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, dp(10).toFloat(), 300f)
        touch(down, MotionEvent.ACTION_MOVE, dp(10).toFloat(), 300f + slop * 4)
        touch(down, MotionEvent.ACTION_MOVE, dp(10).toFloat() + slop * 6, 300f + slop * 4)
        touch(down, MotionEvent.ACTION_UP, dp(10).toFloat() + slop * 6, 300f + slop * 4)
        assertNull(get("sidePanelDrag"))
        // A sideways drag in the middle of the panel is not an edge drag.
        down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, dp(150).toFloat(), 300f)
        touch(down, MotionEvent.ACTION_MOVE, dp(190).toFloat(), 300f)
        assertNull(get("sidePanelDrag"))
        touch(down, MotionEvent.ACTION_UP, dp(190).toFloat(), 300f)
        assertEquals(PANEL_LEFT, (panel.layoutParams as FrameLayout.LayoutParams).leftMargin)
    }

    /**
     * The panel as a driver has it once it opened: tiles composed and laid out, on the right of the screen with
     * the edge facing CarPlay on its left. The host here is never created, so the tiles get a started window.
     */
    private fun showComposedPanel() {
        call("ensureSidePanelContents")
        val window = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        (get("sidePanelCompose") as ComposeView).apply {
            setViewTreeLifecycleOwner(window)
            setViewTreeViewModelStoreOwner(window)
            setViewTreeSavedStateRegistryOwner(window)
        }
        set("sidePanelScreen", RectF(0f, 0f, PANEL_LEFT + dp(300).toFloat(), dp(400).toFloat()))
        set("sidePanelEdge", Gravity.START)
        window.setContentView(panel, FrameLayout.LayoutParams(dp(300), dp(400), Gravity.TOP or Gravity.LEFT)
            .apply { leftMargin = PANEL_LEFT })
        panel.visibility = android.view.View.VISIBLE
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)) }
        // The composed tiles take a touch anywhere on them; that is why the panel's edge drag needs its intercept.
        val tiles = get("sidePanelCompose") as ComposeView
        val now = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL).forEach { action ->
            val event = MotionEvent.obtain(now, now, action, dp(150).toFloat(), 300f, 0)
            val taken = tiles.dispatchTouchEvent(event)
            event.recycle()
            if (action == MotionEvent.ACTION_DOWN) assertTrue("the tiles must be composed and laid out", taken)
        }
    }

    private fun touch(down: Long, action: Int, x: Float, y: Float): Boolean {
        val event = MotionEvent.obtain(down, down + 16, action, x, y, 0)
        return try { panel.dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    @Suppress("UNCHECKED_CAST")
    private fun palette(): TilePalette = (get("sidePanelTilePalette") as MutableState<TilePalette?>).value!!

    private fun call(name: String): Any? = activity.javaClass.getDeclaredMethod(name)
        .apply { isAccessible = true }.invoke(activity)

    private fun get(name: String): Any? = activity.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(activity)

    private fun set(name: String, value: Any?) {
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(activity, value)
    }

    private companion object {
        const val PANEL_LEFT = 600
    }
}
