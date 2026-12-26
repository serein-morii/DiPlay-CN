package com.shilapi.xcertplay.update

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25, 29, 35])
class UpdateAvailabilityTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @After fun clear() = UpdateAvailability.clearAllForTest(context)

    @Test fun persistsAReleaseThatIsNewerThanTheInstalledBuild() {
        val release = release("v0.2.16-cn.1")
        UpdateAvailability.save(context, release)

        assertEquals(release, UpdateAvailability.available(context, "0.2.15"))
    }

    @Test fun removesAReleaseAfterTheAppCatchesUp() {
        UpdateAvailability.save(context, release("v0.2.16-cn.1"))

        assertNull(UpdateAvailability.available(context, "0.2.16-cn.1"))
        assertNull(UpdateAvailability.available(context, "0.2.15"))
    }

    @Test fun discardsAnOfficialApkCachedBeforeCnSourcesWereConnected() {
        UpdateAvailability.save(context, UpdateRelease(
            tagName = "v0.2.18",
            apkName = "DiPlay-0.2.18.apk",
            apkUrl = "https://example.com/official.apk",
            checksumsUrl = "https://example.com/SHA256SUMS.txt",
        ))

        assertNull(UpdateAvailability.available(context, "0.2.17-cn.2"))
        assertTrue(UpdateAvailability.report(context, 10_000L).contains("cachedRelease=none"))
    }

    @Test fun clearingRemovesEverythingTheReleaseSaved() {
        val before = stored()
        UpdateAvailability.save(context, release("v0.2.16"))
        assertTrue(stored().size > before.size)

        UpdateAvailability.clear(context)
        assertEquals(before, stored())
    }

    @Test fun backgroundChecksDefaultOnAndPersistTheChoice() {
        assertTrue(UpdateAvailability.backgroundChecksEnabled(context))
        UpdateAvailability.saveBackgroundChecksEnabled(context, false)
        assertFalse(UpdateAvailability.backgroundChecksEnabled(context))
    }

    @Test fun reportShowsStateWithRelativeAges() {
        assertEquals(
            "Update check: background=on; lastSuccess=never; cachedRelease=none; offerDialog=off; promptedFor=none; " +
                "lastResult=none (never); lastInstall=none (never)",
            UpdateAvailability.report(context, 10_000_000L),
        )
        UpdateAvailability.save(context, release("v0.2.16-cn.1"))
        UpdateAvailability.recordAttempt(context, 10_000_000L - 5 * 60_000)
        UpdateAvailability.recordResult(context, 10_000_000L - 60_000, "no validated network (attempt 2)")
        UpdateAvailability.recordInstall(context, 10_000_000L - 2 * 60_000, "chooser uri=public installers=2")
        UpdateAvailability.saveBackgroundChecksEnabled(context, false)
        assertEquals(
            "Update check: background=off; lastSuccess=5 min ago; cachedRelease=v0.2.16-cn.1; offerDialog=off; promptedFor=none; " +
                "lastResult=no validated network (attempt 2) (1 min ago); " +
                "lastInstall=chooser uri=public installers=2 (2 min ago)",
            UpdateAvailability.report(context, 10_000_000L),
        )
    }

    @Test fun theOfferDialogIsShownOncePerVersion() {
        val release = release("v0.2.16")
        assertTrue(UpdateAvailability.shouldPrompt(context, release))
        UpdateAvailability.recordPrompt(context, release)

        assertFalse(UpdateAvailability.shouldPrompt(context, release))
        // A newer release is news again.
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.17")))
        // A release that disappears and comes back is not offered twice.
        UpdateAvailability.clear(context)
        assertFalse(UpdateAvailability.shouldPrompt(context, release))
        assertEquals(
            "Update check: background=on; lastSuccess=never; cachedRelease=none; offerDialog=off; promptedFor=v0.2.16; " +
                "lastResult=none (never); lastInstall=none (never)",
            UpdateAvailability.report(context, 10_000_000L),
        )
    }

    @Test fun theOfferDialogIsOffUntilTurnedOn() {
        assertFalse(UpdateAvailability.offerDialogEnabled(context))
        UpdateAvailability.saveOfferDialogEnabled(context, true)
        assertTrue(UpdateAvailability.offerDialogEnabled(context))
        assertTrue("offerDialog=on" in UpdateAvailability.report(context, 10_000_000L))
        // Clearing a release that is gone keeps the driver's choice.
        UpdateAvailability.clear(context)
        assertTrue(UpdateAvailability.offerDialogEnabled(context))
    }

    @Test fun aWithdrawnReleaseIsNotOfferedTwice() {
        UpdateAvailability.recordPrompt(context, release("v0.2.17"))

        // v0.2.17 was withdrawn: the older release that takes its place is not news,
        assertFalse(UpdateAvailability.shouldPrompt(context, release("v0.2.16")))
        // and v0.2.17 is not offered a second time when it returns.
        assertFalse(UpdateAvailability.shouldPrompt(context, release("v0.2.17")))
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.18")))
    }

    @Test fun aRetaggedReleaseIsNotOfferedAgain() {
        UpdateAvailability.recordPrompt(context, release("v0.2.16"))

        // GitHub can retag the same build without making it news again.
        assertFalse(UpdateAvailability.shouldPrompt(context, release("0.2.16")))
        assertTrue(UpdateAvailability.shouldPrompt(context, release("v0.2.17")))
    }

    @Test fun checksAtMostOncePerDayButRecoversFromAClockReset() {
        val now = 10L * UpdateAvailability.CHECK_INTERVAL_MILLIS
        assertTrue(UpdateAvailability.shouldCheck(context, now))
        UpdateAvailability.recordAttempt(context, now)

        assertFalse(UpdateAvailability.shouldCheck(context, now + UpdateAvailability.CHECK_INTERVAL_MILLIS - 1))
        assertTrue(UpdateAvailability.shouldCheck(context, now + UpdateAvailability.CHECK_INTERVAL_MILLIS))
        assertTrue(UpdateAvailability.shouldCheck(context, now - 1))
    }

    private fun stored() = context.getSharedPreferences("diplay_update_availability", Context.MODE_PRIVATE).all.keys.toSet()

    private fun release(tag: String) = UpdateRelease(
        tagName = tag,
        apkName = "DiPlay-cn-$tag.apk",
        apkUrl = "https://example.com/DiPlay-cn-$tag.apk",
        checksumsUrl = "https://example.com/DiPlay-cn-$tag.apk.sha256",
    )
}
