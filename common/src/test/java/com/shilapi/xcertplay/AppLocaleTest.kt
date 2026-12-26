package com.shilapi.xcertplay

import android.app.LocaleManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.view.View
import com.shilapi.xcertplay.host.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class AppLocaleTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(LocaleManager::class.java)

    @Test fun pickerAndSystemSettingsShareTheSamePreference() {
        AppLocale.save(context, AppLocale.ARABIC)
        assertEquals("ar", manager.applicationLocales.toLanguageTags())
        manager.applicationLocales = LocaleList.forLanguageTags("es")
        assertEquals(AppLocale.SPANISH, AppLocale.preference(context))
        assertSame(context, AppLocale.wrap(context))
        AppLocale.save(context, AppLocale.SYSTEM)
        assertTrue(manager.applicationLocales.isEmpty)
        assertEquals(AppLocale.SYSTEM, AppLocale.preference(context))
    }

    @Test fun oldPreferenceMigratesOnceAndCannotOverrideLaterSystemChanges() {
        context.getSharedPreferences("diplay", Context.MODE_PRIVATE).edit()
            .putString("app_language", "ar").commit()
        AppLocale.wrap(context)
        assertEquals("ar", manager.applicationLocales.toLanguageTags())
        manager.applicationLocales = LocaleList.getEmptyLocaleList()
        AppLocale.wrap(context)
        assertEquals(AppLocale.SYSTEM, AppLocale.preference(context))
    }

    @Test fun existingSystemChoiceWinsOverLegacyPreference() {
        context.getSharedPreferences("diplay", Context.MODE_PRIVATE).edit()
            .putString("app_language", "ar").commit()
        manager.applicationLocales = LocaleList.forLanguageTags("zh-CN")
        AppLocale.wrap(context)
        assertEquals(AppLocale.SIMPLIFIED_CHINESE, AppLocale.preference(context))
        assertEquals("zh-CN", manager.applicationLocales.toLanguageTags())
    }

    @Test @Config(sdk = [28, 32])
    fun olderAndroidWrapsArabicAndReturnsToSystemWithoutChangingGlobalResources() {
        val original = context.resources.configuration.locales.toLanguageTags()
        AppLocale.save(context, AppLocale.ARABIC)
        val wrapped = AppLocale.wrap(context)
        assertEquals(Locale("ar"), wrapped.resources.configuration.locales[0])
        assertEquals(View.LAYOUT_DIRECTION_RTL, wrapped.resources.configuration.layoutDirection)
        assertEquals(original, context.resources.configuration.locales.toLanguageTags())
        AppLocale.save(context, AppLocale.SYSTEM)
        assertSame(context, AppLocale.wrap(context))
    }

    @Test fun traditionalChineseUsesItsOwnLocaleOnAndroid13() {
        AppLocale.save(context, AppLocale.TRADITIONAL_CHINESE)
        assertEquals("zh-TW", manager.applicationLocales.toLanguageTags())
        assertEquals(AppLocale.TRADITIONAL_CHINESE, AppLocale.preference(context))
        for (tag in listOf("zh-TW", "zh-HK", "zh-MO", "zh-Hant-HK")) {
            manager.applicationLocales = LocaleList.forLanguageTags(tag)
            assertEquals(tag, AppLocale.TRADITIONAL_CHINESE, AppLocale.preference(context))
        }
    }

    @Test fun explicitTraditionalScriptIsRecognizedWithoutATraditionalRegion() {
        for (tag in listOf("zh-Hant", "zh-Hant-CN")) {
            manager.applicationLocales = LocaleList.forLanguageTags(tag)
            assertEquals(tag, AppLocale.TRADITIONAL_CHINESE, AppLocale.preference(context))
        }
    }

    @Test fun explicitSimplifiedScriptTakesPrecedenceOverTraditionalRegion() {
        for (tag in listOf("zh-Hans-TW", "zh-Hans-HK", "zh-Hans-MO")) {
            manager.applicationLocales = LocaleList.forLanguageTags(tag)
            assertEquals(tag, AppLocale.SIMPLIFIED_CHINESE, AppLocale.preference(context))
        }
    }

    @Test fun legacyTraditionalChoiceMigratesOnceWithoutOverridingSystemChoice() {
        context.getSharedPreferences("diplay", Context.MODE_PRIVATE).edit()
            .putString("app_language", AppLocale.TRADITIONAL_CHINESE).commit()
        AppLocale.wrap(context)
        assertEquals("zh-TW", manager.applicationLocales.toLanguageTags())
        manager.applicationLocales = LocaleList.forLanguageTags("zh-HK")
        AppLocale.wrap(context)
        assertEquals("zh-HK", manager.applicationLocales.toLanguageTags())
        assertEquals(AppLocale.TRADITIONAL_CHINESE, AppLocale.preference(context))
    }

    @Test @Config(sdk = [28, 29, 30, 31, 32])
    fun traditionalChineseWrapsResourcesOnOlderAndroid() {
        AppLocale.save(context, AppLocale.TRADITIONAL_CHINESE)
        val wrapped = AppLocale.wrap(context)
        assertEquals("zh-TW", wrapped.resources.configuration.locales.toLanguageTags())
        assertEquals("應用程式語言", wrapped.getString(R.string.language_app_language))
    }

    @Test fun japaneseIsSelectableOnAndroid13() {
        AppLocale.save(context, AppLocale.JAPANESE)
        assertEquals("ja", manager.applicationLocales.toLanguageTags())
        assertEquals(AppLocale.JAPANESE, AppLocale.preference(context))
        assertEquals("日本語", AppLocale.displayName(context, AppLocale.JAPANESE))
        assertSame(context, AppLocale.wrap(context))
    }

    @Test @Config(sdk = [28, 32])
    fun japaneseWorksOnOlderAndroidAndUsesTranslatedResources() {
        AppLocale.save(context, AppLocale.JAPANESE)
        val wrapped = AppLocale.wrap(context)
        assertEquals("ja", wrapped.resources.configuration.locales.toLanguageTags())
        assertEquals("アプリの言語", wrapped.getString(R.string.language_app_language))
        assertEquals(View.LAYOUT_DIRECTION_LTR, wrapped.resources.configuration.layoutDirection)
    }

    @Test @Config(sdk = [28, 32])
    fun systemTraditionalRegionsResolveTraditionalResourcesWithoutAnOverride() {
        AppLocale.save(context, AppLocale.SYSTEM)
        for (tag in listOf("zh-TW", "zh-HK", "zh-MO", "zh-Hant")) {
            val systemContext = context.createConfigurationContext(
                android.content.res.Configuration(context.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(tag))
                },
            )
            assertSame(systemContext, AppLocale.wrap(systemContext))
            assertEquals(tag, "應用程式語言", systemContext.getString(R.string.language_app_language))
        }
    }

    @Test fun firstLaunchKeepsASupportedSystemLanguage() {
        AppLocale.wrap(context)
        assertTrue(manager.applicationLocales.isEmpty)
        assertEquals(AppLocale.SYSTEM, AppLocale.preference(context))
    }

    @Test @Config(sdk = [28], qualifiers = "it")
    fun firstLaunchOnUnsupportedLanguageDefaultsToSimplifiedChinese() {
        AppLocale.wrap(context)
        val wrapped = AppLocale.wrap(context)
        assertEquals(Locale.SIMPLIFIED_CHINESE.language, wrapped.resources.configuration.locales[0].language)
    }

    @Test @Config(sdk = [28], qualifiers = "ja")
    fun firstLaunchKeepsJapaneseNowThatItIsSupported() {
        val wrapped = AppLocale.wrap(context)
        assertEquals(AppLocale.SYSTEM, AppLocale.preference(context))
        assertEquals("ja", wrapped.resources.configuration.locales[0].language)
        assertEquals("アプリの言語", wrapped.getString(R.string.language_app_language))
    }

    @Test fun koreanIsSelectableOnAndroid13() {
        AppLocale.save(context, AppLocale.KOREAN)
        assertEquals("ko", manager.applicationLocales.toLanguageTags())
        assertEquals(AppLocale.KOREAN, AppLocale.preference(context))
        assertEquals("한국어", AppLocale.displayName(context, AppLocale.KOREAN))
        assertSame(context, AppLocale.wrap(context))
        AppLocale.save(context, AppLocale.SYSTEM)
        assertTrue(manager.applicationLocales.isEmpty)
    }

    @Test @Config(sdk = [28, 32])
    fun koreanWorksOnOlderAndroidAndUsesTranslatedResources() {
        AppLocale.save(context, AppLocale.KOREAN)
        val wrapped = AppLocale.wrap(context)
        assertEquals("ko", wrapped.resources.configuration.locales.toLanguageTags())
        assertEquals("앱 언어", wrapped.getString(R.string.language_app_language))
        assertEquals(View.LAYOUT_DIRECTION_LTR, wrapped.resources.configuration.layoutDirection)
        assertEquals(AppLocale.KOREAN, AppLocale.preference(context))
    }

    @Test fun turkishIsSelectableOnAndroid13() {
        AppLocale.save(context, AppLocale.TURKISH)
        assertEquals("tr", manager.applicationLocales.toLanguageTags())
        assertEquals(AppLocale.TURKISH, AppLocale.preference(context))
        assertEquals("Türkçe", AppLocale.displayName(context, AppLocale.TURKISH))
        assertSame(context, AppLocale.wrap(context))
        AppLocale.save(context, AppLocale.SYSTEM)
        assertTrue(manager.applicationLocales.isEmpty)
    }

    @Test fun vietnameseIsSelectableOnAndroid13() {
        AppLocale.save(context, AppLocale.VIETNAMESE)
        assertEquals("vi", manager.applicationLocales.toLanguageTags())
        assertEquals(AppLocale.VIETNAMESE, AppLocale.preference(context))
        assertEquals("Tiếng Việt", AppLocale.displayName(context, AppLocale.VIETNAMESE))
        assertSame(context, AppLocale.wrap(context))
        AppLocale.save(context, AppLocale.SYSTEM)
        assertTrue(manager.applicationLocales.isEmpty)
    }

    @Test fun frenchIsSelectableOnAndroid13() {
        AppLocale.save(context, AppLocale.FRENCH)
        assertEquals("fr", manager.applicationLocales.toLanguageTags())
        assertEquals(AppLocale.FRENCH, AppLocale.preference(context))
        assertEquals("Français", AppLocale.displayName(context, AppLocale.FRENCH))
        assertSame(context, AppLocale.wrap(context))
        AppLocale.save(context, AppLocale.SYSTEM)
        assertTrue(manager.applicationLocales.isEmpty)
    }

    @Test @Config(sdk = [28, 32])
    fun frenchWorksOnOlderAndroidAndUsesTranslatedResources() {
        AppLocale.save(context, AppLocale.FRENCH)
        val wrapped = AppLocale.wrap(context)
        assertEquals("fr", wrapped.resources.configuration.locales.toLanguageTags())
        assertEquals("Langue de l’app", wrapped.getString(R.string.language_app_language))
        assertEquals(View.LAYOUT_DIRECTION_LTR, wrapped.resources.configuration.layoutDirection)
        assertEquals(AppLocale.FRENCH, AppLocale.preference(context))
    }

    @Test fun brazilianPortugueseIsSelectableOnAndroid13() {
        AppLocale.save(context, AppLocale.PORTUGUESE_BR)
        assertEquals("pt-BR", manager.applicationLocales.toLanguageTags())
        assertEquals(AppLocale.PORTUGUESE_BR, AppLocale.preference(context))
        assertEquals("Português (Brasil)", AppLocale.displayName(context, AppLocale.PORTUGUESE_BR))
        assertSame(context, AppLocale.wrap(context))
        manager.applicationLocales = LocaleList.forLanguageTags("pt-PT")
        assertEquals(AppLocale.PORTUGUESE_BR, AppLocale.preference(context))
        AppLocale.save(context, AppLocale.SYSTEM)
        assertTrue(manager.applicationLocales.isEmpty)
    }

    @Test @Config(sdk = [28, 32])
    fun brazilianPortugueseWorksOnOlderAndroidAndUsesTranslatedResources() {
        AppLocale.save(context, AppLocale.PORTUGUESE_BR)
        val wrapped = AppLocale.wrap(context)
        assertEquals("pt-BR", wrapped.resources.configuration.locales.toLanguageTags())
        assertEquals("Idioma do app", wrapped.getString(R.string.language_app_language))
        assertEquals(View.LAYOUT_DIRECTION_LTR, wrapped.resources.configuration.layoutDirection)
        assertEquals(AppLocale.PORTUGUESE_BR, AppLocale.preference(context))
    }

    // Android 7.1 has no notification channels, Android 10 has them: both paths of the service.
    @Test @Config(sdk = [25, 29])
    fun connectionNotificationFollowsTheAppLanguageOnOlderAndroid() {
        // System default on an English system: the same text as the literals the service had before.
        val english = connectionNotification()
        assertEquals("CarPlay connection running", english.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("Disconnect", english.actions.single().title.toString())

        AppLocale.save(context, AppLocale.FRENCH)
        val french = AppLocale.wrap(context)
        val notification = connectionNotification()
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertEquals(french.getString(R.string.session_notification_running), text)
        assertNotEquals("CarPlay connection running", text)
        assertEquals(french.getString(R.string.disconnect), notification.actions.single().title.toString())
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(notification.channelId)
            assertEquals(french.getString(R.string.session_notification_channel), channel.name.toString())
        }
    }

    private fun connectionNotification(): Notification {
        val service = Robolectric.buildService(DiPlaySessionService::class.java).create().get()
        service.onStartCommand(null, 0, 1)
        return shadowOf(service).lastForegroundNotification
    }
}
