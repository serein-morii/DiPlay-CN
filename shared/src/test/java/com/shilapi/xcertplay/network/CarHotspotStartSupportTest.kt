package com.shilapi.xcertplay.network

import android.os.Build
import android.os.ResultReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks [CarHotspotStartMain.supported] against the platform's own classes, which the helper reaches by reflection. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class CarHotspotStartSupportTest {
    @Test
    @Config(sdk = [25, 26, 27, 28, 29])
    fun connectivityStartIsSupportedOnlyWhereItTakesTheCallerPackage() {
        val start = Class.forName("android.net.IConnectivityManager").methods.any {
            it.name == "startTethering" && it.parameterTypes.contentEquals(arrayOf(
                Int::class.javaPrimitiveType, ResultReceiver::class.java, Boolean::class.javaPrimitiveType, String::class.java))
        }
        assertEquals("Android ${Build.VERSION.SDK_INT}", start, CarHotspotStartMain.supported())
    }

    @Test
    @Config(sdk = [30, 33])
    fun tetheringManagerServesAndroid11AndLater() {
        assertNotNull(Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
            .getConstructor(Int::class.javaPrimitiveType))
        assertEquals(true, CarHotspotStartMain.supported())
    }
}
