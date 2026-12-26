package com.shilapi.xcertplay

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.setup.SetupGuide
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateRelease
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.time.Duration
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/**
 * A release the background check found is offered in a dialog when the driver comes back to Home (#945).
 * The offer interrupts once per version, so **Later** leaves the notice on Home without asking again on
 * every later visit, and only a newer release is news.
 *
 * The dialog is off until the driver turns it on in About, and it is never made while CarPlay runs or
 * while DiPlay starts it. An offer that was covered before an answer is made again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w1000dp-h700dp-land")
class UpdatePromptDialogTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private var home: ActivityController<DiPlayActivity>? = null

    @Before fun setUp() {
        CarPlayBackgroundSession.clear()
        ReflectionHelpers.setField(CarPlayScreen, "open", null)
        // Most cases are about a driver who turned the dialog on; the default is covered on its own.
        UpdateAvailability.saveOfferDialogEnabled(context, true)
    }

    @After fun tearDown() {
        home?.let { controller -> runCatching { controller.get().finish() } }
        home = null
        CarPlayBackgroundSession.clear()
        ReflectionHelpers.setField(CarPlayScreen, "open", null)
        UpdateAvailability.clearAllForTest(context)
        for (name in listOf("diplay", "xcertplay_airplay")) context.getSharedPreferences(name, 0).edit().clear().commit()
        AppAppearanceRuntime.resetForTest()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** A CarPlay session that is stored, as while CarPlay runs or connects. */
    private fun session(running: Boolean) {
        val stop: ((() -> Unit) -> Unit)? = if (running) { done -> done() } else null
        ReflectionHelpers.setField(CarPlayBackgroundSession, "stopAction", stop)
    }

    /** `page=home` also keeps the first-run setup guide from taking the screen instead. */
    private fun openHome(): ActivityController<DiPlayActivity> =
        Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "home")).setup().also {
            home = it
            // The offer is posted behind the starts of the same resume.
            idle()
        }

    private fun openSettings(): ActivityController<DiPlayActivity> =
        Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings")).setup().also { home = it }

    /** Every offer shown so far, told apart from the other dialogs Home raises. */
    private fun offers(): List<AlertDialog> {
        val title = context.getString(R.string.update_available_home)
        return ShadowDialog.getShownDialogs().filterIsInstance<AlertDialog>()
            .filter { shadowOf(it).title?.toString() == title }
    }

    private fun messageOf(dialog: AlertDialog): String? = shadowOf(dialog).message?.toString()

    private fun release(tag: String) = UpdateRelease(
        tagName = tag,
        apkName = "DiPlay-cn-$tag.apk",
        apkUrl = "https://example.com/DiPlay-cn-$tag.apk",
        checksumsUrl = "https://example.com/SHA256SUMS.txt",
    )

    @Test fun aFoundReleaseIsOfferedWhenHomeOpens() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))

        openHome()

        val offer = offers().single()
        assertEquals(
            context.getString(R.string.update_available_dialog_message, "v0.2.99-cn.1"),
            messageOf(offer),
        )
        assertEquals(
            context.getString(R.string.update_download),
            offer.getButton(AlertDialog.BUTTON_POSITIVE).text.toString(),
        )
        assertEquals(
            context.getString(R.string.later),
            offer.getButton(AlertDialog.BUTTON_NEGATIVE).text.toString(),
        )
        // The offer is only spent once the driver answers it, so an unseen offer is retried.
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
        offer.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    /** Off by default: Home keeps its notice, and nothing interrupts a driver who never asked for the dialog. */
    @Test fun nothingIsOfferedUntilTheDriverTurnsTheDialogOn() {
        UpdateAvailability.clearAllForTest(context)
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))

        val controller = openHome()

        assertFalse(UpdateAvailability.offerDialogEnabled(context))
        assertTrue(offers().isEmpty())
        assertNotNull(homeNotice(controller.get()))
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    @Test fun theSwitchInAboutTurnsTheDialogOn() {
        UpdateAvailability.clearAllForTest(context)
        val state = Bundle().apply { putString("settings_category", "ABOUT") }
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"))
            .create(state).start().resume().also { home = it }
        val title = context.getString(R.string.settings_update_offer_dialog)
        val switch = descendants(controller.get().window.decorView).filterIsInstance<Switch>()
            .single { it.contentDescription == title }

        assertFalse(switch.isChecked)
        switch.performClick()

        assertTrue(UpdateAvailability.offerDialogEnabled(context))
    }

    /** Back on the offer is an answer too: the notice stays on Home and the dialog does not return. */
    @Test fun backOnTheOfferIsNotAskedAgain() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openHome()

        offers().single().cancel()
        idle()
        controller.pause().resume()
        idle()

        assertEquals(1, offers().size)
        assertFalse(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    /** A hand that brushes the screen beside the dialog has not answered it: the offer stays, and is not spent. */
    @Test fun aTouchBesideTheOfferIsNoAnswer() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        openHome()
        val offer = offers().single()

        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val touch = MotionEvent.obtain(now, now, action, -500f, -500f, 0)
            offer.onTouchEvent(touch)
            touch.recycle()
        }
        idle()

        assertTrue(offer.isShowing)
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    /** Download is an answer: it opens About and starts the one download there, which tries Gitee before GitHub. */
    @Test fun downloadOpensAboutAndStartsTheDownloadThere() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val activity = openHome().get()
        val asked = Collections.synchronizedList(mutableListOf<String>())

        // The lookup ends before it opens a connection, so the test sends nothing.
        withoutNetwork(asked) {
            offers().single().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            idle()
            Thread.getAllStackTraces().keys.filter { it.name == "diplay-update-download" }.forEach { it.join(10_000) }
            idle()
        }

        assertFalse(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
        assertEquals("settings", ReflectionHelpers.getField<String>(activity, "page"))
        assertEquals("ABOUT", ReflectionHelpers.getField<Any>(activity, "settingsCategory").toString())
        // Never the saved address: the newest release is looked up at its source.
        assertEquals(listOf("gitee.com", "api.github.com"), asked.distinct())
        assertEquals("FAILED", ReflectionHelpers.getField<Any>(activity, "updateStage").toString())
    }

    /** A driver on CarPlay is not interrupted: Home can be in front while the session runs behind it. */
    @Test fun nothingIsOfferedWhileCarPlayRuns() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        session(running = true)

        val controller = openHome()

        assertTrue(offers().isEmpty())
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))

        // The session ended; the next time Home comes back the release is offered.
        session(running = false)
        controller.pause().resume()
        idle()

        assertEquals(1, offers().size)
    }

    /** CarPlay that comes up by itself with the offer on screen, for example in a split window, closes it. */
    @Test fun carPlayStartingByItselfClosesTheOfferUnanswered() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        openHome()
        val offer = offers().single()

        session(running = true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

        assertFalse(offer.isShowing)
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    /** Covered by CarPlay, a reversing camera or the launcher before an answer: asked again, not spent. */
    @Test fun anOfferCoveredBeforeAnAnswerIsMadeAgain() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openHome()
        val offer = offers().single()

        controller.pause().stop()

        assertFalse(offer.isShowing)
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))

        controller.start().resume()
        idle()

        assertEquals(2, offers().size)
        assertTrue(offers().last().isShowing)
    }

    /** Any start of CarPlay from Home takes the offer down and keeps it away until DiPlay is shown again. */
    @Test fun startingCarPlayClosesTheOfferAndHoldsItForTheNextTime() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openHome()
        val offer = offers().single()

        ReflectionHelpers.callInstanceMethod<Unit>(controller.get(), "connect",
            ClassParameter.from(Boolean::class.java, false), ClassParameter.from(Boolean::class.java, true))
        idle()

        assertFalse(offer.isShowing)
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))

        // Still the same showing of DiPlay, for example back from a permission question: not offered.
        controller.pause().resume()
        idle()
        assertEquals(1, offers().size)

        // DiPlay left the screen and came back without CarPlay: offered again.
        controller.pause().stop().start().resume()
        idle()
        assertEquals(2, offers().size)
    }

    /** The selected iPhone joined Bluetooth: DiPlay starts CarPlay by itself, and the offer stays out of its way. */
    @Test fun aBluetoothStartLeavesTheOfferForTheNextHome() {
        SetupGuide.markSeen(context)
        DiPlayPreferences.saveConnectOnPhoneBluetooth(context, true)
        DiPlayPreferences.savePhone(context, "00:11:22:33:44:55", "Test iPhone")
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.EXISTING_WIFI)
        val controller = openHome()
        val activity = controller.get()
        // Source-only test builds have no authentication assets; exercise the start decision.
        ReflectionHelpers.setField(activity, "setupError", null)
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))

        // A new intent reaches a resumed activity between onPause and onResume.
        controller.pause()
        controller.newIntent(Intent(context, DiPlayActivity::class.java)
            .putExtra(PhoneBluetoothReceiver.EXTRA_AUTO_CONNECT, PhoneBluetoothReceiver.launchToken))
        controller.resume()
        idle()

        assertTrue(generateSequence { shadowOf(activity).nextStartedActivity }.any { intent ->
            intent.component?.className in setOf(CarPlayHostActivity::class.java.name, SameTaskCarPlayHostActivity::class.java.name)
        })
        assertTrue(offers().isEmpty())
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    @Test fun nothingIsOfferedWithoutASavedRelease() {
        openHome()

        assertTrue(offers().isEmpty())
    }

    @Test fun aFoundReleaseIsNotOfferedOutsideHome() {
        val found = release("v0.2.99-cn.1")
        UpdateAvailability.save(context, found)

        openSettings()

        assertTrue(offers().isEmpty())
        assertTrue(UpdateAvailability.shouldPrompt(context, found))
    }

    @Test fun laterIsNotAskedAgainOnTheNextHome() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openHome()
        offers().single().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, offers().size)
    }

    @Test fun aNewerReleaseIsOfferedAgain() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openHome()
        offers().single().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        UpdateAvailability.save(context, release("v0.3.0-cn.1"))
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(2, offers().size)
        assertEquals(
            context.getString(R.string.update_available_dialog_message, "v0.3.0-cn.1"),
            messageOf(offers().last()),
        )
    }

    /** The check runs after Home opened, so **Later** must still leave its notice on Home. */
    @Test fun laterKeepsTheNoticeWhenTheReleaseWasFoundAfterHomeOpened() {
        val controller = openHome()

        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        offers().single().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertNotNull(
            "Home should keep the update notice after Later",
            homeNotice(controller.get()),
        )
    }

    /** Back from Settings lands on Home without resuming the activity, and still offers the release. */
    @Test fun returningToHomeFromSettingsOffersTheRelease() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openSettings()

        assertTrue(offers().isEmpty())
        controller.get().onBackPressedDispatcher.onBackPressed()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            context.getString(R.string.update_available_dialog_message, "v0.2.99-cn.1"),
            messageOf(offers().single()),
        )
    }

    /** Found while the driver was in Settings: Home's notice was drawn before that and is brought in line. */
    @Test fun aReleaseFoundInSettingsIsOfferedAndLeavesTheNotice() {
        val controller = openSettings()
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))

        backToHome(controller.get())
        offers().single().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        idle()

        assertNotNull(homeNotice(controller.get()))
    }

    /** Leaving the setup guide lands on Home without resuming the activity. Connecting from it does not offer. */
    @Test fun closingTheSetupGuideOffersUnlessItConnects() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val activity = openSettings().get()
        fun close(connectNow: Boolean) {
            ReflectionHelpers.setField(activity, "page", "setup")
            ReflectionHelpers.callInstanceMethod<Unit>(activity, "closeSetupGuide",
                ClassParameter.from(Boolean::class.java, connectNow))
            idle()
        }

        close(connectNow = false)
        assertTrue(offers().single().isShowing)

        close(connectNow = true)
        assertFalse(offers().single().isShowing)
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    /** The Settings search builds every page, About included, to index it. That is not a visit to About. */
    @Test fun searchingSettingsDoesNotSpendTheOffer() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openSettings()

        ReflectionHelpers.callInstanceMethod<Any>(controller.get(), "buildSettingsSearchIndex")
        controller.get().onBackPressedDispatcher.onBackPressed()
        idle()

        assertEquals(1, offers().size)
    }

    /** A check or download already under way, or an update ready to install, must not be restarted by the offer. */
    @Test fun anUpdateAlreadyUnderWayIsNotOfferedAgain() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openSettings()
        setUpdateStage(controller.get(), "READY")
        backToHome(controller.get())
        assertTrue(offers().isEmpty())

        for (stage in listOf("CHECKING", "DOWNLOADING", "VERIFYING", "READY")) {
            setUpdateStage(controller.get(), stage)
            controller.pause().resume()
            idle()
            assertTrue(stage, offers().isEmpty())
        }
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))

        // Only the stage held it back.
        setUpdateStage(controller.get(), "IDLE")
        controller.pause().resume()
        idle()
        assertEquals(1, offers().size)
    }

    /** A visit to About answers for the release it shows, not for one found later in the same run of DiPlay. */
    @Test fun aReleaseFoundAfterAVisitToAboutIsStillOffered() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val state = Bundle().apply { putString("settings_category", "ABOUT") }
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"))
            .create(state).start().resume().also { home = it }
        backToHome(controller.get())
        assertTrue(offers().isEmpty())

        UpdateAvailability.save(context, release("v0.3.0-cn.1"))
        controller.pause().resume()
        idle()

        assertEquals(
            context.getString(R.string.update_available_dialog_message, "v0.3.0-cn.1"),
            messageOf(offers().single()),
        )
    }

    /** A manual check that failed in About says nothing about the release the background check finds later. */
    @Test fun aFailedCheckInAboutDoesNotSilenceTheOffer() {
        val controller = openSettings()
        setUpdateStage(controller.get(), "FAILED")
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))

        backToHome(controller.get())

        assertEquals(1, offers().size)
    }

    /** The offer follows the Home page: leaving Home closes it instead of covering the next page. */
    @Test fun leavingHomeClosesTheOffer() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openHome()
        val offer = offers().single()

        controller.newIntent(Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"))
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(offer.isShowing)
        // The driver did not answer it, so it is still news.
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    /** A destroyed activity must not leave the offer's window behind. */
    @Test fun closingTheActivityClosesTheOffer() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val controller = openHome()
        val offer = offers().single()

        controller.pause().stop().destroy()

        assertFalse(offer.isShowing)
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    /** A dialog the driver opened on Home stays; the offer waits for the next visit. */
    @Test fun aDialogTheDriverOpenedIsNotCovered() {
        val controller = openHome()
        val activity = controller.get()
        descendants(activity.window.decorView).filterIsInstance<TextView>()
            .first { it.text == activity.getString(R.string.choose_iphone) }
            .performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val prompt = choosePhoneDialogs().single()

        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(offers().isEmpty())
        assertTrue(prompt.isShowing)
    }

    /** The help for a refused permission is one of Home's dialogs too, and goes with the activity. */
    @Test fun thePermissionHelpIsNotCoveredAndClosesWithTheActivity() {
        val controller = openHome()
        ReflectionHelpers.callInstanceMethod<Unit>(controller.get(), "permissionHelp",
            ClassParameter.from(String::class.java, "Help"), ClassParameter.from(String::class.java, "Text"))
        idle()
        val help = ShadowDialog.getLatestDialog()
        assertTrue(help.isShowing)

        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        controller.pause().resume()
        idle()
        assertTrue(offers().isEmpty())
        assertTrue(help.isShowing)

        controller.pause().stop().destroy()
        assertFalse(help.isShowing)
    }

    /** Turning the background check off stops the interruption; the cached notice stays on Home. */
    @Test fun aDisabledBackgroundCheckLeavesOnlyTheNotice() {
        UpdateAvailability.saveBackgroundChecksEnabled(context, false)
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))

        val controller = openHome()

        assertTrue(offers().isEmpty())
        assertNotNull(homeNotice(controller.get()))
    }

    /** The automatic connection owns the launch, so the offer waits for the next return to Home. */
    @Test fun autoConnectOnLaunchLeavesTheOfferForTheNextHome() {
        SetupGuide.markSeen(context)
        DiPlayPreferences.saveAutoConnect(context, true)
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))

        val controller = Robolectric.buildActivity(DiPlayActivity::class.java, Intent(Intent.ACTION_MAIN)).create()
        home = controller
        ReflectionHelpers.setField(controller.get(), "setupError", null)
        controller.start().resume()
        idle()

        assertTrue(offers().isEmpty())
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.99-cn.1")))
    }

    /** About carries the release the offer names, without asking the driver to check again. */
    @Test fun aboutOffersACachedReleaseWithoutAnotherCheck() {
        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        val state = Bundle().apply { putString("settings_category", "ABOUT") }
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"))
            .create(state).start().resume().also { home = it }

        assertNotNull(
            "About should offer the cached release without another check",
            descendants(controller.get().window.decorView).filterIsInstance<TextView>()
                .singleOrNull { it.text == context.getString(R.string.update_download) },
        )
    }

    /** About said "up to date" earlier; a release the daily check finds later must not appear under that text. */
    @Test fun aCachedReleaseReplacesAnEarlierUpToDate() {
        val state = Bundle().apply { putString("settings_category", "ABOUT") }
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"))
            .create(state).start().resume().also { home = it }
        // As the manual check leaves it when nothing newer exists.
        ReflectionHelpers.setField(controller.get(), "updateMessage", context.getString(R.string.update_up_to_date))

        UpdateAvailability.save(context, release("v0.2.99-cn.1"))
        controller.pause().stop().start().resume()
        idle()

        val texts = descendants(controller.get().window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(context.getString(R.string.update_download) in texts)
        assertFalse(context.getString(R.string.update_up_to_date) in texts)
    }

    /** Refuses every request before a connection is opened, and notes the host that was asked. */
    private fun withoutNetwork(asked: MutableList<String>, block: () -> Unit) {
        val before = ProxySelector.getDefault()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> {
                asked += uri.host
                throw IllegalArgumentException("no network in this test")
            }
            override fun connectFailed(uri: URI, address: SocketAddress, failure: IOException) = Unit
        })
        try { block() } finally { ProxySelector.setDefault(before) }
    }

    private fun choosePhoneDialogs(): List<AlertDialog> {
        val titles: Set<String?> = setOf(
            context.getString(R.string.wireless_carplay_2),
            context.getString(R.string.turn_on_bluetooth),
            context.getString(R.string.pair_your_iphone),
            context.getString(R.string.choose_your_iphone),
        )
        return ShadowDialog.getShownDialogs().filterIsInstance<AlertDialog>()
            .filter { it.isShowing && shadowOf(it).title?.toString() in titles }
    }

    private fun homeNotice(activity: DiPlayActivity): TextView? =
        descendants(activity.window.decorView).filterIsInstance<TextView>()
            .singleOrNull { it.text == activity.getString(R.string.update_available_home) }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            yieldAll(descendants(view.getChildAt(index)))
        }
    }

    /** Back until Home shows: a compact Settings screen goes through its overview first. */
    private fun backToHome(activity: DiPlayActivity) {
        repeat(3) {
            if (ReflectionHelpers.getField<String>(activity, "page") != "home") activity.onBackPressedDispatcher.onBackPressed()
        }
        idle()
        assertEquals("home", ReflectionHelpers.getField<String>(activity, "page"))
    }

    private fun setUpdateStage(activity: DiPlayActivity, name: String) {
        val stage = DiPlayActivity::class.java.declaredClasses.first { it.simpleName == "UpdateStage" }
        val value = stage.enumConstants?.firstOrNull { it.toString() == name }
            ?: error("UpdateStage.$name is missing")
        ReflectionHelpers.setField(activity, "updateStage", value)
    }
}
