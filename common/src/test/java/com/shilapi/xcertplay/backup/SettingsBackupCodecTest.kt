package com.shilapi.xcertplay.backup

import android.content.Context
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.CarPlayPicture
import com.shilapi.xcertplay.DiPlayPreferences
import com.shilapi.xcertplay.transport.LockdownPairRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.shilapi.xcertplay.network.CarHotspotSettings
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SettingsBackupCodecTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    @Test fun freshClusterPrefsRejectBadTypesAndBoundsAndExcludeVehicleData() {
        val document = """{"format":"diplay-settings","version":1,"settings":{
            "xcertplay_airplay":{"cluster_music_enabled":"true","cluster_music_size":301,
            "cluster_small_window_card_opacity_percent":19,"cluster_small_window_mode":2,
            "media_over_bluetooth":true,"update_channel":2},"side_view":{"calibration":"local"}}}"""
        assertEquals(SettingsImportOutcome(1, 6, false), SettingsBackupCodec.import(context, document.toByteArray()))
        assertEquals(2, prefs("xcertplay_airplay").getInt("cluster_small_window_mode", 0))
    }

    @Test fun previewUsesImportValidationWithoutWritingAndOversizeInputIsRejected() {
        prefs("xcertplay_airplay").edit().putInt("display_fps", 60).commit()
        val document = """{"format":"diplay-settings","version":1,"settings":{"xcertplay_airplay":{"display_fps":48,"pairing.other":"secret"}}}""".toByteArray()
        val preview = SettingsBackupCodec.preview(context, document)
        assertEquals(SettingsImportOutcome(1, 1, false), preview)
        assertEquals(60, prefs("xcertplay_airplay").getInt("display_fps", 0))
        assertEquals(preview, SettingsBackupCodec.import(context, document))
        assertEquals(48, prefs("xcertplay_airplay").getInt("display_fps", 0))
        assertFalse(prefs("xcertplay_airplay").contains("pairing.other"))
        assertTrue(SettingsBackupCodec.preview(context, ByteArray(512 * 1024 + 1)).invalid)
    }

    @Test
    fun navigationPromptAudioFocusTravelsWithTheAudioFocusSettings() {
        AirPlayPersistence.saveNavigationPromptAudioFocus(context, true)
        val document = JSONObject(String(SettingsBackupCodec.export(context, "0.2.22")))
        val airplay = document.getJSONObject("settings").getJSONObject("xcertplay_airplay")
        assertTrue(airplay.getBoolean("navigation_prompt_audio_focus"))
    }

    @Test
    fun videoLifecycleGuardTravelsWithTheOtherDecoderSwitches() {
        AirPlayPersistence.saveVideoLifecycleGuard(context, true)
        val document = SettingsBackupCodec.export(context, "0.2.22")
        val airplay = JSONObject(String(document)).getJSONObject("settings").getJSONObject("xcertplay_airplay")
        assertTrue(airplay.getBoolean("video_lifecycle_guard"))
        prefs("xcertplay_airplay").edit().clear().commit()

        assertFalse(SettingsBackupCodec.import(context, document).invalid)

        assertTrue(AirPlayPersistence.loadVideoLifecycleGuard(context))
    }

    @Test
    fun exportOmitsSensitiveAndNavigationKeys() {
        prefs("xcertplay_airplay").edit()
            .putInt("display_fps", 60)
            .putInt("black_corner_radius_dp", 24)
            .putString("identity_private", "secret")
            .putString("manual_hotspot_passphrase", "wifi-pass")
            .putStringSet("pairing_ids", setOf("pair-1"))
            .putString("pairing.0F7A", "a1b2")
            .putString("manual_hotspot_ssid", "car-ap")
            .putString("mfi_target", "REMOTE")
            .putBoolean("cluster_map_enabled", true)
            .apply()
        prefs("diplay").edit()
            .putBoolean("auto_connect", true)
            .putString("page", "settings")
            .putString("phone_name", "iphone-of-owner")
            .apply()
        prefs("carplay_picture").edit().putInt("brightness", 80).apply()
        val document = JSONObject(String(SettingsBackupCodec.export(context, "0.2.17")))
        assertEquals(SettingsBackupCodec.FORMAT, document.getString("format"))
        assertEquals(SettingsBackupCodec.VERSION, document.getInt("version"))
        val airplay = document.getJSONObject("settings").getJSONObject("xcertplay_airplay")
        assertEquals(60, airplay.getInt("display_fps"))
        assertEquals(24, airplay.getInt("black_corner_radius_dp"))
        assertTrue(airplay.getBoolean("cluster_map_enabled"))
        assertFalse(airplay.has("manual_hotspot_ssid"))
        assertFalse(airplay.has("pairing.0F7A"))
        assertFalse(airplay.has("mfi_target"))
        assertFalse(airplay.has("identity_private"))
        assertFalse(airplay.has("manual_hotspot_passphrase"))
        assertFalse(airplay.has("pairing_ids"))
        val diplay = document.getJSONObject("settings").getJSONObject("diplay")
        assertTrue(diplay.getBoolean("auto_connect"))
        assertFalse(diplay.has("page"))
        assertFalse(diplay.has("phone_name"))
        assertEquals(80, document.getJSONObject("settings").getJSONObject("carplay_picture").getInt("brightness"))
        assertFalse(document.getJSONObject("settings").has("diplay_car_hotspot"))
    }

    @Test
    fun exportOmitsWiredPairRecords() {
        AirPlayPersistence.saveLockdownRecord(
            context,
            LockdownPairRecord.restore(
                hostId = "HOST-OF-OWNER",
                systemBuid = "BUID",
                wifiMacAddress = "aa:bb:cc:dd:ee:ff",
                devicePublicKeyPem = "device-key".toByteArray(),
                deviceCertificatePem = "device-cert".toByteArray(),
                hostPrivateKeyPem = "host-private".toByteArray(),
                hostCertificatePem = "host-cert".toByteArray(),
                rootPrivateKeyPem = "root-private".toByteArray(),
                rootCertificatePem = "root-cert".toByteArray(),
            ),
        )
        val document = String(SettingsBackupCodec.export(context, "0.2.22"))
        assertFalse(document.contains("HOST-OF-OWNER"))
        assertFalse(document.contains("lockdown"))
    }

    @Test
    fun importAppliesKnownKeysAndSkipsUnknownOrForbidden() {
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {"display_fps": 48, "brand_new_key": 7, "manual_hotspot_passphrase": "x",
                "pairing.attacker": "00ff"},
              "diplay": {"auto_connect": true, "page": "about"},
              "carplay_picture": {"brightness": 66}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(false, outcome.invalid)
        assertEquals(3, outcome.applied)
        assertEquals(4, outcome.skipped)
        assertEquals(48, prefs("xcertplay_airplay").getInt("display_fps", 0))
        assertFalse(prefs("xcertplay_airplay").contains("manual_hotspot_passphrase"))
        // Only listed settings travel: an imported file cannot add an iPhone pairing key or any unknown key.
        assertFalse(prefs("xcertplay_airplay").contains("pairing.attacker"))
        assertFalse(prefs("xcertplay_airplay").contains("brand_new_key"))
        assertEquals(true, prefs("diplay").getBoolean("auto_connect", false))
        assertFalse(prefs("diplay").contains("page"))
        assertEquals(66, prefs("carplay_picture").getInt("brightness", 0))
    }

    // Each of these is saved under a name the list did not have, so an export left it behind: the
    // resolution percentage (the list had only its older key) and settings added after the list.
    @Test
    fun aFreshUnitGetsBackTheResolutionAndTheNewerSettings() {
        AirPlayPersistence.saveDisplayScalePercent(context, 85)
        AirPlayPersistence.saveAmbientDelaySeconds(context, 10)
        AirPlayPersistence.saveNavigationAudioAttenuationDb(context, -8)
        AirPlayPersistence.saveCallSpeakerphone(context, true)
        AirPlayPersistence.saveLegacyClusterEnabled(context, true)
        AirPlayPersistence.saveLauncherBubble(context, true)
        AirPlayPersistence.saveLauncherBubbleSize(context, 16)
        AirPlayPersistence.saveLimitControlConnections(context, true)
        val document = SettingsBackupCodec.export(context, "0.2.21")
        prefs("xcertplay_airplay").edit().clear().commit()

        assertFalse(SettingsBackupCodec.import(context, document).invalid)

        assertEquals(85, AirPlayPersistence.loadDisplayScalePercent(context))
        assertEquals(10, AirPlayPersistence.loadAmbientDelaySeconds(context))
        assertEquals(-8, AirPlayPersistence.loadNavigationAudioAttenuationDb(context))
        assertTrue(AirPlayPersistence.loadCallSpeakerphone(context))
        assertTrue(AirPlayPersistence.loadLegacyClusterEnabled(context))
        assertTrue(AirPlayPersistence.loadLauncherBubble(context))
        assertEquals(16, AirPlayPersistence.loadLauncherBubbleSize(context))
        assertTrue(AirPlayPersistence.loadLimitControlConnections(context))
    }

    @Test
    fun importedPictureAndHotspotFilesTakeOnlyTheirOwnKeys() {
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "carplay_picture": {"brightness": 10, "contrast": 120, "saturation": 90, "warmth": -5, "planted_key": "x"},
              "diplay_car_hotspot": {"auto_enable": true, "config_write": true, "planted_key": true}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(6, outcome.applied)
        assertEquals(2, outcome.skipped)
        assertEquals(10, prefs("carplay_picture").getInt("brightness", 0))
        assertEquals(120, prefs("carplay_picture").getInt("contrast", 0))
        assertEquals(90, prefs("carplay_picture").getInt("saturation", 0))
        assertEquals(-5, prefs("carplay_picture").getInt("warmth", 0))
        assertTrue(prefs("diplay_car_hotspot").getBoolean("auto_enable", false))
        assertTrue(prefs("diplay_car_hotspot").getBoolean("config_write", false))
        assertFalse(prefs("carplay_picture").contains("planted_key"))
        assertFalse(prefs("diplay_car_hotspot").contains("planted_key"))
    }

    @Test
    fun anImportedPictureValueOfAnotherTypeNeverReachesTheReaderOfThatKey() {
        // On a fresh install the key does not exist yet, so nothing tells the codec its type. The reader calls getInt.
        for (wrong in listOf("\"x\"", "1.5", "99999999999", "true")) {
            prefs("carplay_picture").edit().clear().commit()
            SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {"carplay_picture": {"brightness": $wrong}}}""".toByteArray())
            CarPlayPicture.value(prefs("carplay_picture"), "brightness") // ClassCastException when a String, Float or Long was stored
        }
    }

    @Test
    fun anImportedHotspotValueOfAnotherTypeNeverReachesTheReaderOfThatKey() {
        for (wrong in listOf("\"yes\"", "1", "1.5")) {
            prefs("diplay_car_hotspot").edit().clear().commit()
            SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {"diplay_car_hotspot": {"auto_enable": $wrong, "config_write": $wrong}}}""".toByteArray())
            CarHotspotSettings.enabled(context) // ClassCastException when a String, Int or Float was stored
            CarHotspotSettings.configWrite(context)
        }
    }

    @Test
    fun anImportedAppearanceDeclarationOfAnotherTypeNeverReachesItsReader() {
        // The key is new, so upgraded installs have not stored it; the reader calls getBoolean.
        for (wrong in listOf("\"true\"", "1", "1.5")) {
            prefs("xcertplay_airplay").edit().clear().commit()
            val outcome = SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {"xcertplay_airplay": {"declare_automatic_appearance": $wrong}}}""".toByteArray())
            assertEquals(0, outcome.applied)
            assertFalse(prefs("xcertplay_airplay").contains("declare_automatic_appearance"))
            assertTrue(AirPlayPersistence.loadDeclareAutomaticAppearance(context)) // ClassCastException when a String, Int or Float was stored
        }
        prefs("xcertplay_airplay").edit().clear().commit()
        SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {"xcertplay_airplay": {"declare_automatic_appearance": false}}}""".toByteArray())
        assertFalse(AirPlayPersistence.loadDeclareAutomaticAppearance(context))
        SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {"xcertplay_airplay": {"declare_automatic_appearance": true}}}""".toByteArray())
        assertTrue(AirPlayPersistence.loadDeclareAutomaticAppearance(context))
    }

    @Test
    fun exportKeepsUnlistedKeysOfPictureAndHotspotFilesOut() {
        prefs("carplay_picture").edit().putInt("brightness", 5).putString("stray", "x").apply()
        prefs("diplay_car_hotspot").edit().putBoolean("auto_enable", true).putString("stray", "x").apply()
        val settings = JSONObject(String(SettingsBackupCodec.export(context, "0.2.22"))).getJSONObject("settings")
        assertEquals(5, settings.getJSONObject("carplay_picture").getInt("brightness"))
        assertTrue(settings.getJSONObject("diplay_car_hotspot").getBoolean("auto_enable"))
        assertFalse(settings.getJSONObject("carplay_picture").has("stray"))
        assertFalse(settings.getJSONObject("diplay_car_hotspot").has("stray"))
    }

    @Test
    fun importRejectsForeignOrNewerDocuments() {
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"other\",\"version\":1,\"settings\":{}}".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"diplay-settings\",\"version\":99,\"settings\":{}}".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "not json".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "{}".toByteArray()).invalid)
    }

    @Test
    fun importMatchesTypesAgainstStoredValues() {
        prefs("xcertplay_airplay").edit().putInt("display_fps", 60).putBoolean("hevc_enabled", false).apply()
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {"display_fps": "48", "hevc_enabled": true, "display_scale_tenths": 85}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(2, outcome.applied)
        assertEquals(1, outcome.skipped)
        assertEquals(60, prefs("xcertplay_airplay").getInt("display_fps", 0))
        assertEquals(true, prefs("xcertplay_airplay").getBoolean("hevc_enabled", true))
        assertEquals(85, prefs("xcertplay_airplay").getInt("display_scale_tenths", 0))
    }

    @Test
    fun importRejectsMissingOrUnsupportedVersions() {
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"diplay-settings\",\"settings\":{}}".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"diplay-settings\",\"version\":0,\"settings\":{}}".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"diplay-settings\",\"version\":-1,\"settings\":{}}".toByteArray()).invalid)
    }

    @Test
    fun importRejectsOutOfRangeOrFractionalNumbers() {
        prefs("xcertplay_airplay").edit()
            .putLong("cluster_test_counter", 5L)
            .putInt("ui_scale_percent", 1)
            .putInt("display_fps", 60)
            .apply()
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {"cluster_test_counter": 1.5, "ui_scale_percent": 1e300, "display_fps": 3000000000}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(0, outcome.applied)
        assertEquals(3, outcome.skipped)
        assertEquals(5L, prefs("xcertplay_airplay").getLong("cluster_test_counter", 0L))
        assertEquals(1, prefs("xcertplay_airplay").getInt("ui_scale_percent", 0))
        assertEquals(60, prefs("xcertplay_airplay").getInt("display_fps", 0))
    }

    @Test
    fun exportImportRoundTripRestoresValues() {
        prefs("xcertplay_airplay").edit()
            .putInt("display_fps", 60)
            .putBoolean("temporary_system_bars", true)
            .putBoolean("hevc_enabled", true)
            .putString("manual_hotspot_ssid", "car-ap")
            .putInt("ui_scale_percent", 100)
            .apply()
        prefs("diplay_car_hotspot").edit().putBoolean("auto_enable", true).apply()
        val document = SettingsBackupCodec.export(context, "0.2.17")
        prefs("xcertplay_airplay").edit()
            .putInt("display_fps", 30)
            .putBoolean("temporary_system_bars", false)
            .putBoolean("hevc_enabled", false)
            .putString("manual_hotspot_ssid", "changed")
            .putInt("ui_scale_percent", 120)
            .apply()
        prefs("diplay_car_hotspot").edit().putBoolean("auto_enable", false).apply()
        val outcome = SettingsBackupCodec.import(context, document)
        assertEquals(false, outcome.invalid)
        val airplay = prefs("xcertplay_airplay")
        assertEquals(60, airplay.getInt("display_fps", 0))
        assertTrue(airplay.getBoolean("temporary_system_bars", false))
        assertEquals(true, airplay.getBoolean("hevc_enabled", false))
        // The car's hotspot name is not part of a backup.
        assertEquals("changed", airplay.getString("manual_hotspot_ssid", ""))
        assertEquals(100, airplay.getInt("ui_scale_percent", 0))
        assertEquals(true, prefs("diplay_car_hotspot").getBoolean("auto_enable", false))
        assertFalse(airplay.contains("identity_private"))
    }

    @Test
    fun aFreshInstallRejectsWronglyTypedAirplayValues() {
        prefs("xcertplay_airplay").edit().clear().commit()
        val defaultFps = AirPlayPersistence.loadFps(context)
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {
                "hevc_enabled": "yes", "display_fps": "60", "display_scale_percent": "85",
                "black_corner_radius_dp": "24", "manual_hotspot_channel": "6",
                "navigation_stream_type": "14"
              }
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(0, outcome.applied)
        assertEquals(6, outcome.skipped)
        // A wrong type must never be stored: getBoolean / getInt would throw ClassCastException.
        assertFalse(prefs("xcertplay_airplay").contains("hevc_enabled"))
        assertFalse(prefs("xcertplay_airplay").contains("display_fps"))
        assertFalse(AirPlayPersistence.loadHevcEnabled(context))
        assertEquals(defaultFps, AirPlayPersistence.loadFps(context))
    }

    @Test
    fun aFreshInstallTakesCallMediaOutputOnlyAsABoolean() {
        fun import(value: String) = SettingsBackupCodec.import(context,
            """{"format": "diplay-settings", "version": 1, "settings": {"xcertplay_airplay": {"call_media_output": $value}}}""".toByteArray())
        for (wrong in listOf("\"yes\"", "1", "1.5")) {
            prefs("xcertplay_airplay").edit().clear().commit()
            val outcome = import(wrong)
            assertEquals(wrong, 0, outcome.applied)
            assertEquals(wrong, 1, outcome.skipped)
            // A wrong type must never be stored: getBoolean would throw ClassCastException at the next call.
            assertFalse(wrong, prefs("xcertplay_airplay").contains("call_media_output"))
            assertFalse(wrong, AirPlayPersistence.loadCallMediaOutput(context))
        }
        assertEquals(1, import("true").applied)
        assertTrue(AirPlayPersistence.loadCallMediaOutput(context))
    }

    @Test
    fun aFreshInstallTakesTheNewerBooleanAndIntKeysOnlyAsTheirType() {
        fun import(key: String, value: String) = SettingsBackupCodec.import(context,
            """{"format": "diplay-settings", "version": 1, "settings": {"xcertplay_airplay": {"$key": $value}}}""".toByteArray())
        // Read with getBoolean: a String or number kept here would throw ClassCastException in Settings or at connect.
        for (key in listOf("car_music_link_drop", "limit_control_connections", "fit_screen_shape")) {
            for (wrong in listOf("\"yes\"", "1", "1.5")) {
                prefs("xcertplay_airplay").edit().clear().commit()
                val outcome = import(key, wrong)
                assertEquals("$key $wrong", 0, outcome.applied)
                assertEquals("$key $wrong", 1, outcome.skipped)
                assertFalse("$key $wrong", prefs("xcertplay_airplay").contains(key))
            }
            prefs("xcertplay_airplay").edit().clear().commit()
            assertEquals(key, 1, import(key, "true").applied)
        }
        assertTrue(AirPlayPersistence.loadFitScreenShape(context))
        assertEquals(0, import("bluetooth_auto_on", "1").applied)
        assertEquals(1, import("bluetooth_auto_on", "true").applied)
        assertTrue(AirPlayPersistence.loadBluetoothAutoOn(context))
        // Read with getInt.
        for (wrong in listOf("\"-6\"", "-6.5", "true")) {
            prefs("xcertplay_airplay").edit().clear().commit()
            val outcome = import("call_audio_attenuation_db", wrong)
            assertEquals(wrong, 0, outcome.applied)
            assertEquals(wrong, 1, outcome.skipped)
            assertEquals(wrong, 0, AirPlayPersistence.loadCallAudioAttenuationDb(context))
        }
        prefs("xcertplay_airplay").edit().clear().commit()
        assertEquals(1, import("call_audio_attenuation_db", "-6").applied)
        assertEquals(-6, AirPlayPersistence.loadCallAudioAttenuationDb(context))
    }

    @Test
    fun aStoredDeclaredKeyStillRejectsAWrongType() {
        AirPlayPersistence.saveHevcEnabled(context, false)
        AirPlayPersistence.saveFps(context, 30)
        val fpsBefore = AirPlayPersistence.loadFps(context)
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {"hevc_enabled": "yes", "display_fps": "60"}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(0, outcome.applied)
        assertEquals(2, outcome.skipped)
        assertFalse(AirPlayPersistence.loadHevcEnabled(context))
        assertEquals(fpsBefore, AirPlayPersistence.loadFps(context))
    }

    @Test
    fun declaredBooleanAndIntSettingsSurviveAFreshRoundTrip() {
        AirPlayPersistence.saveHevcEnabled(context, true)
        AirPlayPersistence.saveFps(context, 60)
        AirPlayPersistence.saveDisplayScalePercent(context, 85)
        val expectedFps = AirPlayPersistence.loadFps(context)
        val document = SettingsBackupCodec.export(context, "0.2.23")
        prefs("xcertplay_airplay").edit().clear().commit()

        assertFalse(SettingsBackupCodec.import(context, document).invalid)

        assertTrue(AirPlayPersistence.loadHevcEnabled(context))
        assertEquals(expectedFps, AirPlayPersistence.loadFps(context))
        assertEquals(85, AirPlayPersistence.loadDisplayScalePercent(context))
    }

    // A backup made in weak head-unit mode carries the three settings it changed. Without the switch and the
    // values it saved, a fresh unit would show the switch off and nothing there could undo them.
    @Test
    fun weakHeadUnitModeTravelsWithTheValuesItRestores() {
        AirPlayPersistence.saveDisplayScalePercent(context, 110)
        AirPlayPersistence.saveDirectVideoOutput(context, false)
        AirPlayPersistence.saveMediaBufferMillis(context, wireless = true, 500)
        AirPlayPersistence.applyWeakDeviceProfile(context)
        val document = SettingsBackupCodec.export(context, "0.2.23")
        prefs("xcertplay_airplay").edit().clear().commit()

        assertFalse(SettingsBackupCodec.import(context, document).invalid)

        assertTrue(AirPlayPersistence.loadWeakDeviceMode(context))
        assertEquals(75, AirPlayPersistence.loadDisplayScalePercent(context))
        assertTrue(AirPlayPersistence.loadDirectVideoOutput(context))
        assertEquals(1000, AirPlayPersistence.loadMediaBufferMillis(context, wireless = true))

        AirPlayPersistence.restoreWeakDeviceProfile(context)

        assertFalse(AirPlayPersistence.loadWeakDeviceMode(context))
        assertEquals(110, AirPlayPersistence.loadDisplayScalePercent(context))
        assertFalse(AirPlayPersistence.loadDirectVideoOutput(context))
        assertEquals(500, AirPlayPersistence.loadMediaBufferMillis(context, wireless = true))
    }

    @Test
    fun aFreshInstallTakesTheWeakHeadUnitModeKeysOnlyAsTheirType() {
        val rightAndWrong = mapOf(
            "weak_device_mode" to ("true" to "1"),
            "weak_device_prev_display_scale_percent" to ("110" to "\"110\""),
            "weak_device_prev_direct_video_output" to ("false" to "\"no\""),
            "weak_device_prev_wireless_music_buffer_millis" to ("500" to "500.5"),
        )
        for ((key, values) in rightAndWrong) {
            fun import(value: String) = SettingsBackupCodec.import(context,
                """{"format": "diplay-settings", "version": 1, "settings": {"xcertplay_airplay": {"$key": $value}}}""".toByteArray())
            prefs("xcertplay_airplay").edit().clear().commit()
            assertEquals(key, 0, import(values.second).applied)
            assertFalse(key, prefs("xcertplay_airplay").contains(key))
            assertEquals(key, 1, import(values.first).applied)
            assertTrue(key, prefs("xcertplay_airplay").contains(key))
        }
    }

    @Test
    fun aFreshInstallRejectsWronglyTypedStringAndDiplayValues() {
        prefs("xcertplay_airplay").edit().clear().commit()
        prefs("diplay").edit().clear().commit()
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {
                "app_appearance": 1, "carplay_night_mode": true, "carplay_night_start_minute": "x"
              },
              "diplay": {"auto_connect": "yes", "default_connection_mode": 2}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(false, outcome.invalid)
        assertEquals(0, outcome.applied)
        assertEquals(5, outcome.skipped)
        assertFalse(prefs("xcertplay_airplay").contains("app_appearance"))
        assertFalse(prefs("xcertplay_airplay").contains("carplay_night_mode"))
        assertFalse(prefs("xcertplay_airplay").contains("carplay_night_start_minute"))
        assertFalse(prefs("diplay").contains("auto_connect"))
        assertFalse(prefs("diplay").contains("default_connection_mode"))
        // None of these readers may throw ClassCastException on the cleared files.
        AirPlayPersistence.loadAppAppearance(context)
        AirPlayPersistence.loadCarPlayNightMode(context)
        AirPlayPersistence.loadCarPlayNightSchedule(context)
        DiPlayPreferences.autoConnect(context)
        DiPlayPreferences.defaultConnectionMode(context)
    }
}
