package com.shilapi.xcertplay

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Parcelable
import android.util.SparseArray
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistryController
import com.shilapi.xcertplay.airplay.*
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.*
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import org.junit.After
import android.app.AlertDialog
import android.os.Looper
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedConstruction
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.android.util.concurrent.PausedExecutorService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayHostSettingsTest {
    private lateinit var activity: CarPlayHostActivity
    private lateinit var controllers: MockedConstruction<CarPlayController>

    @Before fun setUp() {
        activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        controllers = mockConstruction(CarPlayController::class.java)
        (field("teardownExecutor") as ExecutorService).shutdownNow()
        setField("teardownExecutor", PausedExecutorService())
        (field("iconExecutor") as ExecutorService).shutdownNow()
        setField("iconExecutor", PausedExecutorService())
        setField("airPlayIdentity", AirPlayIdentity.generate())
        val sizeClass = Class.forName("com.shilapi.xcertplay.CarPlayHostActivity\$DisplaySize")
        val size = sizeClass.getDeclaredConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.newInstance(1920, 990)
        setField("activeDisplaySize", size)
        CarPlayBackgroundSession::class.java.getDeclaredField("owner").apply { isAccessible = true }
            .set(CarPlayBackgroundSession, activity)
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.USB_CH341)
        AirPlayPersistence.saveWirelessHotspotMode(activity, WirelessHotspotMode.WIFI_P2P)
        invoke("loadPersistedSettings")
        invoke("buildContentView")
    }

    @After fun tearDown() {
        (field("shuttingDown") as AtomicBoolean).set(true)
        (field("mainHandler") as Handler).removeCallbacksAndMessages(null)
        (field("teardownExecutor") as ExecutorService).shutdownNow()
        (field("airPlayCommandExecutor") as ExecutorService).shutdownNow()
        (field("iconExecutor") as ExecutorService).shutdownNow()
        AirPlayPersistence.clearCustomAirPlayIcon(activity)
        CarPlayBackgroundSession.clear()
        controllers.close()
    }

    @Test
    @Config(sdk = [28, 29, 32])
    fun callPopupSwitchRequiresBydAndAndroid10() {
        val description = activity.getString(R.string.settings_hide_byd_call_popup_description)
        setField("overlayMenuCategoryKey", "display")
        assertFalse(CarHotspotSetup.isBydHeadUnit(activity))
        val otherMenu = invoke("buildSettingsMenu") as View
        assertFalse(views(otherMenu).filterIsInstance<Switch>().any { it.contentDescription == description })
        installBydSettingsApp()
        assertTrue(CarHotspotSetup.isBydHeadUnit(activity))
        val bydMenu = invoke("buildSettingsMenu") as View
        assertEquals(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
            views(bydMenu).filterIsInstance<Switch>().any { it.contentDescription == description })
    }

    @Test
    @Config(sdk = [28])
    fun wifiDirectStaysAChoiceBeforeAndroid10() {
        // Wi-Fi Direct starts on Android 9 and earlier since 2db15060, and Settings offers it there.
        val menu = invoke("buildSettingsMenu") as View
        val modes = views(menu).filterIsInstance<RadioButton>().filter { it.tag is WirelessHotspotMode }.toList()
        assertEquals(listOf(WirelessHotspotMode.MANUAL, WirelessHotspotMode.WIFI_P2P, WirelessHotspotMode.EXISTING_WIFI),
            modes.map { it.tag })
        assertTrue(modes.single { it.tag == WirelessHotspotMode.WIFI_P2P }.isChecked)
        assertFalse(views(menu).filterIsInstance<TextView>().any { it.text.contains("LocalOnlyHotspot") })
    }

    @Test fun disabledGesturePersistsAndDoesNotOpenTheMenu() {
        AirPlayPersistence.saveSettingsGestureFingers(activity, 0)
        invoke("loadPersistedSettings")
        assertEquals(0, AirPlayPersistence.loadSettingsGestureFingers(activity))
        for (fingers in 2..4) {
            gesture(fingers)
            assertFalse(field("menuOpen") as Boolean)
            assertFalse(field("gestureSequenceActive") as Boolean)
        }
        invoke("openSettingsMenu")
        val button = views(menu()).filterIsInstance<Button>()
            .first { it.text == activity.getString(R.string.settings_gesture_disabled_action) }
        button.performClick()
        assertEquals(2, field("gestureFingerCount"))
        invoke("cancelSettingsEdits")
        assertEquals(0, field("gestureFingerCount"))
    }

    @Test fun menuStaysCenteredAndUsesAvailableWidthAcrossWindowSizes() {
        invoke("openSettingsMenu")
        val overlay = menu() as ViewGroup
        val panel = overlay.getChildAt(0)
        val density = activity.resources.displayMetrics.density
        for (widthDp in listOf(320, 600, 1024, 1600)) {
            val width = (widthDp * density + 0.5f).toInt()
            val height = (480 * density + 0.5f).toInt()
            repeat(3) {
                overlay.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                overlay.layout(0, 0, width, height)
            }
            val expected = (minOf(880, widthDp - 48) * density + 0.5f).toInt()
            assertEquals("width=$widthDp", expected, panel.width)
            assertTrue("width=$widthDp", kotlin.math.abs(panel.left - (width - panel.right)) <= 1)
            assertTrue("The floating sheet needs space above it", panel.top > 0)
            assertTrue("The floating sheet needs space below it", panel.bottom < height)
            val title = views(panel).filterIsInstance<TextView>()
                .first { it.text == activity.getString(R.string.carplay_settings) }
            assertNotNull(title)
            assertInsidePanel(fullSettingsButton(), panel)
            assertInsidePanel(saveButton(), panel)
            assertInsidePanel(exitButton(), panel)
        }
    }

    @Test fun overlayCloseAndExitActionsHaveClearLabelsAndDistinctEmphasis() {
        invoke("openSettingsMenu")
        val close = views(menu()).filterIsInstance<Button>().first {
            it.contentDescription == activity.getString(R.string.discard_changes_and_exit_settings)
        }
        assertEquals(activity.getString(R.string.close), close.text.toString())
        assertEquals(activity.getString(R.string.exit_application), exitButton().text.toString())
        assertEquals(DiPlayPalette.of(field("appNight") as Boolean).overlayDanger,
            exitButton().currentTextColor)
    }

    @Test fun exitStaysInScrollableMorePageAwayFromFixedSave() {
        setField("overlayMenuCategoryKey", "more")
        invoke("openSettingsMenu")
        val contentScroll = field("overlaySettingsContentScroll") as ScrollView
        assertTrue("Exit belongs to the scrollable content", views(contentScroll).contains(exitButton()))
        assertFalse("Save must remain fixed outside the scroll", views(contentScroll).contains(saveButton()))
    }

    @Test fun resizingAnOpenMenuSwitchesBetweenRailAndChips() {
        invoke("openSettingsMenu")
        val overlay = menu() as ViewGroup
        layoutMenu(overlay, 1600, 900)
        assertEquals(2, views(overlay).filterIsInstance<ScrollView>().count())
        views(overlay).first { it.contentDescription == activity.getString(R.string.settings_display) }
            .performClick()
        assertEquals("display", field("overlayMenuCategoryKey"))

        layoutMenu(overlay, 320, 480)
        assertEquals(1, views(overlay).filterIsInstance<ScrollView>().count())
        assertEquals("display", field("overlayMenuCategoryKey"))
        assertInsidePanel(saveButton(), overlay.getChildAt(0))

        layoutMenu(overlay, 1600, 900)
        assertEquals(2, views(overlay).filterIsInstance<ScrollView>().count())
        assertEquals("display", field("overlayMenuCategoryKey"))
    }

    @Test fun narrowDisplayChoicesStackInsteadOfClipping() {
        setField("overlayMenuCategoryKey", "display")
        invoke("openSettingsMenu")
        layoutMenu(menu(), 320, 480)
        val nightModes = views(menu()).filterIsInstance<RadioGroup>()
            .first { it.childCount == CarPlayNightMode.entries.size }
        assertEquals(RadioGroup.VERTICAL, nightModes.orientation)
        assertInsidePanel(nightModes, (menu() as ViewGroup).getChildAt(0))
    }

    @Test fun changingCategoriesResetsTheContentScroll() {
        setField("overlayMenuCategoryKey", "display")
        invoke("openSettingsMenu")
        layoutMenu(menu(), 600, 480)
        val contentScroll = field("overlaySettingsContentScroll") as ScrollView
        contentScroll.scrollTo(0, 120)
        assertTrue(contentScroll.scrollY > 0)

        views(menu()).first { it.contentDescription == activity.getString(R.string.audio) }.performClick()

        assertEquals(0, contentScroll.scrollY)
        assertEquals("sound", field("overlayMenuCategoryKey"))
    }
    @Test fun configuredFingerCountsOpenTheMountedMenuWithoutLeavingCarPlay() {
        assertEquals(3, AirPlayPersistence.loadSettingsGestureFingers(activity))
        for (fingers in 2..4) {
            AirPlayPersistence.saveSettingsGestureFingers(activity, fingers)
            invoke("loadPersistedSettings")
            gesture(fingers)
            assertTrue(field("menuOpen") as Boolean)
            assertEquals(View.VISIBLE, menu().visibility)
            assertNotNull(menu().parent)
            assertEquals(View.GONE, (field("gestureOverlay") as View).visibility)
            assertNull(shadowOf(activity).nextStartedActivity)
            invoke("cancelSettingsEdits")
        }
    }

    @Test fun swipeTargetHomeOpensDiPlaySettingsInsteadOfTheMenu() {
        AirPlayPersistence.saveSwipeOpensFullSettings(activity, true)
        invoke("loadPersistedSettings")
        gesture(3)
        assertFalse(field("menuOpen") as Boolean)
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(DiPlayActivity::class.java.name, started.component!!.className)
        assertEquals("settings", started.getStringExtra("page"))
    }

    @Test
    @Config(qualifiers = "en-w1920dp-h1080dp-mdpi")
    fun wideOverlayMenuKeepsConnectionControlsTappable() {
        invoke("openSettingsMenu")
        val root = menu()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, 1920, 1080)
        val wireless = views(root).filterIsInstance<android.widget.Switch>()
            .first { it.contentDescription == activity.getString(R.string.wireless_carplay_transport) }
        assertTrue(wireless.height > 0)
        assertEquals(View.VISIBLE, wireless.visibility)
        setField("wirelessEnabled", false)
        wireless.isChecked = false
        wireless.performClick()
        assertTrue(field("wirelessEnabled") as Boolean)
        assertTrue(resolutionSlider().width >= 0)
    }

    @Test fun openFullSettingsButtonAlwaysOpensTheHomeSettingsPage() {
        invoke("openSettingsMenu")
        views(menu()).filterIsInstance<Button>()
            .first { it.text == activity.getString(R.string.open_full_settings) }
            .performClick()
        assertFalse(field("menuOpen") as Boolean)
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(DiPlayActivity::class.java.name, started.component!!.className)
        assertEquals("settings", started.getStringExtra("page"))
    }

    @Test fun cancellingTheMenuDiscardsTheSwipeTargetChoice() {
        assertFalse(AirPlayPersistence.loadSwipeOpensFullSettings(activity))
        invoke("openSettingsMenu")
        views(menu()).filterIsInstance<RadioButton>()
            .first { it.text == activity.getString(R.string.settings_swipe_target_full) }
            .performClick()
        assertFalse(AirPlayPersistence.loadSwipeOpensFullSettings(activity))
        invoke("cancelSettingsEdits")
        assertFalse(AirPlayPersistence.loadSwipeOpensFullSettings(activity))
        assertFalse(field("swipeOpensFullSettings") as Boolean)
    }

    @Test fun wrongFingerCountsAndNonDownwardSwipesDoNotOpenTheMenu() {
        for (configured in 2..4) {
            AirPlayPersistence.saveSettingsGestureFingers(activity, configured)
            invoke("loadPersistedSettings")
            for (actual in 2..4) {
                if (actual == configured) continue
                gesture(actual)
                assertFalse(field("menuOpen") as Boolean)
            }
            gesture(configured, x = 1000f, y = 130f)
            assertFalse(field("menuOpen") as Boolean)
            gesture(configured, y = -500f)
            assertFalse(field("menuOpen") as Boolean)
        }
    }

    @Test fun optedInUpwardGestureRevealsBarsWithoutOpeningSettingsAndDownwardGestureKeepsWorking() {
        setField("temporarySystemBarsEnabled", true)
        invoke("applyFullscreenMode")
        gesture(3, y = -500f)
        assertFalse(field("menuOpen") as Boolean)
        assertTrue(field("temporarySystemBarsVisible") as Boolean)
        assertTrue(AirPlayPersistence.loadHideTopBar(activity))
        assertTrue(AirPlayPersistence.loadHideBottomBar(activity))
        gesture(3)
        assertTrue(field("menuOpen") as Boolean)
        assertFalse(field("temporarySystemBarsVisible") as Boolean)
    }

    // 确保分屏衔接不挡住设置手势。
    @Test fun settingsGestureStaysAvailableDuringTheSplitResizeBridge() {
        val bridge = SplitResizeBridge(activity)
        setField("resizeBridge", bridge)
        bridge.show(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)) { false }
        try {
            gesture(3)
            assertTrue(field("menuOpen") as Boolean)
        } finally { bridge.clear() }
    }

    @Test fun newMainStreamClearsTheOldResizeSnapshotWithoutAcceptingOldStreamEvents() {
        val bridge = field("resizeBridge") as SplitResizeBridge
        val waiting = field("projectionWaiting") as ProjectionWaitingView
        val root = bridge.parent as ViewGroup
        assertTrue(root.indexOfChild(waiting) < root.indexOfChild(bridge))
        assertTrue(root.indexOfChild(bridge) < root.indexOfChild(field("gestureOverlay") as View))
        bridge.show(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)) { false }
        setField("resizeTouchSuppressed", true)
        setField("restartGeneration", 1)
        setField("displayTransitions", true)
        fun stream(generation: Int, active: Boolean) {
            activity.javaClass.getDeclaredMethod("onScreenStreamStateChanged", Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
                .invoke(activity, generation, 110, active)
            shadowOf(Looper.getMainLooper()).idle()
        }
        stream(1, true)
        assertEquals(View.GONE, bridge.visibility)
        assertNull(bridge.drawable)
        assertEquals(View.VISIBLE, waiting.visibility)
        stream(0, false)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1_300))
        assertEquals("old bridge deadline and stream callback cannot hide new waiting", View.VISIBLE, waiting.visibility)
        assertTrue(field("resizeTouchSuppressed") as Boolean)
        gesture(3)
        assertTrue("settings gestures still work during the new wait", field("menuOpen") as Boolean)
        stream(1, false)
        assertEquals(View.GONE, waiting.visibility)
    }

    @Test fun declaredViewAreaResizeKeepsTheSessionClusterAndWaitingState() {
        val controller = attachController()
        setField("displayTransitions", true)
        org.mockito.Mockito.`when`(controller.showViewArea(org.mockito.ArgumentMatchers.anyInt())).thenReturn(true)
        val cluster = mock(ClusterMapPresentation::class.java)
        setField("clusterPresentation", cluster)
        val areas = CarPlayViewAreas.build(1920, 990, CarPlayDock.AUTOMATIC, .5f to 1f)!!
        areas.use(areas.indexFor(960, 990, splitScreen = true)!!)
        val display = CarPlaySessionDisplay(1920, 990, 0, true, true, 1920, 990, viewAreas = areas)
        setField("sessionDisplay", display)
        val waiting = field("projectionWaiting") as ProjectionWaitingView
        waiting.presented()
        val texture = mock(android.view.TextureView::class.java)
        org.mockito.Mockito.`when`(texture.bitmap).thenReturn(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        setField("videoView", texture)
        val size = field("activeDisplaySize")!!
        val changed = activity.javaClass.getDeclaredMethod("applyViewArea", size.javaClass, CarPlaySessionDisplay::class.java)
            .apply { isAccessible = true }.invoke(activity, size, display)
        assertEquals(true, changed)
        assertSame(controller, field("controller"))
        assertSame(cluster, field("clusterPresentation"))
        assertEquals(0, field("restartGeneration"))
        assertEquals(View.GONE, waiting.visibility)
        assertEquals(View.VISIBLE, (field("resizeBridge") as SplitResizeBridge).visibility)
        org.mockito.Mockito.verify(controller).showViewArea(areas.current)
        org.mockito.Mockito.verifyNoInteractions(cluster)
        (field("resizeBridge") as SplitResizeBridge).clear()
        setField("clusterPresentation", null)
    }

    // Advanced → Display (experimental) off, the default: a stream start and an area switch behave as on main.
    @Test fun withoutDisplayTransitionsNoWaitingScreenStillFrameOrTouchPause() {
        val controller = attachController()
        org.mockito.Mockito.`when`(controller.showViewArea(org.mockito.ArgumentMatchers.anyInt())).thenReturn(true)
        assertFalse(field("displayTransitions") as Boolean)
        val waiting = field("projectionWaiting") as ProjectionWaitingView
        val bridge = field("resizeBridge") as SplitResizeBridge
        activity.javaClass.getDeclaredMethod("onScreenStreamStateChanged", Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            .invoke(activity, field("restartGeneration"), 110, true)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(110 in (field("activeScreenStreamTypes") as Collection<*>))
        assertEquals(View.GONE, waiting.visibility)
        val areas = CarPlayViewAreas.build(1920, 990, CarPlayDock.AUTOMATIC, .5f to 1f)!!
        areas.use(areas.indexFor(960, 990, splitScreen = true)!!)
        val display = CarPlaySessionDisplay(1920, 990, 0, true, true, 1920, 990, viewAreas = areas)
        setField("sessionDisplay", display)
        val texture = mock(android.view.TextureView::class.java)
        org.mockito.Mockito.`when`(texture.bitmap).thenReturn(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        setField("videoView", texture)
        val size = field("activeDisplaySize")!!
        assertEquals(true, activity.javaClass.getDeclaredMethod("applyViewArea", size.javaClass, CarPlaySessionDisplay::class.java)
            .apply { isAccessible = true }.invoke(activity, size, display))
        org.mockito.Mockito.verify(controller).showViewArea(areas.current)
        assertEquals(View.GONE, bridge.visibility)
        assertFalse(field("resizeTouchSuppressed") as Boolean)
        org.mockito.Mockito.verify(controller, org.mockito.Mockito.never()).sendTouch(emptyList())
    }

    @Test fun releasingFingersAfterBarPeekCannotGenerateStrayCarPlayTouches() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        setField("temporarySystemBarsEnabled", true)
        touch(MotionEvent.ACTION_DOWN, 1, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 3, 100f)
        touch(MotionEvent.ACTION_MOVE, 3, -300f)
        assertTrue(field("temporarySystemBarsVisible") as Boolean)
        touch(MotionEvent.ACTION_POINTER_UP, 3, -300f)
        touch(MotionEvent.ACTION_UP, 1, -300f)
        assertEquals(false, field("gestureSequenceActive"))
        // Exactly one empty-release when gesture tracking started; no mismatched CarPlay UP.
        org.mockito.Mockito.verify(controller, org.mockito.Mockito.times(1)).sendTouch(emptyList())
    }

    // Galaxy Note20: a three-finger swipe begun with a finger on an app icon opened that app behind
    // the menu. The first finger had reached the iPhone 42 ms before the third, and the swipe released it.
    @Test fun aSettingsSwipeSendsNoFingerToTheIPhone() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        val view = carPlayView()
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_DOWN, 3, 300f, view = view)
        touch(MotionEvent.ACTION_MOVE, 3, 700f, view = view)
        touch(MotionEvent.ACTION_UP, 1, 700f, view = view)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        assertTrue(field("menuOpen") as Boolean)
        assertTrue(sentTouches(controller).all { it.isEmpty() })
    }

    @Test fun aTapReachesTheIPhoneWhenTheFingerLifts() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        val view = carPlayView()
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        assertTrue(sentTouches(controller).isEmpty())
        touch(MotionEvent.ACTION_UP, 1, 300f, view = view)
        assertEquals(listOf(listOf(true), listOf(false)), sentTouches(controller).map { touches -> touches.map { it.down } })
    }

    @Test fun aHeldPressGoesOnAfterTheHoldOrOnceItMoves() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        val view = carPlayView()
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
        assertEquals(listOf(listOf(true)), sentTouches(controller).map { touches -> touches.map { it.down } })
        touch(MotionEvent.ACTION_UP, 1, 300f, view = view)

        val dragging = mock(CarPlayController::class.java)
        setField("controller", dragging)
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_MOVE, 1, 302f, view = view)
        assertTrue(sentTouches(dragging).isEmpty())
        touch(MotionEvent.ACTION_MOVE, 1, 500f, view = view)
        assertEquals(2, sentTouches(dragging).size)
        assertTrue(sentTouches(dragging).all { touches -> touches.single().down })
    }

    @Test fun openingTheMenuDropsAPressTheIPhoneHasNotSeen() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = carPlayView())
        invoke("openSettingsMenu")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        assertTrue(sentTouches(controller).all { it.isEmpty() })
    }

    @Test fun withTheSwipeOffAPressGoesStraightThrough() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        setField("gestureFingerCount", 0)
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = carPlayView())
        assertEquals(listOf(listOf(true)), sentTouches(controller).map { touches -> touches.map { it.down } })
    }

    private fun carPlayView() = View(activity).apply { layout(0, 0, 1920, 990) }

    @Suppress("UNCHECKED_CAST")
    private fun sentTouches(controller: CarPlayController): List<List<AirPlayContact>> =
        org.mockito.Mockito.mockingDetails(controller).invocations
            .filter { it.method.name == "sendTouch" }.map { it.arguments[0] as List<AirPlayContact> }

    @Test fun temporaryBarsSettingIsStagedInFullscreenSettingsAndDiscardable() {
        AirPlayPersistence.saveTemporarySystemBars(activity, false)
        invoke("loadPersistedSettings")
        assertEquals(false, field("temporarySystemBarsEnabled"))
        invoke("openSettingsMenu")
        val controls = invoke("buildFullscreenSection") as ViewGroup
        views(controls).filterIsInstance<Switch>()
            .single { it.contentDescription == activity.getString(R.string.temporary_system_bars_description) }
            .performClick()
        assertEquals(true, field("temporarySystemBarsEnabled"))
        assertFalse(AirPlayPersistence.loadTemporarySystemBars(activity))
        invoke("cancelSettingsEdits")
        assertEquals(false, field("temporarySystemBarsEnabled"))
        invoke("openSettingsMenu")
        setField("temporarySystemBarsEnabled", true)
        invoke("persistMenuSettings")
        invoke("loadPersistedSettings")
        assertTrue(AirPlayPersistence.loadTemporarySystemBars(activity))
        assertEquals(true, field("temporarySystemBarsEnabled"))
    }

    @Test fun liftingAFingerCancelsTrackingUntilTheNextGesture() {
        touch(MotionEvent.ACTION_DOWN, 1, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 3, 100f)
        touch(MotionEvent.ACTION_POINTER_UP, 3, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 3, 100f)
        touch(MotionEvent.ACTION_MOVE, 3, 700f)
        assertFalse(field("menuOpen") as Boolean)
        touch(MotionEvent.ACTION_UP, 1, 700f)
        gesture(3)
        assertTrue(field("menuOpen") as Boolean)
    }

    @Test fun fullSettingsShortcutDiscardsPreviewWithoutRestartingTheSession() {
        val controller = attachController()
        invoke("openSettingsMenu")
        val original = AirPlayPersistence.loadDisplayScalePercent(activity)
        resolutionSlider().progress = 0
        fullSettingsButton().performClick()
        // A staged edit is pending, so leaving asks first and nothing has been thrown away yet.
        assertTrue(field("menuOpen") as Boolean)
        assertNull(shadowOf(activity).nextStartedActivity)
        discardPendingEdits()
        assertFalse(field("menuOpen") as Boolean)
        assertNull(field("settingsBaseline"))
        assertEquals(original, field("displayScalePercent"))
        assertEquals(original, AirPlayPersistence.loadDisplayScalePercent(activity))
        assertSame(controller, field("controller"))
        assertEquals(0, field("restartGeneration"))
        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(DiPlayActivity::class.java.name, intent.component!!.className)
        assertEquals("settings", intent.getStringExtra("page"))
    }

    @Test fun leavingWithoutAPendingEditDoesNotAsk() {
        attachController()
        invoke("openSettingsMenu")
        fullSettingsButton().performClick()
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
        assertFalse(field("menuOpen") as Boolean)
        assertEquals(DiPlayActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component!!.className)
    }

    @Test fun theQuestionAloneChangesNothing() {
        attachController()
        invoke("openSettingsMenu")
        val original = AirPlayPersistence.loadDisplayScalePercent(activity)
        resolutionSlider().progress = 0
        val staged = field("displayScalePercent")
        assertNotEquals(original, staged)

        fullSettingsButton().performClick()
        assertNotNull(ShadowAlertDialog.getLatestAlertDialog())
        assertTrue(field("menuOpen") as Boolean)
        assertNotNull(field("settingsBaseline"))
        assertEquals(staged, field("displayScalePercent"))
        assertEquals(original, AirPlayPersistence.loadDisplayScalePercent(activity))
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test fun answeringSaveKeepsTheStagedEditInsteadOfDiscardingIt() {
        attachController()
        invoke("openSettingsMenu")
        resolutionSlider().progress = 0
        val staged = field("displayScalePercent")

        fullSettingsButton().performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
            ?: error("leaving the menu with a pending edit should ask before discarding")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(field("menuOpen") as Boolean)
        assertEquals(staged, AirPlayPersistence.loadDisplayScalePercent(activity))
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(DiPlayActivity::class.java.name, started.component!!.className)
        assertEquals("settings", started.getStringExtra("page"))
    }

    @Test fun returningFromFullSettingsReloadsSavedConnectionPreferences() {
        attachController()
        invoke("openSettingsMenu")
        fullSettingsButton().performClick()
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.LOCAL)
        AirPlayPersistence.saveWirelessHotspotMode(activity, WirelessHotspotMode.MANUAL)
        AirPlayPersistence.saveManualHotspotSsid(activity, "Updated in full settings")
        invoke("onResume")
        assertEquals(MfiTarget.LOCAL, field("mfiTarget"))
        assertEquals(WirelessHotspotMode.MANUAL, field("wirelessHotspotMode"))
        assertEquals("Updated in full settings", field("manualHotspotSsid"))
    }

    @Test fun openingAndCancellingKeepsTheCurrentControllerAndRestoresControls() {
        val controller = attachController()
        invoke("openSettingsMenu")
        val original = AirPlayPersistence.loadDisplayScaleTenths(activity)
        resolutionSlider().progress = 0
        gestureButton().performClick()
        assertEquals(3, AirPlayPersistence.loadSettingsGestureFingers(activity))
        invoke("cancelSettingsEdits")
        assertSame(controller, field("controller"))
        assertEquals(0, field("restartGeneration"))
        assertEquals(original, field("displayScaleTenths"))
        assertEquals(3, field("gestureFingerCount"))
        invoke("openSettingsMenu")
        assertEquals(original * 10 - CarPlayDisplayScale.MIN_PERCENT, resolutionSlider().progress)
        assertEquals(activity.getString(R.string.settings_gesture_fingers, 3), gestureButton().text)
    }

    @Test fun reopeningAnUneditedMenuShowsTheSameControlsWithoutBuildingThemAgain() {
        attachController()
        val built = menu()
        invoke("openSettingsMenu")
        assertSame(built, menu())
        invoke("cancelSettingsEdits")
        invoke("openSettingsMenu")
        assertSame(built, menu())
        // An edit put back by hand leaves nothing to discard either.
        val debugLogs = switch(R.string.show_on_screen_debug_logs)
        debugLogs.performClick()
        debugLogs.performClick()
        invoke("cancelSettingsEdits")
        invoke("openSettingsMenu")
        assertSame(built, menu())
        assertEquals(AirPlayPersistence.loadDebugLogsEnabled(activity), switch(R.string.show_on_screen_debug_logs).isChecked)
    }

    @Test fun aCancelledEditDoesNotReappearWhenTheMenuOpensAgain() {
        attachController()
        val savedManufacturer = AirPlayPersistence.loadManufacturer(activity)
        val savedDebugLogs = AirPlayPersistence.loadDebugLogsEnabled(activity)
        val savedPercent = AirPlayPersistence.loadDisplayScalePercent(activity)
        invoke("openSettingsMenu")
        val edited = menu()
        input(R.string.manufacturer).setText("Discarded maker")
        switch(R.string.show_on_screen_debug_logs).performClick()
        resolutionSlider().progress = 0
        radio(activity.getString(R.string.existing_wifi_title)).performClick()
        assertEquals(WirelessHotspotMode.EXISTING_WIFI, field("wirelessHotspotMode"))
        invoke("cancelSettingsEdits")

        invoke("openSettingsMenu")
        assertNotSame(edited, menu())
        assertEquals(savedManufacturer, input(R.string.manufacturer).text.toString())
        assertEquals(savedDebugLogs, switch(R.string.show_on_screen_debug_logs).isChecked)
        assertEquals(savedPercent - CarPlayDisplayScale.MIN_PERCENT, resolutionSlider().progress)
        assertTrue(radio(activity.getString(R.string.wi_fi_p2p_5_ghz)).isChecked)
        assertFalse(radio(activity.getString(R.string.existing_wifi_title)).isChecked)
        // The rebuilt menu is reused from now on.
        val rebuilt = menu()
        invoke("cancelSettingsEdits")
        invoke("openSettingsMenu")
        assertSame(rebuilt, menu())
    }

    // The menu is built again only when settingsMenuState() changed, so an edit of a control that is
    // missing there would come back after it was discarded. Edits every control in turn.
    @Test fun noControlKeepsADiscardedEdit() {
        installBydSettingsApp()
        setField("advancedAudioChannelMappingSupported", true)
        attachController()
        invoke("openSettingsMenu")
        val saved = controlStates()
        val count = controls().size
        assertTrue("$count controls", count > 30)
        invoke("cancelSettingsEdits")
        for (index in 0 until count) {
            invoke("openSettingsMenu")
            val control = controls()[index]
            if (!control.isEnabled) {
                invoke("cancelSettingsEdits")
                continue
            }
            val name = "control $index (${control.javaClass.simpleName})"
            // Only a selected radio button keeps its value when it is tapped.
            val selected = control is RadioButton && control.isChecked
            assertEquals("$name takes an edit", !selected, editControl(control))
            invoke("cancelSettingsEdits")
            invoke("openSettingsMenu")
            assertEquals("$name after a discarded edit", saved, controlStates())
            invoke("cancelSettingsEdits")
        }
    }

    // Android keeps which radio button is checked and hands it to the new process that brings this screen
    // back. View ids start over there, so the menu built with the screen has the ids they were saved under.
    @Test fun aDiscardedChoiceDoesNotComeBackFromSavedViewState() {
        attachController()
        val nextViewId = View::class.java.getDeclaredField("sNextGeneratedId").apply { isAccessible = true }
            .get(null) as AtomicInteger
        nextViewId.set(1)
        val screen = invoke("buildContentView") as View
        invoke("openSettingsMenu")
        val discarded = radio(activity.getString(R.string.right_hand_drive))
        discarded.performClick()
        assertEquals(true, field("rightHandDrive"))
        invoke("cancelSettingsEdits")
        val saved = SparseArray<Parcelable>()
        screen.saveHierarchyState(saved)

        nextViewId.set(1)
        val restored = invoke("buildContentView") as View
        assertEquals(discarded.id, radio(activity.getString(R.string.right_hand_drive)).id)
        restored.restoreHierarchyState(saved)
        assertEquals("the next session", false, field("rightHandDrive"))
        invoke("openSettingsMenu")
        assertFalse(radio(activity.getString(R.string.right_hand_drive)).isChecked)
        assertTrue(radio(activity.getString(R.string.left_hand_drive)).isChecked)
    }

    @Test fun aStagedAudioMappingEditSurvivesAResumeAndIsDiscardedOnCancel() {
        setField("advancedAudioChannelMappingSupported", true)
        attachController()
        val mapping = R.string.use_usage_content_type_routing_instead_of_stream_type
        assertFalse(AirPlayPersistence.loadAdvancedAudioChannelMapping(activity))
        invoke("openSettingsMenu")
        switch(mapping).performClick()
        // The image picker or a permission dialog came to the front and went away again.
        invoke("onResume")
        invoke("cancelSettingsEdits")
        invoke("openSettingsMenu")
        assertFalse(switch(mapping).isChecked)

        switch(mapping).performClick()
        invoke("onResume")
        invoke("saveSettingsAndReconnect")
        assertTrue(AirPlayPersistence.loadAdvancedAudioChannelMapping(activity))
    }

    @Test fun reopeningShowsSavedValuesFromTheMenuAndFromFullSettings() {
        attachController()
        invoke("openSettingsMenu")
        val built = menu()
        input(R.string.manufacturer).setText("Saved maker")
        invoke("saveSettingsAndReconnect")
        assertEquals("Saved maker", AirPlayPersistence.loadManufacturer(activity))
        invoke("openSettingsMenu")
        // The menu already shows what it saved.
        assertSame(built, menu())
        assertEquals("Saved maker", input(R.string.manufacturer).text.toString())
        invoke("cancelSettingsEdits")

        // The full settings screen saves while this menu is closed.
        AirPlayPersistence.saveManufacturer(activity, "Full settings maker")
        AirPlayPersistence.saveDebugLogsEnabled(activity, !AirPlayPersistence.loadDebugLogsEnabled(activity))
        invoke("openSettingsMenu")
        assertNotSame(built, menu())
        assertEquals("Full settings maker", input(R.string.manufacturer).text.toString())
        assertEquals(AirPlayPersistence.loadDebugLogsEnabled(activity), switch(R.string.show_on_screen_debug_logs).isChecked)
    }

    // Android and the session can change what the menu is built from while it is open.
    @Test fun aMenuBuiltForAnotherDensityIsNotReused() {
        attachController()
        invoke("openSettingsMenu")
        val density = activity.resources.displayMetrics.densityDpi
        val textSize = saveButton().textSize
        setDensity(density * 2)
        invoke("cancelSettingsEdits")
        invoke("openSettingsMenu")
        assertEquals(textSize * 2, saveButton().textSize, 0.5f)
        setDensity(density)
        invoke("cancelSettingsEdits")
        invoke("openSettingsMenu")
        assertEquals(textSize, saveButton().textSize, 0.5f)
    }

    @Test fun aMenuBuiltBeforeTheSessionHadASidePanelIsNotReused() {
        attachController()
        invoke("openSettingsMenu")
        val sidePanel = activity.getString(R.string.side_panel_settings_hint)
        fun hasSidePanelButton() = views(menu()).filterIsInstance<Switch>().single { it.contentDescription == sidePanel }.isEnabled
        assertFalse(hasSidePanelButton())
        // The session that was starting when the menu opened has a side panel.
        setField("sessionDisplay", CarPlaySessionDisplay(2560, 1440, android.view.Surface.ROTATION_0, true, true, 2560, 1440,
            viewAreas = CarPlayViewAreas.build(2560, 1440, CarPlayDock.AUTOMATIC, null, sidePanel = true)))
        invoke("cancelSettingsEdits")
        invoke("openSettingsMenu")
        assertTrue(hasSidePanelButton())
        val built = menu()
        invoke("cancelSettingsEdits")
        invoke("openSettingsMenu")
        assertSame(built, menu())
    }

    @Test fun aLocationRefusalWhileTheMenuIsClosedDoesNotLeaveItsSwitchBehind() {
        val location = R.string.report_android_location_to_the_iphone
        AirPlayPersistence.saveLocationReportingEnabled(activity, true)
        invoke("loadPersistedSettings")
        invoke("buildContentView")
        attachController()
        // Permission answers reach a started activity only, and onCreate() did not run here.
        val savedState = ComponentActivity::class.java.declaredFields
            .single { it.type == SavedStateRegistryController::class.java }.apply { isAccessible = true }
        (savedState.get(activity) as SavedStateRegistryController).performRestore(null)
        (activity.lifecycle as LifecycleRegistry).currentState = Lifecycle.State.STARTED
        invoke("requestLocationPermission")
        val request = shadowOf(activity).lastRequestedPermission
        activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions,
            IntArray(request.requestedPermissions.size) { PackageManager.PERMISSION_DENIED })
        assertFalse(AirPlayPersistence.loadLocationReportingEnabled(activity))
        assertFalse(switch(location).isChecked)

        // The driver turns it on in the full settings, which ask for the permission themselves.
        AirPlayPersistence.saveLocationReportingEnabled(activity, true)
        invoke("openSettingsMenu")
        assertTrue(switch(location).isChecked)
    }

    // A host that takes over a running session learns its hotspot without a status message.
    @Test fun aReusedMenuNamesTheHotspotOfAnAdoptedSession() {
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        val before = field("hotspotStatus")
        activity.javaClass.getDeclaredMethod("updateHotspotStatus", CarPlayStatus::class.java)
            .apply { isAccessible = true }
            .invoke(activity, CarPlayStatus.HotspotReady("DIRECT-dp-test", "5 GHz", 36, "", "192.168.49.1", "Wi-Fi P2P"))
        val adopted = field("hotspotStatus")
        setField("hotspotStatus", before)
        invoke("buildContentView")
        val built = menu()
        setField("hotspotStatus", adopted)
        attachController()
        invoke("openSettingsMenu")
        assertSame(built, menu())
        val line = (field("hotspotStatusView") as TextView).text.toString()
        assertTrue(line, line.contains("DIRECT-dp-test"))
    }

    @Test fun aReusedMenuDropsTheMessageOfARejectedSave() {
        AirPlayPersistence.saveWirelessEnabled(activity, false)
        AirPlayPersistence.saveWirelessHotspotMode(activity, WirelessHotspotMode.MANUAL)
        AirPlayPersistence.saveManualHotspotSsid(activity, "")
        attachController()
        invoke("openSettingsMenu")
        val built = menu()
        // Switching to wireless checks the car hotspot, which is not set up, so Save is rejected.
        setField("wirelessEnabled", true)
        saveButton().performClick()
        val message = field("manualHotspotErrorView") as TextView
        assertTrue(field("menuOpen") as Boolean)
        assertEquals(View.VISIBLE, message.visibility)
        setField("wirelessEnabled", false)
        invoke("cancelSettingsEdits")
        invoke("openSettingsMenu")
        assertSame(built, menu())
        assertEquals(View.GONE, message.visibility)
    }

    @Test fun customResolutionSurvivesCancelAndUnrelatedSettingsSave() {
        for (percent in listOf(73, 157, 160)) {
            AirPlayPersistence.saveDisplayScalePercent(activity, percent)
            invoke("openSettingsMenu")
            val slider = resolutionSlider()
            assertEquals(percent - CarPlayDisplayScale.MIN_PERCENT, slider.progress)
            val listener = SeekBar::class.java.getDeclaredField("mOnSeekBarChangeListener")
                .apply { isAccessible = true }.get(slider) as SeekBar.OnSeekBarChangeListener
            listener.onProgressChanged(slider, 0, true)
            assertEquals(percent, AirPlayPersistence.loadDisplayScalePercent(activity))
            invoke("cancelSettingsEdits")
            assertEquals(percent, field("displayScalePercent"))
            assertEquals(percent, AirPlayPersistence.loadDisplayScalePercent(activity))
            invoke("openSettingsMenu")
            invoke("persistMenuSettings")
            assertEquals(percent, AirPlayPersistence.loadDisplayScalePercent(activity))
            invoke("cancelSettingsEdits")
        }
    }

    @Test fun resolutionEndpointLabelsMatchTheActualSliderRange() {
        invoke("openSettingsMenu")
        val labels = views(menu()).filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(labels.contains(activity.getString(R.string.custom_resolution_summary, 30)))
        assertTrue(labels.contains(activity.getString(R.string.custom_resolution_summary, 160)))
        assertFalse(labels.contains("2.0x"))
    }

    @Test fun resumingWithTheMenuOpenPreservesUnsavedConnectionEdits() {
        invoke("openSettingsMenu")
        setField("wirelessHotspotMode", WirelessHotspotMode.MANUAL)
        setField("manualHotspotSsid", "Draft hotspot")
        setField("mfiTarget", MfiTarget.LOCAL)
        invoke("onResume")
        assertEquals(WirelessHotspotMode.MANUAL, field("wirelessHotspotMode"))
        assertEquals("Draft hotspot", field("manualHotspotSsid"))
        assertEquals(MfiTarget.LOCAL, field("mfiTarget"))
        invoke("cancelSettingsEdits")
        assertEquals(WirelessHotspotMode.WIFI_P2P, field("wirelessHotspotMode"))
        assertEquals(MfiTarget.USB_CH341, field("mfiTarget"))
    }

    @Test fun lightAppearanceRepaintsAnOpenMenuWithoutLosingDraftState() {
        invoke("openSettingsMenu")
        setField("manualHotspotSsid", "Unsaved hotspot")
        val oldMenu = menu()
        val scroll = views(oldMenu).filterIsInstance<android.widget.ScrollView>().single()
        scroll.scrollTo(0, 120)

        AirPlayPersistence.saveAppAppearance(activity, AppAppearance.LIGHT)
        invoke("refreshAppAppearance")
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertNotSame(oldMenu, menu())
        assertEquals("Unsaved hotspot", field("manualHotspotSsid"))
        assertEquals(false, field("appNight"))
        // The sheet overlay dims the video; the palette-driven surface is the panel inside it.
        val panel = (menu() as android.view.ViewGroup).getChildAt(0)
        assertEquals(
            DiPlayPalette.LIGHT.overlayBackground,
            (panel.background as android.graphics.drawable.GradientDrawable).color?.defaultColor,
        )
        val heading = views(menu()).filterIsInstance<TextView>()
            .first { it.text == activity.getString(R.string.carplay_settings) }
        assertEquals(DiPlayPalette.LIGHT.overlayPrimaryText, heading.currentTextColor)
        val primary = saveButton()
        assertEquals(DiPlayPalette.LIGHT.overlayOnAccent, primary.currentTextColor)
        assertEquals(DiPlayPalette.LIGHT.overlayAccent,
            (primary.background as android.graphics.drawable.GradientDrawable).color!!.defaultColor)
    }

    @Test
    @Config(qualifiers = "en-w1920dp-h1080dp-mdpi")
    fun appearanceRepaintPreservesTheWideContentScrollNotTheSidebarScroll() {
        setField("overlayMenuCategoryKey", "more")
        invoke("openSettingsMenu")
        layoutMenu(menu(), 1920, 1080)
        val content = field("overlaySettingsContentScroll") as ScrollView
        content.scrollTo(0, 160)
        assertTrue(content.scrollY > 0)

        AirPlayPersistence.saveAppAppearance(activity, AppAppearance.LIGHT)
        invoke("refreshAppAppearance")
        shadowOf(Looper.getMainLooper()).idle()
        layoutMenu(menu(), 1920, 1080)

        assertEquals(160, (field("overlaySettingsContentScroll") as ScrollView).scrollY)
    }

    @Test
    @Config(qualifiers = "en-w320dp-h480dp-xhdpi")
    fun highDensityNarrowMenuKeepsActionsInsideThePanel() {
        invoke("openSettingsMenu")
        layoutMenu(menu(), 640, 960)
        val panel = (menu() as ViewGroup).getChildAt(0)
        assertInsidePanel(fullSettingsButton(), panel)
        assertInsidePanel(saveButton(), panel)
        assertInsidePanel(exitButton(), panel)
    }

    @Test
    @Config(qualifiers = "en-w600dp-h720dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactLargeFontSettingsScreenshot() = checkLargeFontScreenshot("overlay-compact-large-font.png", 600, 720)

    @Test
    @Config(qualifiers = "en-w1920dp-h1080dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideLargeFontSettingsScreenshot() = checkLargeFontScreenshot("overlay-wide-large-font.png", 1920, 1080)

    @Test
    @Config(qualifiers = "en-w600dp-h720dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun lightLargeFontSettingsScreenshot() = checkLargeFontScreenshot("overlay-light-large-font.png", 600, 720)

    @Test
    @Config(qualifiers = "ar-rSA-w600dp-h720dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun arabicLargeFontSettingsScreenshot() = checkLargeFontScreenshot("overlay-arabic-large-font.png", 600, 720)

    @Test
    @Config(qualifiers = "en-w600dp-h720dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactMoreLargeFontScreenshot() = checkLargeFontScreenshot("overlay-more-compact-large-font.png", 600, 720)

    @Test
    @Config(qualifiers = "en-w1920dp-h1080dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideMoreLargeFontScreenshot() = checkLargeFontScreenshot("overlay-more-wide-large-font.png", 1920, 1080)

    @Test
    @Config(qualifiers = "ar-rSA-w600dp-h720dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun arabicMoreLargeFontScreenshot() = checkLargeFontScreenshot("overlay-more-arabic-large-font.png", 600, 720)

    @Test fun savingPersistsSettingsAndRestartsOnce() {
        attachController()
        invoke("openSettingsMenu")
        resolutionSlider().progress = 0
        gestureButton().performClick()
        invoke("saveSettingsAndReconnect")
        assertFalse(field("menuOpen") as Boolean)
        assertEquals(CarPlayDisplayScale.MIN_TENTHS, AirPlayPersistence.loadDisplayScaleTenths(activity))
        assertEquals(4, AirPlayPersistence.loadSettingsGestureFingers(activity))
        assertEquals(1, field("restartGeneration"))
        assertTrue(field("handshakeResetInProgress") as Boolean)
    }

    @Test fun failedStartupWhileMenuIsOpenRecoversOnCancel() {
        attachController()
        invoke("openSettingsMenu")
        report(CarPlayStatus.Failed("Authentication failed"))
        assertEquals(0, field("restartGeneration"))
        invoke("cancelSettingsEdits")
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun transportLossWhileMenuIsOpenRecoversOnCancel() {
        attachController()
        invoke("openSettingsMenu")
        val listener = activity.javaClass.getDeclaredMethod("createSessionListener", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(activity, 0) as AirPlaySessionListener
        listener.onTransportError("transport lost")
        invoke("cancelSettingsEdits")
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun wifiResetFailureRequiresManualRecoveryAfterCancel() {
        attachController()
        invoke("openSettingsMenu")
        report(CarPlayStatus.Failed("Wi-Fi needs a reset", wifiResetRequired = true))
        invoke("cancelSettingsEdits")
        assertEquals(View.VISIBLE, (field("wifiRecoveryButton") as View).visibility)
        assertEquals(0, field("restartGeneration"))
        assertFalse(field("reconnectScheduled") as Boolean)
    }

    @Test fun savingWirelessAfterWifiResetFailureStillRequiresManualRecovery() {
        attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("openSettingsMenu")
        report(CarPlayStatus.Failed("Wi-Fi needs a reset", wifiResetRequired = true))
        invoke("saveSettingsAndReconnect")
        assertEquals(View.VISIBLE, (field("wifiRecoveryButton") as View).visibility)
        assertEquals(0, field("restartGeneration"))
    }

    @Test fun savingWiredModeAfterWifiResetFailureRestartsWithTheNewSettings() {
        attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("openSettingsMenu")
        report(CarPlayStatus.Failed("Wi-Fi needs a reset", wifiResetRequired = true))
        setField("wirelessEnabled", false)
        invoke("saveSettingsAndReconnect")
        assertFalse(AirPlayPersistence.loadWirelessEnabled(activity))
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun staleFailureDoesNotRestartWhenTheMenuCloses() {
        val controller = attachController()
        invoke("openSettingsMenu")
        report(CarPlayStatus.Failed("old failure"), generation = -1)
        invoke("cancelSettingsEdits")
        assertSame(controller, field("controller"))
        assertEquals(0, field("restartGeneration"))
    }

    @Test fun authenticationChoicesOnlyExposeLocalAndCh341() {
        invoke("openSettingsMenu")
        val options = views(menu()).filterIsInstance<RadioButton>().filter { it.tag is MfiTarget }.toList()
        assertEquals(listOf(MfiTarget.LOCAL, MfiTarget.USB_CH341), options.map { it.tag })
        options.first().performClick()
        invoke("cancelSettingsEdits")
        assertEquals(MfiTarget.USB_CH341, AirPlayPersistence.loadMfiTarget(activity))
        assertEquals(MfiTarget.USB_CH341, field("mfiTarget"))
    }

    @Test fun selectingLocalWithoutIdentityKeepsTheMenuAndSavedUsbChoice() {
        attachController()
        invoke("openSettingsMenu")
        views(menu()).filterIsInstance<RadioButton>().first { it.tag == MfiTarget.LOCAL }.performClick()
        invoke("saveSettingsAndReconnect")
        assertTrue(field("menuOpen") as Boolean)
        assertEquals(MfiTarget.USB_CH341, AirPlayPersistence.loadMfiTarget(activity))
        assertEquals(View.VISIBLE, (field("mfiErrorView") as View).visibility)
        assertEquals(0, field("restartGeneration"))
    }

    @Test fun switchingToUsbPersistsAndPassesUsbToTheRuntime() {
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.LOCAL)
        attachController()
        invoke("openSettingsMenu")
        views(menu()).filterIsInstance<RadioButton>().first { it.tag == MfiTarget.USB_CH341 }.performClick()
        invoke("saveSettingsAndReconnect")
        assertFalse(field("menuOpen") as Boolean)
        assertEquals(MfiTarget.USB_CH341, AirPlayPersistence.loadMfiTarget(activity))
        val config = invoke("createRuntimeConfig") as CarPlayRuntimeConfig
        assertEquals(MfiTarget.USB_CH341, config.mfiTarget)
        assertEquals(listOf(com.shilapi.xcertplay.transport.UsbDeviceId(0x1a86, 0x5512)), config.ch341Devices)
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun localRuntimeDoesNotRequestCh341Devices() {
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.LOCAL)
        invoke("loadPersistedSettings")
        val config = invoke("createRuntimeConfig") as CarPlayRuntimeConfig
        assertEquals(MfiTarget.LOCAL, config.mfiTarget)
        assertTrue(config.ch341Devices.isEmpty())
    }

    @Test fun ch341AttachmentKeepsTheWirelessSession() {
        val controller = attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x1a86)
        `when`(device.productId).thenReturn(0x5512)
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        activity.javaClass.getDeclaredMethod("onNewIntent", Intent::class.java)
            .apply { isAccessible = true }.invoke(activity, intent)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(activity))
        assertTrue(field("wirelessEnabled") as Boolean)
        assertSame(controller, field("controller"))
        assertFalse((field("shuttingDown") as AtomicBoolean).get())
        assertFalse(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test fun iphoneAttachmentSwitchesToWiredTransportWithoutFinishing() {
        org.robolectric.shadows.ShadowVpnService.setPrepareResult(null)
        attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x05ac)
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        activity.javaClass.getDeclaredMethod("onNewIntent", Intent::class.java)
            .apply { isAccessible = true }.invoke(activity, intent)
        assertFalse(AirPlayPersistence.loadWirelessEnabled(activity))
        assertFalse(field("wirelessEnabled") as Boolean)
        assertTrue(field("vpnReady") as Boolean)
        assertFalse((field("shuttingDown") as AtomicBoolean).get())
        assertFalse(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test fun switchingToUsbRequestsVpnConsentAndDoesNotRepeatPendingConsent() {
        org.robolectric.shadows.ShadowVpnService.setPrepareResult(Intent("test.VPN_CONSENT"))
        attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        setField("vpnReady", true) // Previously granted permission may have been revoked.
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x05ac)
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        val method = activity.javaClass.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }
        method.invoke(activity, intent)
        assertTrue(field("awaitingVpnConsent") as Boolean)
        assertFalse(field("vpnReady") as Boolean)
        assertNull(field("controller"))
        assertEquals("test.VPN_CONSENT", shadowOf(activity).nextStartedActivityForResult.intent.action)
        method.invoke(activity, intent)
        assertNull(shadowOf(activity).nextStartedActivityForResult)
        assertFalse(activity.isFinishing)
    }

    @Test fun usbAttachmentClosesSettingsAndRestartsInPlace() {
        org.robolectric.shadows.ShadowVpnService.setPrepareResult(null)
        attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        invoke("openSettingsMenu")
        assertTrue(field("menuOpen") as Boolean)
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x05ac)
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        activity.javaClass.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }
            .invoke(activity, intent)
        assertFalse(field("menuOpen") as Boolean)
        assertFalse(field("wirelessEnabled") as Boolean)
        assertTrue(field("vpnReady") as Boolean)
        assertNull(field("controller"))
        assertEquals(1, field("restartGeneration"))
        assertFalse(activity.isFinishing)
    }

    @Test fun onlyIphoneAttachmentSelectsWiredTransport() {
        val method = activity.javaClass.getDeclaredMethod("isIphoneUsbAttachment", Intent::class.java)
            .apply { isAccessible = true }
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x05ac)
        val attached = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        assertEquals(true, method.invoke(activity, attached))
        assertEquals(false, method.invoke(activity, Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)))
        assertEquals(false, method.invoke(activity, Intent(UsbManager.ACTION_USB_DEVICE_DETACHED).putExtra(UsbManager.EXTRA_DEVICE, device)))
    }

    @Test fun cancelRestoresSafeAreaResetAfterTheWindowChangesSize() {
        val original = SafeAreaRect(20, 20, 1800, 900)
        AirPlayPersistence.saveSafeAreaRect(activity, 1920, 942, original)
        invoke("openSettingsMenu")
        resizeWindow(1920, 942)
        invoke("resetSafeAreaForCurrentSize")
        assertNull(AirPlayPersistence.loadSafeAreaRect(activity, 1920, 942))

        invoke("cancelSettingsEdits")

        assertEquals(original, AirPlayPersistence.loadSafeAreaRect(activity, 1920, 942))
    }

    @Test fun cancelRemovesNewSafeAreaSavedAtAnotherWindowSize() {
        invoke("openSettingsMenu")
        resizeWindow(1920, 942)
        invoke("openSafeAreaEditor")
        val editor = field("safeAreaEditorView") as SafeAreaEditorView
        editor.setRect(SafeAreaRect(20, 20, 1800, 900), 1920, 942)
        invoke("saveSafeAreaEditor")
        assertNotNull(AirPlayPersistence.loadSafeAreaRect(activity, 1920, 942))

        invoke("cancelSettingsEdits")

        assertNull(AirPlayPersistence.loadSafeAreaRect(activity, 1920, 942))
    }

    @Test fun savingKeepsSafeAreaEditsMadeAfterAWindowResize() {
        invoke("openSettingsMenu")
        resizeWindow(1920, 942)
        invoke("openSafeAreaEditor")
        val edited = SafeAreaRect(20, 20, 1800, 900)
        (field("safeAreaEditorView") as SafeAreaEditorView).setRect(edited, 1920, 942)
        invoke("saveSafeAreaEditor")

        invoke("saveSettingsAndReconnect")

        assertFalse(field("menuOpen") as Boolean)
        assertEquals(edited, AirPlayPersistence.loadSafeAreaRect(activity, 1920, 942))
    }

    @Test fun localBlackCornerSettingPreviewsWithoutChangingVideoSessionAndCanBeCancelled() {
        assertEquals(0, AirPlayPersistence.loadBlackCornerRadiusDp(activity))
        val maskLayer = field("blackCornerOverlay") as CarPlayBlackCornerOverlay
        val root = maskLayer.parent as ViewGroup
        assertTrue(root.indexOfChild(field("videoView") as View) < root.indexOfChild(maskLayer))
        assertTrue(root.indexOfChild(maskLayer) < root.indexOfChild(field("gestureOverlay") as View))
        invoke("openSettingsMenu")
        val mask = field("blackCornerOverlay") as CarPlayBlackCornerOverlay
        assertEquals(0, mask.radiusDp)
        setField("blackCornerRadiusDp", 36)
        mask.radiusDp = 36
        assertEquals(36, mask.radiusDp)
        invoke("cancelSettingsEdits")
        assertEquals(0, mask.radiusDp)
        assertEquals(0, AirPlayPersistence.loadBlackCornerRadiusDp(activity))
        // The local overlay is saved with the other menu settings and survives a settings reload.
        invoke("openSettingsMenu")
        setField("blackCornerRadiusDp", 24)
        invoke("persistMenuSettings")
        invoke("loadPersistedSettings")
        assertEquals(24, mask.radiusDp)
        assertEquals(24, AirPlayPersistence.loadBlackCornerRadiusDp(activity))
        invoke("cancelSettingsEdits")
    }

    @Suppress("DEPRECATION")
    private fun setDensity(dpi: Int) {
        val metrics = android.util.DisplayMetrics().apply { setTo(activity.resources.displayMetrics) }
        metrics.densityDpi = dpi
        metrics.density = dpi / 160f
        metrics.scaledDensity = metrics.density * activity.resources.configuration.fontScale
        activity.resources.updateConfiguration(
            Configuration(activity.resources.configuration).apply { densityDpi = dpi }, metrics)
    }

    private fun resizeWindow(width: Int, height: Int) {
        val sizeClass = Class.forName("com.shilapi.xcertplay.CarPlayHostActivity\$DisplaySize")
        val size = sizeClass.getDeclaredConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.newInstance(width, height)
        setField("activeDisplaySize", size)
    }

    private fun layoutMenu(root: View, width: Int, height: Int) {
        repeat(2) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, width, height)
        }
    }

    private fun assertInsidePanel(view: View, panel: View) {
        var left = view.left
        var parent = view.parent
        while (parent is View && parent !== panel) {
            left += parent.left
            parent = parent.parent
        }
        assertSame("The control must belong to the menu panel", panel, parent)
        assertTrue("Control starts outside panel: ${view.javaClass.simpleName}", left >= 0)
        assertTrue("${view.javaClass.simpleName} '${(view as? TextView)?.text}' left=$left " +
            "width=${view.width} parentWidth=${(view.parent as View).width} panelWidth=${panel.width}",
            left + view.width <= panel.width)
    }

    private fun saveButton() = views(menu()).filterIsInstance<Button>()
        .first { it.text.contains(activity.getString(R.string.save_and_reconnect)) }

    private fun exitButton() = views(menu()).filterIsInstance<Button>()
        .first { it.text.contains(activity.getString(R.string.exit_application)) }

    private fun checkLargeFontScreenshot(name: String, width: Int, height: Int) {
        val config = Configuration(activity.resources.configuration).apply {
            fontScale = 1.5f
            if (name.contains("arabic")) {
                val arabic = Locale.forLanguageTag("ar-SA")
                setLocale(arabic)
                setLayoutDirection(arabic)
            }
        }
        @Suppress("DEPRECATION")
        activity.resources.updateConfiguration(config, activity.resources.displayMetrics)
        if (name.contains("arabic")) assertEquals("Arabic resource direction",
            View.LAYOUT_DIRECTION_RTL, activity.resources.configuration.layoutDirection)
        setField("overlayMenuCategoryKey", if (name.contains("more")) "more" else "display")
        invoke("openSettingsMenu")
        if (name.contains("light")) {
            AirPlayPersistence.saveAppAppearance(activity, AppAppearance.LIGHT)
            invoke("refreshAppAppearance")
            shadowOf(Looper.getMainLooper()).idle()
        }
        val root = menu()
        if (name.contains("arabic")) assertEquals("Arabic direction after opening",
            View.LAYOUT_DIRECTION_RTL, activity.resources.configuration.layoutDirection)
        layoutMenu(root, width, height)
        if (name.contains("more")) {
            val contentScroll = field("overlaySettingsContentScroll") as ScrollView
            contentScroll.scrollTo(0, contentScroll.getChildAt(0).height - contentScroll.height)
        }
        val panel = (root as ViewGroup).getChildAt(0)
        assertInsidePanel(fullSettingsButton(), panel)
        assertInsidePanel(saveButton(), panel)
        assertInsidePanel(exitButton(), panel)

        // Opt-in render for the checked-in layout QA images; ordinary CI runs only the assertions.
        val destination = System.getenv("DIPLAY_SCREENSHOT_DIR") ?: return
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val file = File(destination, name)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun gesture(fingers: Int, x: Float = 400f, y: Float = 700f) {
        touch(MotionEvent.ACTION_DOWN, 1, 100f)
        for (count in 2..fingers) touch(MotionEvent.ACTION_POINTER_DOWN, count, 100f)
        touch(MotionEvent.ACTION_MOVE, fingers, y, x)
        touch(MotionEvent.ACTION_UP, 1, y, x)
    }

    private fun touch(action: Int, count: Int, y: Float, x: Float = 400f, view: View? = null) {
        val pointers = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val positions = Array(count) { i -> MotionEvent.PointerCoords().apply { this.x = x + i * 50f; this.y = y; pressure = 1f; size = 1f } }
        val indexedAction = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP)
            action or ((count - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) else action
        val event = MotionEvent.obtain(0, 10, indexedAction, count, pointers, positions, 0, 0, 1f, 1f, 0, 0, 0, 0)
        try {
            activity.javaClass.getDeclaredMethod("onHostTouch", View::class.java, MotionEvent::class.java)
                .apply { isAccessible = true }.invoke(activity, view ?: field("gestureOverlay"), event)
        } finally { event.recycle() }
    }

    private fun attachController(): CarPlayController = CarPlayController(
        activity, CarPlayRuntimeConfig(mfiTarget = MfiTarget.LOCAL,
            identification = Iap2IdentificationConfig("test", "test", "test", "test", "1", "1", 3)),
        AirPlayConfig("test", "02:00:00:00:00:02", "02:00:00:00:00:01", "1", AirPlayDisplayConfig(1920, 990)),
        AirPlayIdentity.generate(), PairingStore(), object : AirPlaySessionListener {}, object : AirPlayMediaHandler {}, {},
    ).also { setField("controller", it) }

    @Suppress("UNCHECKED_CAST")
    private fun report(status: CarPlayStatus, generation: Int = 0) {
        val reporter = activity.javaClass.getDeclaredMethod("createStatusReporter", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(activity, generation) as (CarPlayStatus) -> Unit
        reporter(status)
    }

    private fun menu() = field("settingsMenu") as View
    private fun resolutionSlider() = views(menu()).filterIsInstance<SeekBar>()
        .first { it.max == CarPlayDisplayScale.MAX_PERCENT - CarPlayDisplayScale.MIN_PERCENT }
    private fun gestureButton() = views(menu()).filterIsInstance<Button>()
        .first { it.text == activity.getString(R.string.settings_gesture_fingers, field("gestureFingerCount")) }
    private fun switch(description: Int) = views(menu()).filterIsInstance<Switch>()
        .single { it.contentDescription == activity.getString(description) }
    private fun radio(label: String) = views(menu()).filterIsInstance<RadioButton>().single { it.text == label }
    private fun controls() = views(menu())
        .filter { it is Switch || it is RadioButton || it is EditText || it is SeekBar }.toList()
    private fun controlStates() = controls().map(::controlState) + gestureButton().text.toString()
    private fun controlState(control: View): Any = when (control) {
        is SeekBar -> control.progress
        is EditText -> control.text.toString()
        else -> (control as CompoundButton).isChecked
    }
    /** Edits [control] as a driver would; false when it did not take the edit. */
    private fun editControl(control: View): Boolean {
        val before = controlState(control)
        when (control) {
            is SeekBar -> control.performAccessibilityAction(
                if (control.progress < control.max) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null)
            is EditText -> control.setText("7")
            else -> control.performClick()
        }
        return controlState(control) != before
    }
    private fun installBydSettingsApp() = shadowOf(activity.packageManager).installPackage(PackageInfo().apply {
        packageName = "com.byd.carsettings"
        applicationInfo = ApplicationInfo().apply {
            packageName = "com.byd.carsettings"
            flags = ApplicationInfo.FLAG_SYSTEM
        }
    })
    /** The text field beside a settings label. */
    private fun input(label: Int) = views(menu()).filterIsInstance<ViewGroup>()
        .filter { it.childCount == 2 && (it.getChildAt(0) as? TextView)?.text == activity.getString(label) }
        .mapNotNull { it.getChildAt(1) as? EditText }.single()
    private fun fullSettingsButton() = views(menu()).filterIsInstance<Button>()
        .first { it.text == activity.getString(R.string.open_full_settings) }
    /** Answers the "Discard your changes?" dialog that an exit with staged edits now shows. */
    private fun discardPendingEdits() {
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
            ?: error("leaving the menu with a pending edit should ask before discarding")
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
    private fun rawIcon(resource: Int) = activity.resources.openRawResource(resource).use { it.readBytes() }
    /** Runs the queued icon I/O and shows its result; returns how many tasks ran. */
    private fun runIconWork(): Int {
        val ran = (field("iconExecutor") as PausedExecutorService).runAll()
        shadowOf(Looper.getMainLooper()).idle()
        return ran
    }
    private fun invoke(name: String): Any? = activity.javaClass.getDeclaredMethod(name)
        .apply { isAccessible = true }.invoke(activity)
    private fun field(name: String): Any? = activity.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(activity)
    private fun setField(name: String, value: Any?) {
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(activity, value)
    }
}
