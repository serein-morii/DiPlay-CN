package com.shilapi.xcertplay.panel

import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.BydPanelRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * The composed panel itself: what a driver sees after a refresh tick and after removing every tile.
 * The composition runs on its own recomposer and frame clock, so a recomposition happens exactly when a
 * test sends a frame, whatever an earlier test in the same JVM left in Compose's shared main-thread clock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@LooperMode(LooperMode.Mode.PAUSED)
class SidePanelTilesRefreshTest {
    private lateinit var activity: ComponentActivity
    private lateinit var compose: ComposeView
    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(Dispatchers.Unconfined + clock + Job())
    private val recomposer = Recomposer(scope.coroutineContext)

    @Before fun setup() {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
    }

    @After fun cleanup() {
        recomposer.cancel()
        scope.cancel()
        synchronized(repositoryField("lock")) {
            (repositoryField("values") as MutableMap<*, *>).clear()
            (repositoryField("valueMillis") as MutableMap<*, *>).clear()
        }
    }

    @Test fun theHeroTileShowsTheNewValueAfterARefreshLikeTheTilesBelowIt() {
        val model = SidePanelModel(listOf(SidePanelWidget("soc", TileSize.WIDE), SidePanelWidget("evRange", TileSize.WIDE)))
        record("soc", 50.0)
        record("evRange", 300.0)
        show(model)
        assertTrue(texts().toString(), "50%" in texts())
        assertTrue(texts().toString(), "300 km" in texts())

        record("soc", 80.0)
        record("evRange", 400.0)
        model.refreshTheme() // the same revision bump the host's refresh tick makes
        frame()

        assertTrue("the tile below the hero shows the new value: ${texts()}", "400 km" in texts())
        assertTrue("the hero (first tile) must not keep its first value: ${texts()}", "80%" in texts())
    }

    @Test fun aPanelWithEveryTileRemovedStaysInTheEditorSoTilesCanBeAddedBack() {
        val model = SidePanelModel(listOf(SidePanelWidget("soc", TileSize.WIDE)))
        model.startEditing()
        show(model)
        val title = activity.getString(R.string.panel_tile_soc)
        assertTrue(texts().toString(), title in texts())

        model.remove("soc")
        model.stopEditing() // "Done" with nothing left on the panel
        frame()

        assertFalse("the removed tile is gone: ${texts()}", title in texts())
        val done = activity.getString(R.string.panel_done)
        assertTrue("an empty panel has no tile to long-press; the editor's + must stay: ${texts()}", done in texts())
        assertTrue(texts().toString(), "+" in texts())
    }

    private fun show(model: SidePanelModel) {
        compose = ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent { SidePanelPanel(model, palette) }
        }
        activity.setContentView(compose)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun frame() {
        repeat(3) {
            Snapshot.sendApplyNotifications()
            clock.sendFrame(System.nanoTime())
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun texts(): List<String> {
        val root = (compose.getChildAt(0) as RootForTest).semanticsOwner.unmergedRootSemanticsNode
        val found = ArrayList<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { found += it.text }
            node.children.forEach(::walk)
        }
        walk(root)
        return found
    }

    @Suppress("UNCHECKED_CAST")
    private fun record(id: String, value: Double) {
        synchronized(repositoryField("lock")) {
            (repositoryField("values") as MutableMap<String, Double>)[id] = value
            (repositoryField("valueMillis") as MutableMap<String, Long>)[id] = SystemClock.elapsedRealtime()
        }
    }

    private fun repositoryField(name: String): Any = BydPanelRepository::class.java.getDeclaredField(name)
        .apply { isAccessible = true }.get(null)

    private val palette = TilePalette(
        secondary = Color.Gray, primary = Color.White, accent = Color.Cyan, warn = Color.Red,
        good = Color.Green, tile = Color.DarkGray, tileEdit = Color.Black, tileBorder = Color.LightGray,
    )
}
