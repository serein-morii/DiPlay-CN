package com.shilapi.xcertplay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** The Car home button leaves DiPlay without closing it, also when the head unit refuses the start (#610, #1408). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarHomeStartTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var screen: DiPlayActivity? = null

    /** Refuses the start the way the two head units did. */
    open class RefusingActivity : Activity() {
        val backRequests = mutableListOf<Boolean>()

        override fun startActivity(intent: Intent?) {
            throw IllegalStateException("Can't change activity type once set: { mBounds=Rect(0, 0 - 1920, 630) }")
        }

        override fun moveTaskToBack(nonRoot: Boolean): Boolean {
            backRequests += nonRoot
            return true
        }
    }

    class StuckActivity : RefusingActivity() {
        override fun moveTaskToBack(nonRoot: Boolean): Boolean = throw IllegalStateException("task")
    }

    @Before fun setUp() = CarHomeStart.reset()

    @After fun tearDown() {
        screen?.finish()
        CarHomeStart.reset()
    }

    @Test fun theButtonOpensTheHomeScreenInItsOwnTask() {
        pressCarHome()

        val started = shadowOf(screen).nextStartedActivity
        assertEquals(Intent.ACTION_MAIN, started.action)
        assertEquals(setOf(Intent.CATEGORY_HOME), started.categories)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertFalse(report().any { it.startsWith("Car home button: ") })
    }

    @Test fun aRefusedStartKeepsDiPlayOpenAndIsInTheReport() {
        // Nothing answers HOME here, so startActivity throws out of the button's own click handler.
        shadowOf(context).checkActivities(true)

        pressCarHome()

        assertFalse(screen!!.isFinishing)
        val line = report().single { it.startsWith("Car home button: ") }
        assertTrue(line, Regex("Car home button: last refused atEpochMs=\\d+ failureClass=ActivityNotFoundException " +
            "movedToBack=(true|false)").matches(line))
        assertEquals(line, DiagnosticRedactor.redact(line))
    }

    @Test fun aRefusedStartMovesDiPlayToTheBack() {
        val activity = Robolectric.buildActivity(RefusingActivity::class.java).setup().get()

        CarHomeStart.open(activity)

        assertEquals(listOf(true), activity.backRequests)
        val line = CarHomeStart.report().orEmpty()
        assertTrue(line, line.endsWith(" failureClass=IllegalStateException movedToBack=true"))
    }

    @Test fun aHeadUnitThatRefusesBothKeepsDiPlayOpen() {
        val activity = Robolectric.buildActivity(StuckActivity::class.java).setup().get()
        assertNull(CarHomeStart.report())

        CarHomeStart.open(activity)

        assertFalse(activity.isFinishing)
        val line = CarHomeStart.report().orEmpty()
        assertTrue(line, line.endsWith(" failureClass=IllegalStateException movedToBack=false"))
    }

    private fun pressCarHome() {
        val home = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "home")).setup().get().also { screen = it }
        val label = descendants(home.window.decorView).filterIsInstance<TextView>()
            .single { it.text == home.getString(R.string.car_home) }
        generateSequence<View>(label) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick()
    }

    private fun report(): List<String> = ReflectionHelpers.callInstanceMethod<String>(screen, "diagnosticReportText",
        ReflectionHelpers.ClassParameter.from(Context::class.java, context)).lines()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
