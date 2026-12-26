package com.shilapi.xcertplay

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateChecksums
import com.shilapi.xcertplay.update.UpdateRelease
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w900dp-h600dp-land")
class ManualUpdateUiTest {
    private val application: Application = RuntimeEnvironment.getApplication()
    private val publicCopy = Uri.parse("content://media/external/downloads/42")

    @After fun clear() = UpdateAvailability.clearAllForTest(application)

    @Test fun settingsAboutDisplaysInstalledVersionAndCheckAction() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        openAboutCategory(activity)

        val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
        val installedVersion = ReflectionHelpers.callInstanceMethod<String>(activity, "version")
        val installedText = activity.getString(R.string.update_installed_version, installedVersion)
        assertTrue(views.any { it.text == installedText })
        assertTrue(views.any { it.text == activity.getString(R.string.update_check) })

        controller.pause().stop().destroy()
    }

    @Test fun checkForUpdatesBehaviorallySucceedsWhenNewerReleaseFound() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        val expectedRelease = UpdateRelease(
            tagName = "v99.0.0-cn.1",
            apkName = "DiPlay-cn-v99.0.0-cn.1.apk",
            apkUrl = "https://example.com/DiPlay.apk",
            checksumsUrl = "https://example.com/SHA256SUMS.txt",
            releaseNotes = "New features and performance improvements.",
        )
        activity.latestReleaseSupplier = { expectedRelease }

        openAboutCategory(activity)

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "checkForUpdates")
        waitForUpdateThreads()

        assertEquals("AVAILABLE", ReflectionHelpers.getField<Any>(activity, "updateStage").toString())
        assertEquals(expectedRelease, ReflectionHelpers.getField<UpdateRelease>(activity, "updateRelease"))
        assertEquals(expectedRelease, UpdateAvailability.available(application, "0.1.0"))

        val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
        assertTrue(views.any { it.text == activity.getString(R.string.update_latest_version, "v99.0.0-cn.1") })
        assertTrue(views.any { it.text == "New features and performance improvements." })
        assertTrue(views.any { it.text == activity.getString(R.string.update_download) })

        controller.pause().stop().destroy()
    }

    @Test fun checkForUpdatesBehaviorallyClearsStaleAvailabilityWhenServerReturnsNull() {
        val staleRelease = UpdateRelease(
            tagName = "v99.0.0-cn.1",
            apkName = "DiPlay-cn-v99.0.0-cn.1.apk",
            apkUrl = "https://example.com/DiPlay.apk",
            checksumsUrl = "https://example.com/SHA256SUMS.txt",
        )
        UpdateAvailability.save(application, staleRelease)

        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        activity.latestReleaseSupplier = { null }

        openAboutCategory(activity)
        assertTrue(shows(activity, activity.getString(R.string.update_download)))

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "checkForUpdates")
        waitForUpdateThreads()

        val installedVersion = ReflectionHelpers.callInstanceMethod<String>(activity, "version")
        assertEquals("UP_TO_DATE", stage(activity))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "availableUpdate"))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "updateRelease"))
        assertNull(UpdateAvailability.available(application, installedVersion))

        assertTrue(shows(activity, activity.getString(R.string.update_installed_version, installedVersion)))
        assertTrue(shows(activity, activity.getString(R.string.update_up_to_date)))
        assertTrue(shows(activity, activity.getString(R.string.update_check)))
        // The lookup only says that nothing is newer. It names no release, so the row names none.
        assertFalse(shows(activity, activity.getString(R.string.update_latest_version, installedVersion)))
        assertFalse(shows(activity, activity.getString(R.string.update_download)))

        controller.pause().stop().destroy()
    }

    @Test fun checkForUpdatesBehaviorallyHandlesNetworkFailure() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        activity.latestReleaseSupplier = { throw UnknownHostException("api.github.com") }

        openAboutCategory(activity)

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "checkForUpdates")
        waitForUpdateThreads()

        assertEquals("FAILED", ReflectionHelpers.getField<Any>(activity, "updateStage").toString())
        assertEquals(activity.getString(R.string.update_no_internet), ReflectionHelpers.getField<String>(activity, "updateMessage"))

        val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
        assertTrue(views.any { it.text == activity.getString(R.string.update_no_internet) })

        controller.pause().stop().destroy()
    }

    @Test fun downloadUpdateBehaviorallyClearsAvailabilityWhenServerReturnsNullAndDoesNotDownload() {
        val cachedRelease = UpdateRelease(
            tagName = "v99.0.0-cn.1",
            apkName = "DiPlay-cn-v99.0.0-cn.1.apk",
            apkUrl = "https://example.com/DiPlay.apk",
            checksumsUrl = "https://example.com/SHA256SUMS.txt",
        )
        UpdateAvailability.save(application, cachedRelease)

        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        activity.latestReleaseSupplier = { null }

        openAboutCategory(activity)

        button(activity, R.string.update_download).performClick()
        waitForUpdateThreads()

        val installedVersion = ReflectionHelpers.callInstanceMethod<String>(activity, "version")
        assertEquals("UP_TO_DATE", stage(activity))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "updateRelease"))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "availableUpdate"))
        assertNull(UpdateAvailability.available(application, installedVersion))

        val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
        assertTrue(views.any { it.text == activity.getString(R.string.update_up_to_date) })

        controller.pause().stop().destroy()
    }

    @Test fun aSavedReleaseIsOfferedWithoutChangingStateWhileTheRowIsBuilt() {
        val saved = release(notes = "Fixes wireless CarPlay over the car hotspot.")
        UpdateAvailability.save(application, saved)
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        // The Settings search builds the About page detached; that must not start the update flow.
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.callInstanceMethod<Any>(activity, "buildSettingsSearchIndex")
        assertEquals("IDLE", stage(activity))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "updateRelease"))

        openAboutCategory(activity)
        assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.0-cn.1")))
        assertTrue(shows(activity, "Fixes wireless CarPlay over the car hotspot."))
        assertTrue(shows(activity, activity.getString(R.string.update_download)))
        assertTrue(shows(activity, activity.getString(R.string.update_check)))

        controller.pause().stop().destroy()
    }

    @Test fun aReleaseWithoutNotesSaysSo() {
        UpdateAvailability.save(application, release())
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        openAboutCategory(activity)

        assertTrue(shows(activity, activity.getString(R.string.update_release_notes)))
        assertTrue(shows(activity, activity.getString(R.string.update_no_release_notes)))

        controller.pause().stop().destroy()
    }

    @Test fun theUpToDateTextFollowsALanguageChange() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        activity.latestReleaseSupplier = { null }
        openAboutCategory(activity)
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()
        val english = activity.getString(R.string.update_up_to_date)
        assertTrue(shows(activity, english))

        // Some head units put another language into a running activity's resources; the next render
        // applies the chosen one again. The state is not a stored sentence, so it survives that.
        AppLocale.save(application, AppLocale.SPANISH)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")

        val spanish = activity.getString(R.string.update_up_to_date)
        assertFalse(english == spanish)
        assertEquals("UP_TO_DATE", stage(activity))
        assertTrue(shows(activity, spanish))
        assertFalse(shows(activity, english))

        controller.pause().stop().destroy()
    }

    @Test fun aReadyDownloadSurvivesACheckThatFailsOrFindsTheSameRelease() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        val downloaded = release()
        makeReady(activity, downloaded)
        openAboutCategory(activity)
        val install = activity.getString(R.string.update_install, "v99.0.0-cn.1")
        assertTrue(shows(activity, install))

        activity.latestReleaseSupplier = { throw UnknownHostException("api.github.com") }
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()

        assertEquals("READY", stage(activity))
        assertTrue(shows(activity, install))
        assertTrue(shows(activity, activity.getString(R.string.update_no_internet)))

        activity.latestReleaseSupplier = { downloaded.copy(releaseNotes = "Same release, read again.") }
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()

        assertEquals("READY", stage(activity))
        assertTrue(shows(activity, install))
        assertFalse(shows(activity, activity.getString(R.string.update_no_internet)))

        controller.pause().stop().destroy()
    }

    @Test fun aNewerReleaseReplacesAReadyDownload() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        makeReady(activity, release())
        openAboutCategory(activity)

        activity.latestReleaseSupplier = { newerRelease() }
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()

        assertEquals("AVAILABLE", stage(activity))
        assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.1-cn.1")))
        assertTrue(shows(activity, activity.getString(R.string.update_download)))
        assertFalse(shows(activity, activity.getString(R.string.update_install, "v99.0.0-cn.1")))

        controller.pause().stop().destroy()
    }

    @Test fun aReleaseTheBackgroundCheckFoundLaterReplacesTheOneThisActivityRead() {
        UpdateAvailability.save(application, release(notes = "Old notes."))
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        // The driver taps "Update available" on Home and leaves without a download.
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "openAvailableUpdate",
            ReflectionHelpers.ClassParameter.from(UpdateRelease::class.java, release(notes = "Old notes.")))
        assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.0-cn.1")))

        controller.pause().stop()
        UpdateAvailability.save(application, newerRelease(notes = "New notes."))
        controller.start().resume()

        assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.1-cn.1")))
        assertTrue(shows(activity, "New notes."))
        assertFalse(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.0-cn.1")))
        assertTrue(shows(activity, activity.getString(R.string.update_download)))

        controller.pause().stop().destroy()
    }

    @Test fun aReadyDownloadStaysInstallableWhateverTheBackgroundCheckFinds() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        makeReady(activity, release())
        openAboutCategory(activity)

        controller.pause().stop()
        UpdateAvailability.save(application, newerRelease())
        controller.start().resume()

        assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.1-cn.1")))
        assertTrue(shows(activity, activity.getString(R.string.update_install, "v99.0.0-cn.1")))
        assertTrue(shows(activity, activity.getString(R.string.update_check)))

        // Nor does a withdrawn release take the verified file away; it is only not called the latest one.
        controller.pause().stop()
        UpdateAvailability.clear(application)
        controller.start().resume()
        assertTrue(shows(activity, activity.getString(R.string.update_install, "v99.0.0-cn.1")))
        assertFalse(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.0-cn.1")))

        controller.pause().stop().destroy()
    }

    @Test fun aReleaseFoundAfterAnUpToDateResultIsOffered() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        activity.latestReleaseSupplier = { null }
        openAboutCategory(activity)
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()
        assertEquals("UP_TO_DATE", stage(activity))

        controller.pause().stop()
        UpdateAvailability.save(application, release())
        controller.start().resume()

        assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.0-cn.1")))
        assertTrue(shows(activity, activity.getString(R.string.update_download)))
        assertFalse(shows(activity, activity.getString(R.string.update_up_to_date)))

        controller.pause().stop().destroy()
    }

    @Test fun aWithdrawnReleaseIsNoLongerOffered() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        activity.latestReleaseSupplier = { release() }
        openAboutCategory(activity)
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()
        assertTrue(shows(activity, activity.getString(R.string.update_download)))

        // The background check found nothing newer while DiPlay was off screen.
        controller.pause().stop()
        UpdateAvailability.clear(application)
        controller.start().resume()
        assertFalse(shows(activity, activity.getString(R.string.update_download)))
        assertFalse(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.0-cn.1")))
        assertTrue(shows(activity, activity.getString(R.string.update_check)))

        // The same from the button in About.
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()
        assertTrue(shows(activity, activity.getString(R.string.update_download)))
        activity.latestReleaseSupplier = { null }
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()
        assertEquals("UP_TO_DATE", stage(activity))
        assertTrue(shows(activity, activity.getString(R.string.update_up_to_date)))
        assertFalse(shows(activity, activity.getString(R.string.update_download)))

        controller.pause().stop().destroy()
    }

    @Test fun theNotesAreShownOnlyWithAReleaseThatCanBeDownloaded() {
        UpdateAvailability.save(application, release(notes = "Short notes."))
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        val answer = CountDownLatch(1)
        activity.latestReleaseSupplier = { answer.await(10, TimeUnit.SECONDS); throw UnknownHostException("api.github.com") }
        openAboutCategory(activity)
        assertTrue(shows(activity, "Short notes."))

        button(activity, R.string.update_check).performClick()
        assertEquals("CHECKING", stage(activity))
        assertFalse(shows(activity, "Short notes."))

        answer.countDown()
        waitForUpdateThreads()
        assertEquals("FAILED", stage(activity))
        assertFalse(shows(activity, "Short notes."))

        controller.pause().stop().destroy()
    }

    @Test fun theRowNamesTheReleaseThatIsDownloading() {
        val requested = CountDownLatch(1)
        val deliver = CountDownLatch(1)
        serveUpdate(beforeApk = { requested.countDown(); deliver.await(10, TimeUnit.SECONDS) }) { served ->
            // The saved release is a day old; the lookup before the download finds a newer one.
            UpdateAvailability.save(application, release().copy(tagName = "v98.0.0-cn.1", apkName = "DiPlay-cn-v98.0.0-cn.1.apk"))
            val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
            val activity = controller.get()
            activity.latestReleaseSupplier = { served }
            openAboutCategory(activity)
            assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v98.0.0-cn.1")))
            button(activity, R.string.update_download).performClick()
            assertTrue(requested.await(10, TimeUnit.SECONDS))
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertEquals("DOWNLOADING", stage(activity))
            assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.0-cn.1")))
            assertEquals(served, UpdateAvailability.available(application, "0.1.0"))

            deliver.countDown()
            waitForUpdateThreads()
            assertEquals("READY", stage(activity))
            assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.0-cn.1")))
            assertTrue(shows(activity, activity.getString(R.string.update_install, "v99.0.0-cn.1")))

            controller.pause().stop().destroy()
        }
    }

    @Test fun aCheckWhileTheInstallIsPreparedDoesNotCancelIt() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        makeReady(activity, release())
        openAboutCategory(activity)

        for (failing in listOf(false, true)) {
            val prepared = holdInstall(activity)
            button(activity, activity.getString(R.string.update_install, "v99.0.0-cn.1")).performClick()
            activity.latestReleaseSupplier = { if (failing) throw UnknownHostException("api.github.com") else release() }
            button(activity, R.string.update_check).performClick()
            waitForUpdateThreads()
            assertEquals("READY", stage(activity))
            assertNull(startedInstall())

            prepared.single().run()
            assertEquals(publicCopy, startedInstall()?.data)
        }

        controller.pause().stop().destroy()
    }

    @Test fun anInstallOfAReplacedDownloadDoesNotOpenTheInstaller() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        makeReady(activity, release())
        openAboutCategory(activity)

        val prepared = holdInstall(activity)
        button(activity, activity.getString(R.string.update_install, "v99.0.0-cn.1")).performClick()
        activity.latestReleaseSupplier = { newerRelease() }
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()
        assertTrue(shows(activity, activity.getString(R.string.update_download)))

        prepared.single().run()
        assertNull(startedInstall())

        controller.pause().stop().destroy()
    }

    @Test fun anInstallThatANewDownloadReplacedDoesNotOpenTheInstaller() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        makeReady(activity, release())
        openAboutCategory(activity)

        val prepared = holdInstall(activity)
        button(activity, activity.getString(R.string.update_install, "v99.0.0-cn.1")).performClick()
        // "Update available" on Home leads back to Download. The new attempt fails and leaves no file behind.
        UpdateAvailability.save(application, release())
        controller.pause().resume()
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "openAvailableUpdate",
            ReflectionHelpers.ClassParameter.from(UpdateRelease::class.java, release()))
        activity.latestReleaseSupplier = { throw UnknownHostException("api.github.com") }
        button(activity, R.string.update_download).performClick()
        waitForUpdateThreads()
        assertEquals("FAILED", stage(activity))

        prepared.single().run()
        assertNull(startedInstall())

        controller.pause().stop().destroy()
    }

    @Test fun aHostThatCannotBeReachedIsNamedInPlainWords() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        openAboutCategory(activity)

        for (failure in listOf(
            SocketTimeoutException("timeout"),
            NoRouteToHostException("Host unreachable"),
            // What Android reports when the connection is cut while the secure connection is set up.
            SSLHandshakeException("connection closed"),
        )) {
            activity.latestReleaseSupplier = { throw failure }
            button(activity, R.string.update_check).performClick()
            waitForUpdateThreads()

            assertEquals("FAILED", stage(activity))
            assertTrue(shows(activity, activity.getString(R.string.update_no_internet)))
        }

        controller.pause().stop().destroy()
    }

    @Test fun aRefusedCertificateKeepsItsOwnReason() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        openAboutCategory(activity)
        // A wrong car clock ends here. The internet connection works, so the row must not blame it.
        activity.latestReleaseSupplier = {
            throw SSLHandshakeException("Chain validation failed").apply { initCause(CertificateException("Chain validation failed")) }
        }
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()

        assertEquals("FAILED", stage(activity))
        assertTrue(shows(activity, "Chain validation failed"))
        assertFalse(shows(activity, activity.getString(R.string.update_no_internet)))

        controller.pause().stop().destroy()
    }

    @Test fun aDownloadIsInstallableOnlyWhenItsChecksumMatches() {
        for (matches in listOf(true, false)) serveUpdate(matchingChecksum = matches) { served ->
            UpdateAvailability.save(application, served)
            val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
            val activity = controller.get()
            activity.latestReleaseSupplier = { served }
            openAboutCategory(activity)

            button(activity, R.string.update_download).performClick()
            waitForUpdateThreads()

            assertEquals(if (matches) "READY" else "FAILED", stage(activity))
            assertEquals(matches, shows(activity, activity.getString(R.string.update_install, "v99.0.0-cn.1")))
            assertEquals(matches, ReflectionHelpers.getField<File?>(activity, "updateFile")?.isFile == true)

            controller.pause().stop().destroy()
        }
    }

    @Test fun aDownloadThatACheckReplacedDoesNotMoveTheRowWhenItEnds() {
        val requested = CountDownLatch(1)
        val deliver = CountDownLatch(1)
        serveUpdate(beforeApk = { requested.countDown(); deliver.await(10, TimeUnit.SECONDS) }) { served ->
            UpdateAvailability.save(application, served)
            val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
            val activity = controller.get()
            activity.latestReleaseSupplier = { served }
            openAboutCategory(activity)
            button(activity, R.string.update_download).performClick()
            assertTrue(requested.await(10, TimeUnit.SECONDS))

            // Back on Home, "Update available" opens the row again, now with a check next to the download.
            ReflectionHelpers.callInstanceMethod<Unit>(activity, "openAvailableUpdate",
                ReflectionHelpers.ClassParameter.from(UpdateRelease::class.java, served))
            button(activity, R.string.update_check).performClick()
            waitForUpdateThreads("diplay-update-check")
            assertEquals("AVAILABLE", stage(activity))

            deliver.countDown()
            waitForUpdateThreads()
            ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")

            assertEquals("AVAILABLE", stage(activity))
            assertTrue(shows(activity, activity.getString(R.string.update_download)))
            assertTrue(shows(activity, activity.getString(R.string.update_check)))

            controller.pause().stop().destroy()
        }
    }

    /** Serves an APK and its checksum file on the loopback address while [test] runs. */
    private fun serveUpdate(
        matchingChecksum: Boolean = true,
        beforeApk: () -> Unit = {},
        test: (UpdateRelease) -> Unit,
    ) {
        val staged = File(application.filesDir, "update/v99.0.0-cn.1/.DiPlay-cn-v99.0.0-cn.1.apk.partial.apk")
        shadowOf(application.packageManager).setPackageArchiveInfo(staged.absolutePath,
            android.content.pm.PackageInfo().apply { packageName = application.packageName })
        val apk = ByteArray(100 * 1024) { (it % 251).toByte() }
        val hash = if (matchingChecksum) UpdateChecksums.sha256Hex(apk.inputStream()) else "0".repeat(64)
        val workers = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        fun serve(path: String, bytes: ByteArray, before: () -> Unit) = server.createContext(path) { exchange ->
            before()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        serve("/apk", apk, beforeApk)
        serve("/sums", "$hash  DiPlay-cn-v99.0.0-cn.1.apk\n".toByteArray()) {}
        server.executor = workers
        server.start()
        try {
            val root = "http://${server.address.hostString}:${server.address.port}"
            test(release().copy(apkUrl = "$root/apk", checksumsUrl = "$root/sums"))
        } finally {
            server.stop(0)
            workers.shutdownNow()
        }
    }

    private fun release(notes: String = "") = UpdateRelease(
        tagName = "v99.0.0-cn.1",
        apkName = "DiPlay-cn-v99.0.0-cn.1.apk",
        apkUrl = "https://example.com/DiPlay.apk",
        checksumsUrl = "https://example.com/SHA256SUMS.txt",
        releaseNotes = notes,
    )

    private fun newerRelease(notes: String = "") =
        release(notes).copy(tagName = "v99.0.1-cn.1", apkName = "DiPlay-cn-v99.0.1-cn.1.apk")

    /** Gives the ready download a public copy with the same bytes and holds the check of that copy. */
    private fun holdInstall(activity: DiPlayActivity): List<Runnable> {
        ReflectionHelpers.getField<File>(activity, "updateFile").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
        ReflectionHelpers.setField(activity, "updateSavedUri", publicCopy)
        shadowOf(activity.contentResolver).registerInputStream(publicCopy, ByteArrayInputStream(byteArrayOf(1)))
        return mutableListOf<Runnable>().also { held -> activity.updateInstallWorker = { held += it } }
    }

    /** The installer DiPlay opened since the last call, or null. */
    private fun startedInstall(): Intent? = generateSequence { shadowOf(application).nextStartedActivity }
        .toList().singleOrNull { it.type == "application/vnd.android.package-archive" }

    private fun stage(activity: DiPlayActivity) = ReflectionHelpers.getField<Any>(activity, "updateStage").toString()

    /** Puts the activity where a finished, verified download leaves it. */
    private fun makeReady(activity: DiPlayActivity, release: UpdateRelease) {
        val stage = DiPlayActivity::class.java.getDeclaredField("updateStage").apply { isAccessible = true }
        stage.set(activity, stage.type.enumConstants!!.single { it.toString() == "READY" })
        ReflectionHelpers.setField(activity, "updateRelease", release)
        ReflectionHelpers.setField(activity, "updateFile", File(activity.cacheDir, "update/test/${release.apkName}"))
    }

    private fun shows(activity: DiPlayActivity, text: String) =
        descendants(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString() == text }

    private fun button(activity: DiPlayActivity, title: Int) = button(activity, activity.getString(title))

    private fun button(activity: DiPlayActivity, title: String) =
        descendants(activity.window.decorView).filterIsInstance<Button>().single { it.text.toString() == title }

    private fun openAboutCategory(activity: DiPlayActivity) {
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.setField(activity, "settingsCategory", SettingsCategory.ABOUT)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
    }

    private fun waitForUpdateThreads(name: String = "diplay-update-") {
        Thread.getAllStackTraces().keys
            .filter { it.name.startsWith(name) }
            .forEach { runCatching { it.join(10_000) } }
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            yieldAll(descendants(view.getChildAt(index)))
        }
    }
}
