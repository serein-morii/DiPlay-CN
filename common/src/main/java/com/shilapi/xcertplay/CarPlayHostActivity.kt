package com.shilapi.xcertplay

import android.app.AlertDialog
import android.Manifest
import android.content.ActivityNotFoundException
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.ColorStateList
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.shilapi.xcertplay.adb.LocalAdb
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayDisplaySettings
import com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeBasis
import com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeMm
import com.shilapi.xcertplay.airplay.CarPlayDisplayScale
import com.shilapi.xcertplay.airplay.CarPlayUiScale
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.AirPlayIcon
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.airplay.AirPlaySafeArea
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.airplay.AirPlaySessionListener
import com.shilapi.xcertplay.airplay.CarPlayMediaEngine
import com.shilapi.xcertplay.airplay.SafeAreaRect
import com.shilapi.xcertplay.airplay.ScreenShapeSafeArea
import com.shilapi.xcertplay.airplay.forTransport
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.location.AndroidCarPlayLocationProvider
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.media.CarPlayTouchMapper
import com.shilapi.xcertplay.media.CarPlayVideoLayout
import com.shilapi.xcertplay.media.MediaAudioBuffer
import com.shilapi.xcertplay.network.CarPlayVpnService
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.network.WirelessStartupPolicy
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.CarPlayTransport
import com.shilapi.xcertplay.orchestration.ConnectionFailureCause
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.MfiTarget
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.orchestration.isManualHotspotChannelCompatible
import com.shilapi.xcertplay.settings.ConnectionSettingsSection
import com.shilapi.xcertplay.settings.DisplaySettingsSection
import com.shilapi.xcertplay.settings.SettingsTheme
import com.shilapi.xcertplay.settings.SettingsWidgets
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import com.shilapi.xcertplay.transport.Iap2LocationProvider
import com.shilapi.xcertplay.transport.BluetoothLinkCheck
import com.shilapi.xcertplay.transport.BluetoothRadioCheck
import com.shilapi.xcertplay.transport.IphoneUsbMatcher
import com.shilapi.xcertplay.transport.UsbDeviceId
import com.shilapi.xcertplay.transport.VehicleSpeedLocationProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Full-screen CarPlay host. It renders decoded video through a [TextureView], forwards touch to
 * the active AirPlay session, and drives the complete wired or wireless bring-up through
 * [CarPlayController].
 *
 * Apple devices are discovered by vendor ID; CH341 uses the configured VID/PID below.
 */
open class CarPlayHostActivity : ComponentActivity() {
    private data class SettingsBaseline(
        val safeAreaRects: MutableMap<DisplaySize, SafeAreaRect?>,
        // Touched only on [iconExecutor].
        val customIcon: CustomAirPlayIconRollback,
        // Statuses wait while the menu is open, so the line it showed before is still the session's.
        val hotspotStatus: HotspotStatus,
    )

    private data class PendingAssignedSiriDoublePress(
        val physicalKey: Triple<Int, Int, Int>,
        val assignedKey: WheelKey,
        val keyCode: Int,
        val session: AirPlaySession,
        val confirmedAtMillis: Long,
        val intervalMillis: Int,
        val triggerDelayMillis: Int,
    )

    private var connectionPanel: View? = null
    // 中控等待视图，只覆盖本应用视频区域。
    private var projectionWaiting: ProjectionWaitingView? = null
    private var connectionInstructionsView: TextView? = null
    private var connectionHelpView: TextView? = null
    private var wifiRecoveryButton: View? = null
    private var reconnectAttempts = 0
    private val siriKey = WheelSiriKey()
    private val siriKeyPresses = WheelKeyPresses()
    private val mediaKeyPresses = WheelKeyPresses()
    private var doubleSiriFirstPressWasInCall = false
    private var pendingDoubleSiri: PendingAssignedSiriDoublePress? = null
    private var delayedDoubleSiri: PendingAssignedSiriDoublePress? = null
    private val legacySiriPresses = mutableSetOf<Triple<Int, Int, Int>>()
    private val startupRetryBudget = WirelessStartupRetryBudget()
    private var startupRetryStopped = false
    private var startupRetryButton: View? = null
    private var startupFailureGeneration = -1
    private lateinit var airPlayIdentity: AirPlayIdentity
    private var languagePreferenceAtCreate = AppLocale.SYSTEM
    // The other CarPlay screen declaration opened in this one's place (CarPlayScreen).
    private var forwarded = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    // CH341 USB\VID_1A86&PID_5512&REV_0304 is the deployment-supplied bridge identity.
    private fun createRuntimeConfig(): CarPlayRuntimeConfig = CarPlayRuntimeConfig(
        mfiTarget = mfiTarget,
        ch341Devices = if (mfiTarget == MfiTarget.USB_CH341) {
            listOf(UsbDeviceId(0x1a86, 0x5512))
        } else {
            emptyList()
        },
        // The CP latches its I2C address from the RST level at its own power-up, so the host must
        // not pulse RST before discovery. Driving D0 re-latches the part onto the alternate
        // address (0x10), where the accessory certificate is not readable. Leave RST at its
        // hardware pull (VCC -> 0x11) and let the scanner find the part with its certificate.
        // Set this back to 0 to restore the D0 pulse.
        ch341MfiResetGpio = null,
        linuxI2cPath = if (mfiTarget == MfiTarget.I2C) mfiI2cPath.trim() else null,
        remoteMfiServer = remoteMfiServer.trim().takeIf { it.isNotEmpty() },
        remoteMfiToken = remoteMfiToken.takeIf { it.isNotEmpty() },
        identification = Iap2IdentificationConfig(
            name = "DiPlay",
            modelIdentifier = normalizedModel(),
            manufacturer = normalizedManufacturer(),
            serialNumber = "DIPLAY-" + DiPlayBootstrap.deviceId(airPlayIdentity).replace(":", ""),
            firmwareVersion = "0.1.0",
            hardwareVersion = "1.0",
            carPlayUsbInterfaceNumber = 3,
            locationInformationEnabled = locationReportingEnabled,
            vehicleStatusEnabled = com.shilapi.xcertplay.hud.BydOutputSettings.batteryToIphoneActive(this),
            chargingConnectors = com.shilapi.xcertplay.hud.BydOutputSettings.chargingConnectors(this),
            vehicleSpeedEnabled = locationReportingEnabled &&
                (com.shilapi.xcertplay.hud.BydOutputSettings.wheelSpeedToIphoneActive(this) || EcarxWheelSpeed.present()),
        ),
        label = "DiPlay",
        hostName = "diplay-" + DiPlayBootstrap.deviceId(airPlayIdentity).replace(":", "").lowercase(),
        hostMac = DiPlayBootstrap.deviceId(airPlayIdentity).split(":").map { it.toInt(16).toByte() }.toByteArray(),
        wirelessBluetoothDeviceAddress = DiPlayPreferences.phoneAddress(this),
        transport = if (wirelessEnabled) CarPlayTransport.WIRELESS else CarPlayTransport.WIRED,
        wirelessHotspotMode = wirelessHotspotMode,
        wifiP2pPreferredChannel = AirPlayPersistence.loadWifiP2pPreferredChannel(this),
        offerAllWirelessAddresses = AirPlayPersistence.loadWirelessOfferAllAddresses(this),
        manualHotspotSsid = manualHotspotSsid,
        manualHotspotPassphrase = manualHotspotPassphrase,
        manualHotspotBand = manualHotspotBand,
        manualHotspotChannel = manualHotspotChannel,
        manualHotspotSecurity = manualHotspotSecurity,
        manualHotspotInterface = manualHotspotInterface,
        existingWifiSsid = existingWifiSsid,
        existingWifiPassphrase = existingWifiPassphrase,
        existingWifiInterface = existingWifiInterface.trim().takeIf { it.isNotEmpty() },
        locationReportingEnabled = locationReportingEnabled,
        availableCurrentMilliAmps = AirPlayPersistence.loadUsbChargingCurrent(this).milliAmps,
    )

    private val vpnConsent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            onVpnConsentResult(result.resultCode)
        }
    private val wirelessPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            awaitingWirelessPermissions = false
            wirelessPermissionsReady = hasRequiredWirelessPermissions()
            appendLog(
                if (wirelessPermissionsReady) {
                    "Wireless startup permissions granted"
                } else {
                    "Wireless startup permissions denied missing=" +
                        missingWirelessPermissions().joinToString(",") { it.substringAfterLast('.') }
                },
            )
            wirelessPermissionsRefused = !wirelessPermissionsReady
            showMissingWirelessPermission()
            updateHotspotStatusBlock()
            maybeStartCarPlay()
        }
    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            microphoneAvailable = granted
            microphonePermissionResolved = true
            appendLog(if (granted) "Microphone permission granted" else "Microphone permission denied")
            requestStartupPrerequisites()
        }
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            awaitingLocationPermission = false
            locationPermissionAvailable = hasFineLocationPermission()
            if (locationPermissionAvailable) {
                appendLog("Location permission granted")
            } else if (locationReportingEnabled) {
                locationReportingEnabled = false
                if (!menuOpen) {
                    AirPlayPersistence.saveLocationReportingEnabled(
                        this@CarPlayHostActivity,
                        false,
                    )
                }
                locationReportingSwitch?.isChecked = false
                // Written past the menu, also while it is closed: the next opening builds it again.
                settingsMenuShows = null
                val approximateOnly =
                    grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                appendLog(
                    if (approximateOnly) {
                        "Precise location permission denied; location reporting disabled"
                    } else {
                        "Location permission denied; location reporting disabled"
                    },
                )
            }
            updateResolutionMenu()
            if (!menuOpen) requestStartupPrerequisites()
        }

    private val imagePicker =
        registerForActivityResult(ActivityResultContracts.GetContent(), ::cropSelectedImage)
    private val imageDocumentPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument(), ::cropSelectedImage)
    private fun cropSelectedImage(uri: Uri?) {
        if (uri == null) {
            externalActivityInProgress = false
            return
        }
        imageCrop.launch(
            Intent(this, ImageCropActivity::class.java)
                .setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
    private val imageCrop =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            externalActivityInProgress = false
            if (result.resultCode == RESULT_OK) {
                updateAirPlayIconPreview()
                appendLog("Custom AirPlay icon updated")
            }
        }

    // The full-window viewport stays independent of the letterboxed SurfaceView dimensions.
    private var videoView: View? = null
    private var blackCornerOverlay: CarPlayBlackCornerOverlay? = null
    private var pendingIphoneCornerMask: Pair<AirPlaySession, Pair<ByteArray, Int>>? = null
    private var iphoneCornerMaskDecodeGeneration = 0

    private fun localCornerRadius(): Int =
        if (blackCornerRadiusDp == CarPlayBlackCornerOverlay.IPHONE_MASK) 24 else blackCornerRadiusDp

    private fun clearIphoneCornerMask() {
        ++iphoneCornerMaskDecodeGeneration
        pendingIphoneCornerMask = null
        blackCornerOverlay?.setIphoneMask(null)
    }

    /** The UI owns session identity; Android decodes the streamed PNG off the control and UI threads. */
    private fun installIphoneCornerMask(session: AirPlaySession, png: ByteArray, displayWidth: Int) {
        val revision = ++iphoneCornerMaskDecodeGeneration
        Thread({
            val decoded = runCatching { IphoneCornerMask.decode(png, displayWidth) }.getOrNull()
            runOnUiThread {
                if (revision == iphoneCornerMaskDecodeGeneration && activeAirPlaySession === session &&
                    !shuttingDown.get() && blackCornerRadiusDp == CarPlayBlackCornerOverlay.IPHONE_MASK) {
                    if (decoded != null) {
                        blackCornerOverlay?.setIphoneMask(decoded)
                        appendLog("iPhone corner mask applied: ${decoded.size}px for width $displayWidth")
                    } else {
                        blackCornerOverlay?.setIphoneMask(null)
                        appendLog("iPhone corner mask rejected; using local radius fallback")
                    }
                } else decoded?.blackPixels?.recycle()
            }
        }, "diplay-iphone-corner-mask").start()
    }
    private var fallbackVideoView: SurfaceView? = null
    private var fallbackVideoBounds: CarPlaySurfaceBounds? = null
    // The last picture of a SurfaceView video output, kept when its surface goes (DiPlay leaves the screen) and
    // shown over the new surface until a new frame is rendered there: a still CarPlay screen sends no frame, so
    // the new surface would otherwise stay black until the next change (a touch).
    private var lastPicture: Bitmap? = null
    private var pictureHold: ImageView? = null
    private var pictureHoldBaseline = -1L
    private var pictureHoldStartMillis = 0L
    private var pictureCopyThreadStarted = false
    private val pictureCopyThread by lazy {
        pictureCopyThreadStarted = true
        android.os.HandlerThread("diplay-picture-copy").apply { start() }
    }
    private val pictureHoldTick = object : Runnable {
        override fun run() {
            val hold = pictureHold ?: return
            val rendered = sink?.liveVideoCounters()?.rendered ?: -1L
            val elapsed = SystemClock.uptimeMillis() - pictureHoldStartMillis
            if (lastPictureDone(rendered, pictureHoldBaseline, elapsed, PICTURE_HOLD_MAX_MILLIS)) {
                appendLog("Last picture hidden after ${elapsed} ms (${if (elapsed > PICTURE_HOLD_MAX_MILLIS) "timeout" else "new frame"})")
                hold.animate().alpha(0f).setDuration(150L).withEndAction {
                    hold.visibility = View.GONE
                    hold.setImageDrawable(null)
                }.start()
                return
            }
            mainHandler.postDelayed(this, 50L)
        }
    }
    // Asks the iPhone for a picture again while the new surface has shown none.
    private val pictureRetry = Runnable {
        if (pictureHold?.visibility == View.VISIBLE) {
            appendLog("No frame yet after returning; asking for a keyframe again")
            sink?.refreshPicture(SCREEN_TYPE_MAIN)
        }
    }
    // Smooth video (a setting): SurfaceView output with frames released at the iPhone's frame time.
    private var smoothVideo = false
    // Direct video output (a setting): SurfaceView output with frames shown as soon as they are decoded.
    private var directVideoOutput = false
    // Diagnostics setting: a game-style FPS counter over the picture.
    private var fpsCounter: FpsCounterOverlay? = null
    // Sinks whose sessions are being torn down; their decoders may still render to the current surface
    // until they have released their codecs, so a destroyed surface is detached from them too. A restart
    // and a shutdown can overlap, so this is a set.
    private val retiringSinks = java.util.concurrent.CopyOnWriteArraySet<AndroidMediaSink>()
    internal var sinkReleaseWaitMillis = SINK_RELEASE_WAIT_MILLIS
    private var videoSurfaceProbe: ViewTreeObserver.OnPreDrawListener? = null
    private var pictureBinding: CarPlayPicture.Binding? = null
    private var picturePanel: View? = null
    private var picturePanelGeneration = 0
    private var gestureOverlay: View? = null
    private var settingsMenu: View? = null
    private var overlaySettingsContentScroll: ScrollView? = null
    // The [settingsMenuState] the built menu's controls show, or null once they may show something else.
    // Values, not a hash: a collision would show a discarded edit. It holds the fields' own strings.
    private var settingsMenuShows: List<Any?>? = null
    // The [settingsMenuSurroundings] it was built in. No control changes them, so only a new menu follows them.
    private var settingsMenuBuiltIn: List<Any?>? = null
    private var mfiTargetGroup: RadioGroup? = null
    private var mfiI2cFields: View? = null
    private var mfiRemoteFields: View? = null
    private var mfiErrorView: TextView? = null
    private var mfiI2cPathInput: EditText? = null
    private var remoteMfiServerInput: EditText? = null
    private var remoteMfiTokenInput: EditText? = null
    private var settingsBaseline: SettingsBaseline? = null
    // The staged menu settings as they stood when it opened, so leaving can tell whether any
    // edit is pending. A hash, not the values: one of them is the hotspot passphrase.
    private var menuSettingsSignature: List<Any?>? = null
    // The same for the Wi-Fi details that Save checks, so details the menu left alone are not checked.
    private var menuWirelessNetworkSignature: Int? = null
    // Opens the menu page that holds a view; set by the menu that is showing.
    private var revealInSettingsMenu: (View) -> Unit = {}
    private var locationReportingSwitch: Switch? = null
    private var statusView: TextView? = null
    private var statusScrollView: ScrollView? = null
    private var stageStatusView: TextView? = null
    private var stageHintView: TextView? = null
    private var resolutionValueView: TextView? = null
    private var resolutionPreviewView: TextView? = null
    private var hotspotStatusView: TextView? = null
    private var manualHotspotFields: View? = null
    private var existingWifiFields: View? = null
    private var existingWifiErrorView: TextView? = null
    private var manualHotspotErrorView: TextView? = null
    private var iconPreviewView: ImageView? = null
    private var iconStatusView: TextView? = null
    private var safeAreaSummaryView: TextView? = null
    private var safeAreaEditor: View? = null
    private var safeAreaEditorView: SafeAreaEditorView? = null
    private var safeAreaEditSize: DisplaySize? = null
    private var safeAreaEditorActive = false
    private var externalActivityInProgress = false
    private var sink: AndroidMediaSink? = null
    private var controller: CarPlayController? = null
    private val videoSurfaceOwner = CarPlayVideoSurfaceOwner<Surface>(
        detach = { surface ->
            sink?.clearSurface(SCREEN_TYPE_MAIN, surface)
            sink?.clearSurface(SCREEN_TYPE_ALT, surface)
        },
        release = { it.release() },
    )
    private val currentSurface: Surface? get() = videoSurfaceOwner.current
    private var currentSurfaceTexture: SurfaceTexture? = null
    private var clusterPresentation: ClusterMapPresentation? = null
    private var clusterSurface: Surface? = null
    private var clusterMonitor: DiLink51ClusterMonitor? = null
    private var detectedCluster = ClusterActivityState.Snapshot(null, false)
    // Keep one surface per layer alive, including while its map card is hidden.
    private val clusterLayers = mutableMapOf<Boolean, ClusterMapPresentation>()
    // How often in a row the head unit refused DiPlay's cluster window, and when the cluster monitor may ask again.
    private var clusterWindowRefusals = 0
    private var clusterWindowRetryAt = 0L
    private var clusterTurnGuidance: com.shilapi.xcertplay.hud.ClusterTurnGuidance? = null
    private val clusterTurnOverlayListener: (com.shilapi.xcertplay.hud.ClusterTurnGuidance?) -> Unit = { guidance ->
        runOnUiThread {
            clusterTurnGuidance = guidance
            applyClusterTurnOverlay()
        }
    }
    // Copies of stream 111 outside the dashboard (centre card, launcher maps) each get their own decoder.
    private var stopPlayerSettings: (() -> Unit)? = null
    private fun observeClusterPlayerSettings() {
        stopPlayerSettings = com.shilapi.xcertplay.airplay.ClusterPlayerSettings.observe(this) {
            runOnUiThread {
                if (playerMode()) {
                    CenterMapOverlay.hide()
                    clusterSurface?.let { sink?.clearSurface(SCREEN_TYPE_ALT, it) }
                } else if (clusterOutputReady()) {
                    // TextureView retains its surface while GONE; no new surface callback arrives.
                    clusterSurface?.let { sink?.setSurface(SCREEN_TYPE_ALT, it) }
                }
                MapMirrors.reapply()
                MapMirrors.setStreamActive(!playerMode() && SCREEN_TYPE_ALT in activeScreenStreamTypes)
                updateClusterMapShown()
            }
        }
    }

    private fun playerMode() = com.shilapi.xcertplay.airplay.ClusterPlayerSettings.enabled(this)
    private val mirrorSink: (String, Surface?) -> Unit = { key, surface ->
        sink?.setMirrorSurface(SCREEN_TYPE_ALT, key, if (playerMode()) null else surface)
    }
    private val mirrorsChanged: () -> Unit = {
        updateClusterMapShown()
        if (MapMirrors.launcherShowsMap) CenterMapOverlay.hide()
    }
    // With Usage Access the card shows only over a home screen; null = not known (no monitor).
    private var homeMonitor: HomeScreenMonitor? = null
    private var homeScreenVisible: Boolean? = null
    private var isActivityStarted = false
    private val hideIdleCenterMap = Runnable {
        if (SCREEN_TYPE_ALT !in activeScreenStreamTypes) CenterMapOverlay.hide()
    }
    // Set while the cluster is handed back to the car because CarPlay's cluster stream stopped (#883).
    private var clusterReleasedWhileIdle = false
    private val releaseIdleCluster = Runnable {
        if (SCREEN_TYPE_ALT in activeScreenStreamTypes || isDestroyed || clusterReleasedWhileIdle ||
            (playerMode() && SCREEN_TYPE_MAIN in activeScreenStreamTypes)) return@Runnable
        // Most DiLink 5.1 builds keep their own cluster layers; nothing there has shown this problem.
        if (DiLink51Firmware.keepsClusterWhenIdle() || !AirPlayPersistence.loadClusterMapEnabled(this)) return@Runnable
        clusterReleasedWhileIdle = true
        appendLog("Cluster map: no CarPlay map for ${CLUSTER_IDLE_RELEASE_MILLIS / 1000} s; handing the cluster back to the car")
        dismissClusterPresentation()
    }
    // Set while the CarPlay screen says that the iPhone sends no picture.
    private var noPictureShown = false
    // A stuck iPhone opens the main screen stream but sends only keepalives on it until it is restarted (#975, #249).
    // A still screen sends no frames either, so only a session that never had one counts.
    private val noPictureCheck = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            val missing = SCREEN_TYPE_MAIN in activeScreenStreamTypes && sink?.mainVideoReceived == false
            if (missing && !noPictureShown) {
                appendLog("Screen stream open ${NO_PICTURE_MILLIS / 1000} s with no video frame; asking to restart the iPhone")
            }
            noPictureShown = missing
            updateDebugOverlays()
            if (missing) mainHandler.postDelayed(this, NO_PICTURE_RECHECK_MILLIS)
        }
    }
    private var activeDisplaySize: DisplaySize? = null
    /** The full-screen window DiPlay last had in front, for a start while it is covered (see [startWindow]). */
    private var frontWindow: CarPlayFrontWindow? = null
    private var pendingDisplaySize: DisplaySize? = null
    private var sessionDisplay: CarPlaySessionDisplay? = null
    private var touchOutsideContent = false
    private var displayScalePercent = 100
    private var displayScaleTenths = CarPlayDisplayScale.DEFAULT_TENTHS
    private var uiScalePercent = CarPlayUiScale.DEFAULT
    private var displayDiagnosticAttempt: String? = null
    private var hevcEnabled = true
    private var hevcSoftwareDecoderEnabled = false
    private var advancedAudioChannelMappingSupported = false
    private var advancedAudioChannelMapping = false
    private var navigationStreamType = 14
    private var debugLogsEnabled = false
    private var autoStartOnBoot = false
    private var manufacturer = AirPlayPersistence.DEFAULT_MANUFACTURER
    private var model = AirPlayPersistence.DEFAULT_MODEL
    private var oemLabel = AirPlayPersistence.DEFAULT_OEM_LABEL
    private var fps = AirPlayDisplaySettings.DEFAULT_FPS
    private var widthPhysicalMm = AirPlayDisplaySettings.DEFAULT_WIDTH_PHYSICAL_MM
    private var physicalSizeBasis = AirPlayDisplaySettings.DEFAULT_PHYSICAL_SIZE_BASIS
    private var maximumDetectedWidthPixels = 0
    private var maximumDetectedHeightPixels = 0
    private var rightHandDrive = false
    private var carPlayDock = CarPlayDock.AUTOMATIC
    /** The view areas the next session declares (see createAirPlayConfig). */
    private var pendingViewAreas: CarPlayViewAreas? = null
    // The still frame over a view-area switch (opt-in display transitions).
    private var resizeBridge: SplitResizeBridge? = null
    /**
     * The opt-in display transitions (Advanced → Display) as the running session read them: the waiting
     * screen until the first frame, the remembered split sizes and the still frame over a window change.
     * Off, the head unit keeps main's behaviour.
     */
    private var displayTransitions = false
    private var splitHistoryGeneration = 0L
    private var resizeTouchSuppressed = false
    /** The dock the running session declared; null before the first connection. */
    private var sessionDock: CarPlayDock? = null
    private var hideTopBar = true
    private var hideBottomBar = true
    private var temporarySystemBarsEnabled = false
    private var temporarySystemBarsVisible = false
    private val hideTemporarySystemBars = Runnable {
        temporarySystemBarsVisible = false
        applyFullscreenMode()
    }
    private var harmanFullscreenEnabled = false
    private var harmanFullscreenApplied = false
    private var safeAreaDrawOutside = true
    private var mainDisplayDisableSafeArea = false
    private var blackCornerRadiusDp = 0
    private var locationReportingEnabled = false
    private var locationPermissionAvailable = false
    private var microphoneAvailable = false
    private var microphonePermissionResolved = false
    private var wirelessEnabled = false
    private var mfiTarget = MfiTarget.LOCAL
    private var mfiI2cPath = AirPlayPersistence.DEFAULT_MFI_I2C_PATH
    private var remoteMfiServer = ""
    private var remoteMfiToken = ""
    private var wirelessPermissionsReady = false
    private var wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P
    private var manualHotspotSsid = ""
    private var existingWifiSsid = ""
    private var existingWifiPassphrase = ""
    private var existingWifiInterface = ""
    private var manualHotspotPassphrase = ""
    private var manualHotspotBand = ManualHotspotBand.AUTO
    private var manualHotspotChannel = 0
    private var manualHotspotSecurity = ManualHotspotSecurity.OPEN
    private var manualHotspotInterface = ""
    private var awaitingVpnConsent = false
    private var vpnAdbConsentTried = false
    private var awaitingWirelessPermissions = false
    private var wirelessPermissionsRefused = false
    private var awaitingWiredPermissions = false
    private var wiredPermissionsResolved = false
    private var awaitingLocationPermission = false
    private var vpnReady = false
    private var hotspotStatus = HotspotStatus(state = "off")
    private var menuOpen = false
    private var overlayMenuCategoryKey: String? = null
    private var overlaySmallWindowMode = 0
    private var overlayConnectOnOpen = false
    private var overlayConnectOnBluetooth = false
    private var overlayShowLanes = true
    private var overlayShowArrival = true
    private var overlayClusterMapOnlyNavi = false
    private var overlayLauncherReturnsToCarPlay = true
    private var overlayBtSuspend = false
    private var overlaySmoothVideo = false
    private var overlayMediaChannel = 0
    private var overlayNavigationChannel = 0
    private var overlayMediaBufferMillis = com.shilapi.xcertplay.media.MediaAudioBuffer.DEFAULT_MILLIS
    private var latestStage = "Preparing CarPlay"
    /** English strings for [friendlyStage], whose keywords are English whatever the UI language. */
    private val englishResources: Resources by lazy {
        createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.ENGLISH) })
            .resources
    }
    private var darkMode = false
    private var appNight = true
    private var hostAppearanceResumed = false
    private var callPopupSessionReady = false
    private var hideBydCallPopup = false
    private var paintWaitingScreen: () -> Unit = {}
    private var carPlayNightMode = CarPlayNightMode.SYSTEM
    private var nightSchedule = CarPlayNightSchedule()
    private var ambientLightThreshold = AmbientLightThreshold()
    private var ambientDelaySeconds = 2
    private var nightModeDiagnosticSource = ThemeModeDiagnostics.Source.CARPLAY_MODE
    private val nightModeController by lazy {
        CarPlayNightModeController(
            light = AndroidAmbientLight(this),
            scheduler = MainThreadNightModeScheduler(),
            initialNight = darkMode,
            onNightChanged = { night ->
                darkMode = night
                if (hostAppearanceResumed) AppAppearanceRuntime.publishHost(this, night)
                refreshAppAppearance()
                paintWaitingScreen()
                applyClusterTurnOverlay()
                appendLog("CarPlay switched to ${if (night) "night" else "day"} mode")
                logThemeState(nightModeDiagnosticSource, resources.configuration)
                syncAirPlayDarkMode(nightModeDiagnosticSource)
            },
        )
    }
    private val themeDiagnostics = ThemeModeDiagnostics()
    private var lastConfiguration: Configuration? = null
    private var activeAirPlaySession: AirPlaySession? = null
    private val activeScreenStreamTypes = mutableSetOf<Int>()
    private var handshakeResetInProgress = false
    private var startAfterHandshakeReset = false
    private var restartGeneration = 0
    private var reconnectScheduled = false
    // The marker safe area is fixed when stream 111 is requested. Compare it with the
    // observed instrument mode so a late Usage Access result or a live mode change is applied.
    // The scheduled retry, and whether its failure asked the driver to turn Bluetooth on. Bluetooth
    // turning on then runs it at once, instead of after a back-off of up to 30 s.
    private var pendingReconnect: Runnable? = null
    private var reconnectWaitsForBluetooth = false
    private val bluetoothOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) != BluetoothAdapter.STATE_ON) return
            val retry = pendingReconnect ?: return
            if (!reconnectScheduled || !reconnectWaitsForBluetooth) return
            appendLog("Bluetooth turned on; retrying now")
            mainHandler.removeCallbacks(retry)
            mainHandler.post(retry)
        }
    }
    // How often the current controller reached its control loop, and whether a loss came after the
    // last time. A retry scheduled before the count went up leaves the attempt alone only while it is
    // still running when the retry fires (#873).
    private var controlRunningCount = 0
    private var lossSinceControlRunning = false
    private var requestedSmallWindowForStream: Boolean? = null
    /** Wheel-menu navi mode from ADB (DiLink 5). Null until a successful read. */
    @Volatile private var adbNaviMode: com.shilapi.xcertplay.hud.BydClusterNaviMode? = null
    private var sessionLog: SessionLogFile? = null
    /** This screen's sink for [com.shilapi.xcertplay.telecom.PhoneAudioRoute.diagnostics]; cleared only if still ours. */
    private var phoneAudioDiagnostics: ((String) -> Unit)? = null
    private var gestureFingerCount = 3
    private var swipeOpensFullSettings = false
    private var settingsGestureHint: TextView? = null
    private var gestureSequenceActive = false
    private var gestureTracking = false
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    // With the settings swipe on, a new touch reaches the iPhone only after SETTINGS_SWIPE_HOLD_MILLIS,
    // a lift or a move past the touch slop. The swipe's other fingers land inside that time; a first
    // finger already pressed on the iPhone was released by the swipe and became a tap on what lay under it.
    private var heldTouch: MotionEvent? = null
    private var heldTouchContent: CarPlayVideoLayout? = null
    private var heldTouchX = 0f
    private var heldTouchY = 0f
    private val sendHeldTouch = Runnable { flushHeldTouch() }
    private var recoveryPendingAfterMenu = false
    private var failurePendingAfterMenu: CarPlayStatus.Failed? = null
    private val shuttingDown = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestDelayedAssignedSiri = Runnable {
        val pending = delayedDoubleSiri
        delayedDoubleSiri = null
        if (pending == null || !WheelZoomSettings.siriDoublePress(this) ||
            !WheelZoomSettings.isSiriKey(this, pending.assignedKey) ||
            activeAirPlaySession !== pending.session || inCall(this)) return@Runnable
        val sent = controller?.requestSiri() == true
        appendLog("Siri: assigned double key ${pending.keyCode} sent=$sent " +
            "intervalMs=${pending.intervalMillis} delayMs=${pending.triggerDelayMillis}")
    }
    private var sidePanel: LinearLayout? = null
    // Everything on the panel's card, in one Compose surface so the resize blur covers it as a whole.
    // Both are built when the panel first opens (ensureSidePanelContents), so a session that never opens it
    // composes nothing and reads nothing.
    private var sidePanelCompose: androidx.compose.ui.platform.ComposeView? = null
    private var sidePanelModel: com.shilapi.xcertplay.panel.SidePanelModel? = null
    // The tiles' colours as Compose state, so a day/night change repaints the composed tiles, not only the card.
    private val sidePanelTilePalette =
        androidx.compose.runtime.mutableStateOf<com.shilapi.xcertplay.panel.TilePalette?>(null)
    // The side panel's whole screen in window pixels and the panel edge that faces CarPlay (Gravity.START when
    // the panel is right of CarPlay, END when left of it, TOP when below it), for dragging that edge.
    private var sidePanelScreen: RectF? = null
    private var sidePanelEdge = Gravity.START
    private var sidePanelDrag: FloatArray? = null
    // The grip on the panel edge shows for a few seconds when the panel opens or its edge is touched, then fades.
    private var sidePanelGrip: Drawable? = null
    private var sidePanelGripAlpha = 255
    private var sidePanelGripAnimator: ValueAnimator? = null
    private val sidePanelGripFade = Runnable { animateSidePanelGrip(0, 600L) }
    // The tab at the screen edge the side panel takes; dragging it out opens the panel (null drag: not dragged yet).
    private var sidePanelTab: View? = null
    private var sidePanelTabDrag: FloatArray? = null
    // Until a touch on the tab shows it is a drag, copies of its events wait here; CarPlay under the tab
    // gets them when it is not (a tap, a scroll along the edge, a long press), and the rest of that touch.
    private val sidePanelTabHeld = mutableListOf<MotionEvent>()
    private var sidePanelTabToCarPlay = false
    private val sidePanelTabLongPress = Runnable {
        val tab = sidePanelTab
        if (tab != null && sidePanelTabDrag?.get(1) == 0f) handSidePanelTabTouchToCarPlay(tab)
    }
    private var sidePanelTabFrom: Int? = null
    // While the panel edge moves: CarPlay's last picture blurred over the video, and the panel's contents blurred.
    // It fades as soon as the finger lifts: in the car CarPlay's own resize transition looked quicker without it held.
    private var sidePanelBlur: ImageView? = null
    private var sidePanelBlurring = false
    private var sidePanelBlurActive = false
    private var sidePanelBlurGeneration = 0
    private val sidePanelBlurEnd = Runnable { finishSidePanelBlur() }
    private fun finishSidePanelBlur() {
        sidePanelBlurActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            sidePanelCompose?.setRenderEffect(null)
        }
        sidePanelBlur?.let { overlay ->
            if (overlay.visibility != View.VISIBLE) return@let
            overlay.animate().alpha(0f).setDuration(400L).withEndAction {
                if (sidePanelBlurActive) return@withEndAction
                overlay.visibility = View.GONE
                overlay.setImageDrawable(null)
            }.start()
        }
    }

    // The tab's pill shows for a few seconds when a session starts or the tab is tapped, then fades; the tab still drags without it.
    private var sidePanelTabHintFor: CarPlayViewAreas? = null
    private var sidePanelTabHint = false
    private val sidePanelTabFade = Runnable {
        sidePanelTabHint = false
        sidePanelTab?.background?.let { pill ->
            ObjectAnimator.ofInt(pill, "alpha", pill.alpha, 0).setDuration(600L).start()
        }
    }
    private var sidePanelShown = false
    private var sidePanelOpenSplit = false
    private var sidePanelOpenPortrait = false
    private var sidePanelAreaAttempts = 0
    private var sidePanelAreaForShow = false
    // The view-area command can be refused while the session's main-screen token is not ready yet
    // (seen on the first open of a fresh session); the panel shows anyway and the command is retried
    // with a short backoff until it lands or the panel's state changes. A show still refused after the
    // last retry closes the panel again, so it does not stay over CarPlay, which kept the whole screen.
    private val sidePanelAreaRetry = object : Runnable {
        override fun run() {
            if (sidePanelShown != sidePanelAreaForShow || sidePanelAreaAttempts >= SIDE_PANEL_AREA_RETRIES) return@run
            sidePanelAreaAttempts++
            if (sendSidePanelArea(sidePanelAreaForShow)) {
                // The area in use changed after the last layout: place the video and the panel for it now.
                videoView?.let { updateVideoLayout(it.width, it.height) }
                return@run
            }
            if (sidePanelAreaAttempts >= SIDE_PANEL_AREA_RETRIES) {
                appendLog("Side panel ${if (sidePanelAreaForShow) "shown" else "hidden"}: view area still refused " +
                    "after $SIDE_PANEL_AREA_RETRIES retries${if (sidePanelAreaForShow) "; panel closed" else ""}")
                if (sidePanelAreaForShow) {
                    resetSidePanel()
                    videoView?.let { updateVideoLayout(it.width, it.height) }
                }
                return@run
            }
            mainHandler.postDelayed(this, sidePanelRetryDelay(sidePanelAreaAttempts))
        }
    }
    private fun sidePanelRetryDelay(attempt: Int): Long = when (attempt) {
        0 -> 800L
        1 -> 2_000L
        else -> 4_000L
    }
    private val sidePanelTick = object : Runnable {
        override fun run() {
            refreshSidePanel()
            if (sidePanelShown) mainHandler.postDelayed(this, SIDE_PANEL_REFRESH_MILLIS)
        }
    }
    private val teardownExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val airPlayCommandExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    // Reads, writes and decodes the custom car-button icon in order, away from the touch path.
    private val iconExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var iconPreviewGeneration = 0
    // Main thread. Set once the menu replaces or removes the icon; see [awaitMenuIconChange].
    private var menuChangedIcon = false
    internal var iconIoWaitMillis = ICON_IO_EXIT_WAIT_MILLIS
    private val logLines = ArrayDeque<LogEntry>()
    private val expireOldLogLines = Runnable { refreshLogView(System.currentTimeMillis()) }
    private val refreshTurnOverlay = object : Runnable {
        override fun run() {
            com.shilapi.xcertplay.hud.BydNavigationOutputs.refreshTurnOverlay()
            mainHandler.postDelayed(this, 1_000L)
        }
    }
    // Some head units (e.g. BYD DiLink) update resources.configuration for day/night
    // without delivering onConfigurationChanged, so poll while the activity is visible.
    private val pollConfiguration = object : Runnable {
        override fun run() {
            refreshConfiguration(source = ThemeModeDiagnostics.Source.POLL)
            mainHandler.postDelayed(this, CONFIGURATION_POLL_INTERVAL_MILLIS)
        }
    }
    private val applyDisplaySize = Runnable {
        val size = pendingDisplaySize ?: return@Runnable
        pendingDisplaySize = null
        // 应用排队尺寸前再确认当前窗口，拒绝过期事件。
        // A queued old resize must not select an area after the window has already changed again.
        val view = videoView
        if (displayTransitions && view != null && view.width > 0 && view.height > 0 &&
            (view.width != size.width || view.height != size.height)) {
            scheduleDisplaySize(view.width, view.height)
            return@Runnable
        }
        applyDisplaySize(size)
    }

    // A size change waited for DiPlay's video player (#1180); checked again once the bars it hid are back.
    private var videoPlayerHeldSize = false
    private var videoPlayerSettling = false
    private val recheckSizeAfterVideoPlayer = Runnable {
        videoPlayerSettling = false
        videoPlayerHeldSize = false
        val view = videoView ?: return@Runnable
        if (view.width > 0 && view.height > 0) {
            appendLog("Video player closed; checking the window again at ${view.width}x${view.height}")
            scheduleDisplaySize(view.width, view.height)
        }
    }

    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            val existing = currentSurface
            val surface = if (
                existing != null &&
                currentSurfaceTexture === texture &&
                existing.isValid
            ) {
                existing
            } else {
                Surface(texture).also {
                    videoSurfaceOwner.replace(it, releaseOnDetach = true)
                    currentSurfaceTexture = texture
                }
            }
            appendLog(if (existing === surface) "Texture surface reused" else "Texture surface created")
            attachSurface(surface)
            updateVideoLayout(width, height)
            scheduleDisplaySize(width, height)
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
            updateVideoLayout(width, height)
            scheduleDisplaySize(width, height)
        }

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            if (currentSurfaceTexture !== texture) return true
            currentSurface?.let(videoSurfaceOwner::clear)
            currentSurfaceTexture = null
            appendLog("Texture surface destroyed")
            return true
        }

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    }

    private val fallbackSurfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            if (isDestroyed || holder !== fallbackVideoView?.holder) return
            val surface = holder.surface
            videoSurfaceOwner.replace(surface, releaseOnDetach = false)
            appendLog("SurfaceView video surface created valid=${surface.isValid}")
            attachSurface(surface)
            videoView?.let { updateVideoLayout(it.width, it.height) }
            showLastPicture()
            // A still CarPlay screen sends no frames, so ask for one instead of showing the parked gap, in every
            // SurfaceView output (smooth video, direct output), and again while none has come.
            sink?.refreshPicture(SCREEN_TYPE_MAIN)
            mainHandler.removeCallbacks(pictureRetry)
            mainHandler.postDelayed(pictureRetry, 1_000L)
            mainHandler.postDelayed(pictureRetry, 2_000L)
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (holder !== fallbackVideoView?.holder) return
            // Holder dimensions describe the fitted video, not the host window/CarPlay canvas.
            videoView?.let { updateVideoLayout(it.width, it.height) }
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            val surface = holder.surface
            captureLastPicture()
            // The SurfaceHolder contract: nothing may render to the surface once this returns. Every decoder
            // is asked at once, then waited for against one deadline; each confirms once it has moved,
            // parked or released its codec, and closing decoders count once their workers exit. With
            // smooth video the live session's main decoder parks off screen and keeps its state.
            val live = sink
            val detaches = (listOfNotNull(live) + retiringSinks).distinct()
                .map { owner -> owner.beginSurfaceDetach(surface, parkMain = smoothVideo && owner === live) }
            val confirmed = detaches.map { it.await() }.all { it }
            videoSurfaceOwner.clear(surface)
            appendLog("SurfaceView video surface destroyed detachConfirmed=$confirmed")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (CarPlayScreen.forwarded(this)) {
            forwarded = true
            return
        }
        val bluetoothState = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(bluetoothOnReceiver, bluetoothState, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(bluetoothOnReceiver, bluetoothState)
        }
        NavigationWidgetUpdater.attach(applicationContext)
        CarPlayCallKeys.install(applicationContext)
        CenterMapOverlay.requestShow = ::showCenterMap
        MapMirrors.sink = mirrorSink
        MapMirrors.onChanged = mirrorsChanged
        observeClusterPlayerSettings()
        languagePreferenceAtCreate = AppLocale.preference(this)
        if (isIphoneUsbAttachment(intent)) {
            AirPlayPersistence.saveWirelessEnabled(this, false)
        }
        if (runCatching { DiPlayBootstrap.ensure(this, AirPlayPersistence.loadMfiTarget(this)) }.isFailure) {
            OwnScreenStart.start(this, Intent(this, DiPlayActivity::class.java), ::appendLog)
            finish(); return
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.registerDisplayListener(clusterDisplayListener, mainHandler)
        initializeSessionLog()
        lastConfiguration = Configuration(resources.configuration)
        darkMode = savedInstanceState?.getBoolean("carplay_night_active")
            ?: nightModeOrNull(resources.configuration.uiMode) ?: false
        appNight = resolveAppNightNow(darkMode)
        logThemeState(ThemeModeDiagnostics.Source.CREATE, resources.configuration)
        advancedAudioChannelMappingSupported =
            resources.getBoolean(R.bool.config_advanced_audio_channel_mapping)
        airPlayIdentity = AirPlayPersistence.loadIdentity(this)
        loadPersistedSettings()
        locationPermissionAvailable = hasFineLocationPermission()
        setContentView(buildContentView())
        applyFullscreenMode()
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (picturePanel != null) {
                        closePicturePanel()
                    } else if (menuOpen) {
                        if (safeAreaEditorActive) closeSafeAreaEditor() else leaveSettingsMenu()
                    } else {
                        showDiPlayHome()
                    }
                }
            },
        )

        appendLog(
            "Host started; MFI target=${mfiTargetLabel(mfiTarget)}; " +
                "transport=${if (wirelessEnabled) "wireless" else "wired"}; " +
                "task=$taskId (${if (this is SameTaskCarPlayHostActivity) "DiPlay's task" else "own task"})",
        )
        val reusedBackgroundSession = adoptBackgroundSession()
        microphoneAvailable =
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        microphonePermissionResolved = microphoneAvailable
        if (reusedBackgroundSession) {
            updateDebugOverlays()
        } else if (microphonePermissionResolved) {
            requestStartupPrerequisites()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun loadPersistedSettings() {
        carPlayDock = CarPlayDock.load(this)
        carPlayNightMode = AirPlayPersistence.loadCarPlayNightMode(this)
        ambientLightThreshold = AirPlayPersistence.loadAmbientLightThreshold(this)
        ambientDelaySeconds = AirPlayPersistence.loadAmbientDelaySeconds(this)
        nightSchedule = AirPlayPersistence.loadCarPlayNightSchedule(this)
        nightModeController.configure(
            carPlayNightMode,
            nightModeOrNull(resources.configuration.uiMode) ?: false,
            ambientLightThreshold,
            ambientDelaySeconds,
            nightSchedule,
        )
        gestureFingerCount = AirPlayPersistence.loadSettingsGestureFingers(this)
        swipeOpensFullSettings = AirPlayPersistence.loadSwipeOpensFullSettings(this)
        displayScalePercent = AirPlayPersistence.loadDisplayScalePercent(this)
        displayScaleTenths = CarPlayDisplayScale.sanitize((displayScalePercent + 5) / 10)
        // Size is now chosen only through CarPlaySize; ignore the canvas scale older builds stored.
        uiScalePercent = CarPlayUiScale.DEFAULT
        hevcEnabled = AirPlayPersistence.loadHevcEnabled(this)
        hevcSoftwareDecoderEnabled =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                AirPlayPersistence.loadHevcSoftwareDecoderEnabled(this)
        advancedAudioChannelMapping =
            advancedAudioChannelMappingSupported &&
                AirPlayPersistence.loadAdvancedAudioChannelMapping(this)
        navigationStreamType = AirPlayPersistence.loadNavigationStreamType(this)
        debugLogsEnabled = AirPlayPersistence.loadDebugLogsEnabled(this)
        autoStartOnBoot = AirPlayPersistence.loadAutoStartOnBoot(this)
        overlaySmallWindowMode = AirPlayPersistence.loadClusterSmallWindowMode(this)
        overlayConnectOnOpen = DiPlayPreferences.autoConnect(this)
        overlayConnectOnBluetooth = DiPlayPreferences.connectOnPhoneBluetooth(this)
        overlayShowLanes = AirPlayPersistence.loadClusterTurnCardShowLanes(this)
        overlayShowArrival = AirPlayPersistence.loadClusterTurnCardShowArrival(this)
        overlayClusterMapOnlyNavi = com.shilapi.xcertplay.hud.BydOutputSettings.clusterStreamPause(this)
        overlayLauncherReturnsToCarPlay = AirPlayPersistence.loadLauncherReturnsToCarPlay(this)
        overlayBtSuspend = AirPlayPersistence.loadBtSuspendDuringCarplay(this)
        overlaySmoothVideo = AirPlayPersistence.loadSmoothVideo(this)
        overlayMediaChannel = AirPlayPersistence.loadMediaAudioChannel(this)
        overlayNavigationChannel = AirPlayPersistence.loadNavigationAudioChannel(this)
        manufacturer = AirPlayPersistence.loadManufacturer(this)
        model = AirPlayPersistence.loadModel(this)
        oemLabel = AirPlayPersistence.loadOemLabel(this)
        fps = AirPlayPersistence.loadFps(this)
        widthPhysicalMm = AirPlayPersistence.loadWidthPhysicalMm(this)
        physicalSizeBasis = AirPlayPersistence.loadPhysicalSizeBasis(this)
        AirPlayPersistence.loadMaximumDetectedDisplay(this).let { (width, height) ->
            maximumDetectedWidthPixels = width
            maximumDetectedHeightPixels = height
        }
        rightHandDrive = AirPlayPersistence.loadRightHandDrive(this)
        hideTopBar = AirPlayPersistence.loadHideTopBar(this)
        hideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
        temporarySystemBarsEnabled = AirPlayPersistence.loadTemporarySystemBars(this)
        harmanFullscreenEnabled = AirPlayPersistence.loadHarmanFullscreen(this)
        safeAreaDrawOutside = AirPlayPersistence.loadSafeAreaDrawOutside(this)
        mainDisplayDisableSafeArea = AirPlayPersistence.loadMainDisplayDisableSafeArea(this)
        blackCornerRadiusDp = AirPlayPersistence.loadBlackCornerRadiusDp(this)
        blackCornerOverlay?.radiusDp = localCornerRadius()
        if (blackCornerRadiusDp != CarPlayBlackCornerOverlay.IPHONE_MASK) clearIphoneCornerMask()
        locationPermissionAvailable = hasFineLocationPermission()
        loadConnectionSettings()
        overlayMediaBufferMillis = AirPlayPersistence.loadMediaBufferMillis(this, wirelessEnabled)
        wirelessPermissionsReady = !wirelessEnabled || hasRequiredWirelessPermissions()
    }

    /**
     * Connection settings owned by the settings screen ([DiPlayActivity]). It saves them in this
     * process while this screen keeps running, so they are re-read on every resume instead of
     * relying on the snapshot [onCreate] took: otherwise the next handshake would keep using the
     * mode, hotspot and MFI settings that were current when this screen was first opened.
     */
    private fun loadConnectionSettings() {
        hideBydCallPopup = AirPlayPersistence.loadHideBydCallPopup(this)
        wirelessEnabled = AirPlayPersistence.loadWirelessEnabled(this)
        mfiTarget = AirPlayPersistence.loadMfiTarget(this)
        mfiI2cPath = AirPlayPersistence.loadMfiI2cPath(this)
        remoteMfiServer = AirPlayPersistence.loadRemoteMfiServer(this)
        remoteMfiToken = AirPlayPersistence.loadRemoteMfiToken(this)
        locationReportingEnabled = AirPlayPersistence.loadLocationReportingEnabled(this)
        wirelessHotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
        existingWifiSsid = AirPlayPersistence.loadExistingWifiSsid(this)
        existingWifiPassphrase = AirPlayPersistence.loadExistingWifiPassphrase(this)
        existingWifiInterface = AirPlayPersistence.loadExistingWifiInterface(this)
        manualHotspotSsid = AirPlayPersistence.loadManualHotspotSsid(this)
        manualHotspotPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(this)
        manualHotspotBand = AirPlayPersistence.loadManualHotspotBand(this)
        manualHotspotChannel = AirPlayPersistence.loadManualHotspotChannel(this)
        manualHotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(this)
        manualHotspotInterface = AirPlayPersistence.loadManualHotspotInterface(this)
    }

    private fun requestStartupPrerequisites() {
        if (locationReportingEnabled && !locationPermissionAvailable) {
            requestLocationPermission()
            return
        }
        if (wirelessEnabled) {
            requestWirelessPermissions()
        } else {
            requestVpnConsent()
        }
    }

    private fun requestLocationPermission() {
        if (locationPermissionAvailable || awaitingLocationPermission) return
        awaitingLocationPermission = true
        locationPermission.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    }

    private fun hasFineLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestVpnConsent() {
        if (awaitingVpnConsent) return
        val consent = try {
            CarPlayVpnService.prepare(this)
        } catch (error: ActivityNotFoundException) {
            onVpnConsentUnavailable("prepare", null, error)
            return
        } catch (error: SecurityException) {
            onVpnConsentUnavailable("prepare", null, error)
            return
        }
        if (consent == null) {
            vpnReady = true
            // Consent can arrive after the ADB step was shown, from the command run on a computer; the step is done.
            showConnectionHelp(null)
            maybeStartCarPlay()
            return
        }
        vpnReady = false
        awaitingVpnConsent = true
        try {
            vpnConsent.launch(consent)
        } catch (error: ActivityNotFoundException) {
            onVpnConsentUnavailable("launch", consent, error)
        } catch (error: SecurityException) {
            onVpnConsentUnavailable("launch", consent, error)
        }
    }

    private fun onVpnConsentResult(resultCode: Int) {
        // A failed launch clears the pending state; a late result must not authorize that attempt.
        if (!awaitingVpnConsent) return
        awaitingVpnConsent = false
        vpnReady = resultCode == RESULT_OK
        if (vpnReady) {
            maybeStartCarPlay()
        } else {
            setStatus(R.string.vpn_consent_was_denied)
        }
    }

    private fun onVpnConsentUnavailable(operation: String, consent: Intent?, error: RuntimeException) {
        awaitingVpnConsent = false
        vpnReady = false
        val diagnostic = "VPN consent unavailable operation=$operation " +
            "failureClass=${error.javaClass.simpleName} " +
            "component=${consent?.component?.flattenToString() ?: "none"}"
        Log.w(TAG, diagnostic, error)
        appendLog(diagnostic)
        setStatus(R.string.vpn_authorization_unavailable)
        if (!vpnAdbConsentTried) preConsentVpnOverAdb()
    }

    /** Without a consent dialog, the car's approved adb can allow the VPN instead (#604). */
    private fun preConsentVpnOverAdb() {
        vpnAdbConsentTried = true
        val app = applicationContext
        Thread({
            val access = runCatching { VpnPreConsent.grant(app) }.getOrDefault(LocalAdb.Access.UNREACHABLE)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val granted = runCatching { CarPlayVpnService.prepare(this) == null }.getOrDefault(false)
                appendLog("VPN consent over adb access=$access granted=$granted")
                if (granted && !awaitingVpnConsent && !vpnReady) {
                    vpnReady = true
                    maybeStartCarPlay()
                } else if (!granted && !awaitingVpnConsent && !wirelessEnabled) {
                    setStatus(VpnPreConsent.stage(access))
                    connectionInstructionsView?.visibility = View.GONE
                    connectionHelpView?.apply {
                        text = getString(R.string.vpn_authorization_adb_command, packageName)
                        visibility = View.VISIBLE
                    }
                }
            }
        }, "diplay-vpn-adb-consent").start()
    }

    private fun requestWirelessPermissions() {
        // Only what is not allowed yet is asked for (#784, see WirelessPermissions.toRequest). The answer is
        // still judged on every required permission, in the callback of wirelessPermissions.
        val permissionsToRequest =
            WirelessPermissions.toRequest(requiredWirelessPermissions(), missingWirelessPermissions())
        if (permissionsToRequest.isEmpty()) {
            wirelessPermissionsReady = true
            updateHotspotStatusBlock()
            maybeStartCarPlay()
            return
        }
        wirelessPermissionsReady = false
        updateHotspotStatusBlock()
        awaitingWirelessPermissions = true
        // With the time on each line, an answer in the same instant shows that Android put up no dialog.
        appendLog(
            "Wireless startup permissions asked=" +
                permissionsToRequest.joinToString(",") { it.substringAfterLast('.') },
        )
        wirelessPermissions.launch(permissionsToRequest.toTypedArray())
    }

    private fun hasRequiredWirelessPermissions(): Boolean =
        requiredWirelessPermissions().all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    private fun missingWirelessPermissions(): List<String> =
        requiredWirelessPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    /**
     * Once the wireless start permissions were refused, by the driver or silently by Android (#290), the
     * screen names the access to allow instead of waiting for the iPhone. Allowing it in the app permissions
     * brings the driver back here, where the start goes on.
     */
    private fun showMissingWirelessPermission() {
        if (wirelessPermissionsReady || !wirelessEnabled) {
            wirelessPermissionsRefused = false
            return
        }
        if (!wirelessPermissionsRefused) return
        setConnectionStage(WirelessPermissions.refusalMessage(missingWirelessPermissions()))
    }

    private fun requiredWirelessPermissions(): List<String> =
        WirelessPermissions.required(wirelessHotspotMode, Build.VERSION.SDK_INT)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isIphoneUsbAttachment(intent)) {
            if (wirelessEnabled) {
                if (menuOpen) cancelSettingsEdits()
                AirPlayPersistence.saveWirelessEnabled(this, false)
                wirelessEnabled = false
                wirelessPermissionsReady = true
                if (controller != null) {
                    restartCarPlay("switching to USB")
                }
                requestStartupPrerequisites()
            } else if (controller == null) {
                requestStartupPrerequisites()
            }
        }
    }

    private fun isIphoneUsbAttachment(intent: Intent): Boolean {
        if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return false
        val device = androidx.core.content.IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        return device?.vendorId == IphoneUsbMatcher.APPLE_VENDOR_ID
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        // CarPlay came on screen, new or reused (a USB attach brings back the open screen): a question
        // covered earlier in DiPlay must not start wireless later.
        StartupPhonePicker.coveredAutomaticQuestion = false
        logThemeState(ThemeModeDiagnostics.Source.START, resources.configuration)
        mainHandler.removeCallbacks(pollConfiguration)
        mainHandler.post(pollConfiguration)
        CenterMapOverlay.onDiPlayScreenShown()
        LauncherBubble.attach(this)
        LauncherBubble.onAppScreenShown()
        // Opt-in (#1450): with car Bluetooth audio, coming back while the iPhone plays brings the car's player back.
        CarPlayMediaKeys.onCarPlayScreenShown()
        homeMonitor?.stop()
        homeScreenVisible = null
        // Read here so a change made in Settings applies when the projection comes back.
        if (AirPlayPersistence.loadFpsCounter(this)) fpsCounter?.start() else fpsCounter?.stop()
    }

    override fun onResume() {
        super.onResume()
        WheelKeyServiceReset.cancelPendingRestart()
        WheelKeyService.restoreIfNeeded(this)
        hostAppearanceResumed = true
        ClusterActivityOutput.setTurnCameraHostForeground(this, true)
        updateCallPopupGuard()
        val savedNightMode = AirPlayPersistence.loadCarPlayNightMode(this)
        val savedThreshold = AirPlayPersistence.loadAmbientLightThreshold(this)
        val savedDelay = AirPlayPersistence.loadAmbientDelaySeconds(this)
        val savedSchedule = AirPlayPersistence.loadCarPlayNightSchedule(this)
        val systemNight = nightModeOrNull(resources.configuration.uiMode) ?: false
        if (savedNightMode != carPlayNightMode || savedThreshold != ambientLightThreshold ||
            savedDelay != ambientDelaySeconds || savedSchedule != nightSchedule) {
            carPlayNightMode = savedNightMode
            ambientLightThreshold = savedThreshold
            ambientDelaySeconds = savedDelay
            nightSchedule = savedSchedule
            nightModeController.configure(carPlayNightMode, systemNight, ambientLightThreshold, ambientDelaySeconds,
                nightSchedule)
        }
        nightModeController.resume(systemNight)
        AppAppearanceRuntime.publishHost(this, darkMode)
        refreshAppAppearance()
        (clusterLayers.values + listOfNotNull(clusterPresentation)).distinct().forEach {
            it.setTurnCameraExperimentActive(true)
        }
        if (!menuOpen) {
            displayScalePercent = AirPlayPersistence.loadDisplayScalePercent(this)
            displayScaleTenths = CarPlayDisplayScale.sanitize((displayScalePercent + 5) / 10)
            updateResolutionMenu()
        }
        if (intent.getBooleanExtra("picture_controls", false)) {
            intent.removeExtra("picture_controls")
            openPicturePanel()
        }
        val languagePreference = AppLocale.preference(this)
        if (Build.VERSION.SDK_INT < 33 && languagePreference != languagePreferenceAtCreate) {
            languagePreferenceAtCreate = languagePreference
            recreate()
            return
        }
        // The settings screen returns here with FLAG_ACTIVITY_REORDER_TO_FRONT, so this screen is
        // resumed, not recreated: refresh what that screen can change before it is used again.
        if (!menuOpen) loadConnectionSettings()
        locationPermissionAvailable = hasFineLocationPermission()
        if (locationReportingEnabled && !locationPermissionAvailable && !menuOpen) {
            requestLocationPermission()
        }
        wirelessPermissionsReady = !wirelessEnabled || hasRequiredWirelessPermissions()
        showMissingWirelessPermission()
        if (!menuOpen) {
            advancedAudioChannelMapping =
                advancedAudioChannelMappingSupported &&
                    AirPlayPersistence.loadAdvancedAudioChannelMapping(this)
        }
        val followClusterUsage = DiLink51ClusterLayout.automatic(this) ||
            (AirPlayPersistence.loadClusterSmallWindowMode(this) == CLUSTER_SMALL_WINDOW_AUTO &&
                adbNaviMode == null)
        if (followClusterUsage && clusterMonitor == null) {
            clusterMonitor = DiLink51ClusterMonitor(this, ::onClusterActivityState).also { it.start() }
        } else if (!followClusterUsage) {
            clusterMonitor?.stop()
            clusterMonitor = null
        }
        val followAdbNavi = AirPlayPersistence.loadClusterSmallWindowMode(this) == CLUSTER_SMALL_WINDOW_AUTO
        if (followAdbNavi) {
            com.shilapi.xcertplay.hud.BydNavigationOutputs.setClusterNaviModeListener { mode ->
                mainHandler.post { onAdbNaviMode(mode) }
            }
        } else {
            com.shilapi.xcertplay.hud.BydNavigationOutputs.setClusterNaviModeListener(null)
            adbNaviMode = null
        }
        if (!menuOpen) {
            gestureFingerCount = AirPlayPersistence.loadSettingsGestureFingers(this)
            swipeOpensFullSettings = AirPlayPersistence.loadSwipeOpensFullSettings(this)
            temporarySystemBarsEnabled = AirPlayPersistence.loadTemporarySystemBars(this)
        }
        settingsGestureHint?.text = settingsGestureHintText()
        clusterWindowRefusals = 0
        ensureClusterPresentation()
        AirPlayPersistence.overlaySettingsListener = { runOnUiThread { applyClusterTurnOverlay() } }
        com.shilapi.xcertplay.hud.BydNavigationOutputs.setTurnOverlayListener(clusterTurnOverlayListener)
        mainHandler.removeCallbacks(refreshTurnOverlay)
        mainHandler.post(refreshTurnOverlay)
        var systemBarsChanged = false
        if (!menuOpen) {
            val savedHideTopBar = AirPlayPersistence.loadHideTopBar(this)
            val savedHideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
            val savedHarmanFullscreen = AirPlayPersistence.loadHarmanFullscreen(this)
            systemBarsChanged = hideTopBar != savedHideTopBar ||
                hideBottomBar != savedHideBottomBar ||
                harmanFullscreenEnabled != savedHarmanFullscreen
            hideTopBar = savedHideTopBar
            hideBottomBar = savedHideBottomBar
            harmanFullscreenEnabled = savedHarmanFullscreen
        }
        maybeStartCarPlay()
        applyFullscreenMode()
        if (systemBarsChanged) refreshDisplaySizeAfterLayout()
        if (videoPlayerHeldSize) {
            // The bars the video player hid come back about half a second after DiPlay does; until then the
            // window still has the player's size. Check it once they are back.
            videoPlayerSettling = true
            mainHandler.removeCallbacks(recheckSizeAfterVideoPlayer)
            mainHandler.postDelayed(recheckSizeAfterVideoPlayer, VIDEO_PLAYER_SETTLE_MILLIS)
        }
        videoView?.post {
            val view = videoView ?: return@post
            if (view.width > 0 && view.height > 0) {
                scheduleDisplaySize(view.width, view.height)
            }
        }
    }


    // Experimental: the CarPlay instrument-cluster stream on the BYD cluster projection display.
    private fun effectiveClusterTheme(): DiLink51ClusterLayout.Theme =
        if (DiLink51ClusterLayout.automatic(this)) detectedCluster.theme ?: DiLink51ClusterLayout.theme(this)
        else DiLink51ClusterLayout.theme(this)

    private fun onAdbNaviMode(mode: com.shilapi.xcertplay.hud.BydClusterNaviMode?) {
        val previous = adbNaviMode
        if (mode == previous) return
        adbNaviMode = mode
        appendLog("Cluster map: ADB navi mode=${mode?.label ?: "unknown"}")
        if (AirPlayPersistence.loadClusterSmallWindowMode(this) != CLUSTER_SMALL_WINDOW_AUTO) return
        if (mode == com.shilapi.xcertplay.hud.BydClusterNaviMode.SMALL ||
            mode == com.shilapi.xcertplay.hud.BydClusterNaviMode.FULL) {
            applyClusterTurnOverlay()
            if (CarPlayBackgroundSession.active && requestedSmallWindowForStream != smallWindowActive()) {
                if (menuOpen) recoveryPendingAfterMenu = true
                else reconnectAfterLoss("Cluster small-window navi ${if (smallWindowActive()) "on" else "off"}")
            }
        }
    }

    private fun onClusterActivityState(state: ClusterActivityState.Snapshot) {
        val previous = detectedCluster
        if (state != previous) appendLog("Cluster map: detected theme=${state.theme} mapVisible=${state.mapVisible} smallWindow=${state.smallWindow}")
        detectedCluster = state
        if (!AirPlayPersistence.loadClusterMapEnabled(this)) { dismissClusterPresentation(); return }
        if (state != previous || clusterWindowRefusals == 0 ||
            SystemClock.uptimeMillis() >= clusterWindowRetryAt) ensureClusterPresentation()
        if (AirPlayPersistence.loadClusterSmallWindowMode(this) == CLUSTER_SMALL_WINDOW_AUTO &&
            adbNaviMode == null &&
            (previous.smallWindow != state.smallWindow || previous.mapVisible != state.mapVisible)) {
            // A covered map (360 camera on the turn signal, another cluster page) hides the map
            // activities momentarily; that is not a real full/small switch — do not reconnect.
            if (!state.mapVisible) {
                appendLog("Cluster map: map covered; keeping the stream at smallWindow=$requestedSmallWindowForStream")
            } else {
                appendLog("Cluster map: instrument switched to ${if (state.smallWindow) "small" else "full"} window; stream requested=$requestedSmallWindowForStream")
                if (CarPlayBackgroundSession.active && ClusterActivityState.shouldReconnectSmallWindowStream(
                        previous, state, requestedSmallWindowForStream)) {
                    reconnectAfterLoss("Cluster small-window navi ${if (state.smallWindow) "on" else "off"}")
                }
            }
        }
    }

    private fun clusterOutputReady(): Boolean = activeAirPlaySession?.hasRenderedMainFrame == true &&
        !isDestroyed && !handshakeResetInProgress && !shuttingDown.get()

    private fun ensureClusterPresentation() {
        if (!AirPlayPersistence.loadClusterMapEnabled(this)) {
            clusterLaunchGate.reset()
            dismissClusterPresentation()
            return
        }
        // 仪表流参数已在握手前准备；实际窗口和 ADB 投屏等中控首帧后再启动。
        if (!clusterOutputReady()) {
            clusterLaunchGate.reset()
            mainHandler.removeCallbacks(clusterLaunchTick)
            return
        }
        // Handed back after CarPlay left; the next cluster stream takes the cluster again.
        if (clusterReleasedWhileIdle) return
        if (!playerMode()) clusterSurface?.let { sink?.setSurface(SCREEN_TYPE_ALT, it) }
        if (AdbClusterRouter.enabled(this)) {
            ClusterActivityOutput.bind(this, taskId) { onClusterSurface(it) }
            ClusterActivityOutput.setTurnCameraHostForeground(this, hostAppearanceResumed)
            ClusterActivityOutput.setStreamActive(SCREEN_TYPE_ALT in activeScreenStreamTypes)
            applyClusterTurnOverlay()
            if (ClusterActivityOutput.hasConfirmedRoute() ||
                clusterLaunchGate.request(SystemClock.uptimeMillis(), hasWindowFocus())) launchClusterActivity()
            else scheduleClusterLaunchTick()
            return
        }
        clusterLaunchGate.reset()
        ClusterActivityOutput.stop(this)
        val theme = effectiveClusterTheme()
        if (DiLink51ClusterLayout.supported()) {
            ensureDiLink51ClusterPresentation(theme)
            return
        }
        if (clusterPresentation != null) {
            applyClusterTurnOverlay()
            return
        }
        val display = ClusterMapPresentation.findDisplay(this, theme) ?: run {
            appendLog("Cluster map: no cluster projection display among ${ClusterMapPresentation.describeDisplays(this)}")
            return
        }
        val presentation = ClusterMapPresentation(this, display, theme) { surface -> runOnUiThread { onClusterSurface(surface) } }
        // The system dismisses a presentation when its display goes away; allow a new one on resume.
        presentation.setOnDismissListener {
            if (clusterPresentation === presentation) {
                clusterPresentation = null
                com.shilapi.xcertplay.hud.BydNavigationOutputs.setClusterMapShown(false, mirrored = false)
                updateClusterMapShown()
            }
        }
        try {
            presentation.show()
            presentation.setTurnCameraExperimentActive(hostAppearanceResumed)
            clusterWindowRefusals = 0
            clusterPresentation = presentation
            updateClusterMapShown()
            presentation.setStreamActive(SCREEN_TYPE_ALT in activeScreenStreamTypes)
            applyClusterTurnOverlay()
            Log.i(ClusterMapPresentation.TAG, "cluster presentation shown display=${display.displayId} name=${display.name}")
            // Not "name=": the report drops every line with such a field, so this one never reached it (#301).
            appendLog("Cluster map: presentation shown display=${display.displayId} layer=${display.name}")
        } catch (error: RuntimeException) {
            Log.w(ClusterMapPresentation.TAG, "cluster presentation failed", error)
            onClusterWindowRefused(error)
        }
    }

    /**
     * The cluster monitor reports twice a second, changed or not, and each try builds a whole window and writes a
     * report line (#301). After a refusal its unchanged reports wait 1 s, then twice as long after each further one,
     * up to about four minutes. A resume, a new session, a new display or a changed cluster still tries at once.
     */
    private fun onClusterWindowRefused(error: RuntimeException) {
        clusterWindowRefusals++
        clusterWindowRetryAt = SystemClock.uptimeMillis() + (500L shl clusterWindowRefusals.coerceAtMost(9))
        appendLog("Cluster map: presentation failed ${error.javaClass.simpleName}: ${error.message}")
    }

    // DiLink 4 (#536): launched before this window's first focus, the cluster window kept the system bars on
    // screen, and the tap that brought focus back restarted CarPlay at the larger size.
    private val clusterLaunchGate = ClusterLaunchGate()
    private val clusterLaunchTick = Runnable { onClusterLaunchTick() }

    private fun launchClusterActivity() {
        runCatching { ClusterActivityOutput.ensure(this) }.onFailure {
            appendLog("Cluster activity: launch failed ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun scheduleClusterLaunchTick() {
        mainHandler.removeCallbacks(clusterLaunchTick)
        mainHandler.postDelayed(clusterLaunchTick, ClusterLaunchGate.TICK_MILLIS)
    }

    private fun onClusterLaunchTick() {
        mainHandler.removeCallbacks(clusterLaunchTick)
        if (isDestroyed || !clusterOutputReady() || !AirPlayPersistence.loadClusterMapEnabled(this)) {
            clusterLaunchGate.reset()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (clusterLaunchGate.due(now, hasWindowFocus(), isActivityStarted)) {
            appendLog("Cluster activity: launching after the main window " +
                if (hasWindowFocus()) "took focus" else if (isActivityStarted) "waited for focus" else "left the screen")
            launchClusterActivity()
        } else if (clusterLaunchGate.awaitingFocus) {
            scheduleClusterLaunchTick()
        }
    }

    private fun ensureDiLink51ClusterPresentation(theme: DiLink51ClusterLayout.Theme) {
        val fullMap = theme == DiLink51ClusterLayout.Theme.MAP
        val visible = !DiLink51ClusterLayout.automatic(this) || detectedCluster.mapVisible
        clusterLayers.filterKeys { it != fullMap }.values.forEach { it.setMapVisible(false) }
        var target = clusterLayers[fullMap]
        if (target == null) {
            val display = ClusterMapPresentation.findDisplay(this, theme) ?: return
            lateinit var presentation: ClusterMapPresentation
            presentation = ClusterMapPresentation(this, display, theme) { surface ->
                runOnUiThread {
                    if (clusterPresentation === presentation) onClusterSurface(surface)
                }
            }
            presentation.setOnDismissListener {
                if (clusterLayers[fullMap] === presentation) clusterLayers.remove(fullMap)
                if (clusterPresentation === presentation) clusterPresentation = null
                updateClusterMapShown()
            }
            try {
                presentation.setMapVisible(false)
                clusterPresentation = presentation
                clusterLayers[fullMap] = presentation
                presentation.show()
                presentation.setTurnCameraExperimentActive(hostAppearanceResumed)
                appendLog("Cluster map: retained layer display=${display.displayId} fullMap=$fullMap")
                target = presentation
            } catch (error: RuntimeException) {
                clusterLayers.remove(fullMap)
                clusterPresentation = null
                onClusterWindowRefused(error)
                return
            }
        }
        clusterWindowRefusals = 0
        clusterPresentation = target
        target.outputSurface?.let(::onClusterSurface)
        target.setStreamActive(SCREEN_TYPE_ALT in activeScreenStreamTypes)
        target.setMapVisible(visible)
        updateClusterMapShown()
        applyClusterTurnOverlay()
    }

    /** Small-window positions apply when forced on, or when the cluster reports the small navi. */
    private fun smallWindowActive(): Boolean = when (AirPlayPersistence.loadClusterSmallWindowMode(this)) {
        CLUSTER_SMALL_WINDOW_ON -> true
        CLUSTER_SMALL_WINDOW_AUTO -> when (adbNaviMode) {
            com.shilapi.xcertplay.hud.BydClusterNaviMode.SMALL -> true
            com.shilapi.xcertplay.hud.BydClusterNaviMode.FULL -> false
            else -> detectedCluster.smallWindow
        }
        else -> false
    }

    private fun applyClusterTurnOverlay() {
        val overlay = CarPlayClusterDisplay.usesCustomTurnCard(AirPlayPersistence.loadClusterContent(this))
        // CN: the small-window navi keeps a second card rect, and the card glass has a theme override.
        val smallWindow = smallWindowActive()
        val xPercent = if (smallWindow) AirPlayPersistence.loadClusterSmallWindowCardXPercent(this)
            else AirPlayPersistence.loadClusterTurnCardOverlayXPercent(this)
        val yPercent = if (smallWindow) AirPlayPersistence.loadClusterSmallWindowCardYPercent(this)
            else AirPlayPersistence.loadClusterTurnCardOverlayYPercent(this)
        val sizePercent = if (smallWindow) AirPlayPersistence.loadClusterSmallWindowCardSizePercent(this)
            else AirPlayPersistence.loadClusterTurnCardOverlaySizePercent(this)
        val cardNight = when (AirPlayPersistence.loadClusterTurnCardTheme(this)) {
            1 -> false
            2 -> true
            else -> darkMode
        }
        val smallCardNight = when (AirPlayPersistence.loadClusterSmallWindowCardTheme(this)) {
            1 -> false
            2 -> true
            else -> cardNight
        }
        val effectiveNight = if (smallWindow) smallCardNight else cardNight
        val effectiveOpacity = if (smallWindow) AirPlayPersistence.loadClusterSmallWindowCardOpacityPercent(this)
        else AirPlayPersistence.loadClusterTurnCardOpacityPercent(this)
        ClusterActivityOutput.setTurnCard(if (overlay) clusterTurnGuidance else null,
            xPercent, yPercent, sizePercent, effectiveOpacity, effectiveNight,
            AirPlayPersistence.loadClusterTurnCardShowLanes(this),
            AirPlayPersistence.loadClusterTurnCardShowArrival(this))
        val presentations = (clusterLayers.values + listOfNotNull(clusterPresentation)).distinct()
        for (presentation in presentations) {
            presentation.setTurnCardOverlay(xPercent, yPercent, sizePercent)
            presentation.setTurnCardOpacity(effectiveOpacity)
            presentation.setTurnCardNightMode(effectiveNight)
            presentation.setTurnCardGuidance(if (overlay) clusterTurnGuidance else null)
            presentation.setTurnCardExtras(
                AirPlayPersistence.loadClusterTurnCardShowLanes(this),
                AirPlayPersistence.loadClusterTurnCardShowArrival(this),
            )
        }
    }
    private fun dismissClusterPresentation() {
        ClusterActivityOutput.stop(this)
        val presentations = (clusterLayers.values + listOfNotNull(clusterPresentation)).distinct()
        clusterLayers.clear()
        clusterPresentation = null
        clusterSurface?.let { sink?.clearSurface(SCREEN_TYPE_ALT, it) }
        clusterSurface = null
        presentations.forEach { runCatching { it.dismiss() } }
        com.shilapi.xcertplay.hud.BydNavigationOutputs.setClusterMapShown(false, mirrored = false)
        controller?.setDashboardMapOutputVisible(false)
    }

    private fun onClusterSurface(surface: Surface?) {
        if (clusterSurface === surface) return
        // A direct handoff lets MediaCodec.setOutputSurface preserve its reference frames.
        // Clearing first would destroy the decoder and can leave stream 111 waiting for an IDR.
        if ((!DiLink51ClusterLayout.supported() && !AdbClusterRouter.enabled(this)) || surface == null) {
            clusterSurface?.let { old -> sink?.clearSurface(SCREEN_TYPE_ALT, old) }
        }
        clusterSurface = surface
        // Never fall back to the main surface: two decoders must not draw into one Surface.
        if (surface != null) {
            if (AdbClusterRouter.enabled(this) && ClusterActivityOutput.hasConfirmedRoute() &&
                !adbClusterConfigured && controller != null) {
                ClusterActivityOutput.setStreamActive(false)
                reconnectAfterLoss("DiLink 4 cluster confirmed; requesting its native stream")
            } else if (clusterOutputReady() && !playerMode()) sink?.setSurface(SCREEN_TYPE_ALT, surface)
        }
        updateClusterMapShown()
    }

    private var adbClusterConfigured = false
    // Whether the running session's cluster stream was sized for a physical cluster display.
    private var clusterStreamOnDisplay = false

    // DiLink 3 creates its cluster display only after DiPlay first projects to the cluster, which can
    // finish after the session has already asked for the virtual fallback stream.
    private val clusterDisplayListener = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (isDestroyed || !AirPlayPersistence.loadClusterMapEnabled(this@CarPlayHostActivity)) return
            val display = ClusterMapPresentation.findDisplay(this@CarPlayHostActivity, effectiveClusterTheme())
            if (display?.displayId != displayId) return
            appendLog("Cluster map: display ${display.name} appeared")
            ensureClusterPresentation()
            if (controller != null && !clusterStreamOnDisplay) {
                reconnectAfterLoss("Cluster display appeared; requesting its stream")
            }
        }
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) = Unit
    }

    private fun clusterDisplayConfig(): AirPlayDisplayConfig? {
        adbClusterConfigured = false
        clusterStreamOnDisplay = false
        requestedSmallWindowForStream = null
        if (!AirPlayPersistence.loadClusterMapEnabled(this)) return null
        // A route that found no projection display this run gets the stream a unit without one gets (#1327).
        val adbTargetMissing = AdbClusterRouter.targetMissing && AdbClusterRouter.enabled(this)
        if (adbTargetMissing) appendLog("Cluster activity: the last route probe found no cluster display " +
            "(routeTarget=none; ${AdbClusterRouter.missingProbes} probes over " +
            "${AdbClusterRouter.missingSpanMillis / 1000} s, none found it this run); not requesting the 1920x720 stream")
        // 已选择的 ADB 路由使用固定尺寸，无需启动仪表 Activity 才能准备流参数。
        if (!adbTargetMissing && AdbClusterRouter.enabled(this)) {
            adbClusterConfigured = true
            clusterStreamOnDisplay = true
            return DiLink4ClusterDisplay.streamConfig(AirPlayPersistence.loadClusterContent(this),
                safeAreaRect = AirPlayPersistence.loadClusterSafeAreaRect(this),
                markerXPercent = AirPlayPersistence.loadClusterMarkerXPercent(this),
                markerYPercent = AirPlayPersistence.loadClusterMarkerYPercent(this)).also {
                MapMirrors.streamAspect = it.widthPixels.toDouble() / it.heightPixels
                appendLog("Cluster activity: requesting stream 111 at ${it.widthPixels}x${it.heightPixels}; safeArea=${it.safeArea} drawOutside=${it.safeAreaDrawOutside}; ADB task routing")
            }
        }
        val theme = effectiveClusterTheme()
        if (DiLink51ClusterLayout.supported()) {
            clusterStreamOnDisplay = true
            val (streamWidth, streamHeight) = DiLink51ClusterLayout.streamSize()
            return DiLink51ClusterLayout.streamConfig(streamWidth, streamHeight).also {
                MapMirrors.streamAspect = it.widthPixels.toDouble() / it.heightPixels
                appendLog("Cluster map: fixed ${it.widthPixels}x${it.heightPixels} stream; layout=$theme")
            }
        }
        val display = ClusterMapPresentation.findDisplay(this, theme)
        if (display != null) {
            val size = ClusterMapPresentation.sizeOf(display)
            if (size.x > 0 && size.y > 0) {
                clusterStreamOnDisplay = true
                if (NetaClusterDisplay.supported() && NetaClusterDisplay.matches(display, size.x, size.y)) {
                    return NetaClusterDisplay.streamConfig(
                        AirPlayPersistence.loadClusterContent(this),
                        safeAreaRect = AirPlayPersistence.loadClusterSafeAreaRect(this),
                        markerXPercent = AirPlayPersistence.loadClusterMarkerXPercent(this),
                        markerYPercent = AirPlayPersistence.loadClusterMarkerYPercent(this),
                    ).also {
                        MapMirrors.streamAspect = it.widthPixels.toDouble() / it.heightPixels
                        appendLog("Cluster map: Neta instrument ${size.x}x${size.y}; stream ${it.widthPixels}x${it.heightPixels}; card=${NetaClusterDisplay.CARD_LEFT},${NetaClusterDisplay.CARD_TOP} ${NetaClusterDisplay.CARD_WIDTH}x${NetaClusterDisplay.CARD_HEIGHT}")
                    }
                }
                if (GeelyClusterDisplay.supported() && GeelyClusterDisplay.matches(display, size.x, size.y)) {
                    // Geely's cluster panel is the stream: no scale presets, the safe area carries the readouts.
                    return GeelyClusterDisplay.streamConfig(
                        AirPlayPersistence.loadClusterContent(this),
                        safeAreaRect = AirPlayPersistence.loadClusterSafeAreaRect(this),
                        markerXPercent = AirPlayPersistence.loadClusterMarkerXPercent(this),
                        markerYPercent = AirPlayPersistence.loadClusterMarkerYPercent(this),
                    ).also {
                        MapMirrors.streamAspect = it.widthPixels.toDouble() / it.heightPixels
                        appendLog("Cluster map: Geely instrument ${size.x}x${size.y}; stream ${it.widthPixels}x${it.heightPixels}; safeArea=${it.safeArea}")
                    }
                }
                if (DiLink4ClusterDisplay.matches(display.name, size.x, size.y)) {
                    return DiLink4ClusterDisplay.streamConfig(
                        AirPlayPersistence.loadClusterContent(this),
                        safeAreaRect = AirPlayPersistence.loadClusterSafeAreaRect(this),
                        markerXPercent = AirPlayPersistence.loadClusterMarkerXPercent(this),
                        markerYPercent = AirPlayPersistence.loadClusterMarkerYPercent(this),
                    ).also { MapMirrors.streamAspect = it.widthPixels.toDouble() / it.heightPixels }
                }
                // CN: in small-window navi the marker keeps a second position inside the visible window.
                val smallWindow = smallWindowActive()
                requestedSmallWindowForStream = smallWindow
                val requestedScale = AirPlayPersistence.loadClusterMapScalePercent(this)
                fun streamAt(scale: Int) = CarPlayClusterDisplay.config(
                    size.x,
                    size.y,
                    scale,
                    0,
                    0,
                    AirPlayPersistence.loadClusterContent(this),
                    markerXPercent = if (smallWindow) AirPlayPersistence.loadClusterSmallWindowMarkerXPercent(this)
                    else AirPlayPersistence.loadClusterMarkerXPercent(this),
                    markerYPercent = if (smallWindow) AirPlayPersistence.loadClusterSmallWindowMarkerYPercent(this)
                    else AirPlayPersistence.loadClusterMarkerYPercent(this),
                )
                val requested = streamAt(requestedScale)
                // The smaller-map preset enlarges the encoded canvas beyond this panel. Probe
                // the same selected hardware decoder as the main-screen enlargement guard.
                val effective = if (requestedScale > 100) {
                    val support = largerCanvasSupport(requested)
                    appendLog("Cluster map: ${support.details}")
                    if (support.supported) requested else {
                        val native = streamAt(100)
                        val fallback = if (largerCanvasSupport(native).supported) 100
                            else CarPlayClusterDisplay.STREAM_SCALE_PERCENT
                        AirPlayPersistence.saveClusterMapScalePercent(this, fallback)
                        appendLog("Cluster map: scale $requestedScale% refused (${support.reason}); using $fallback%")
                        streamAt(fallback)
                    }
                } else requested
                return effective.also {
                    MapMirrors.streamAspect = it.widthPixels.toDouble() / it.heightPixels
                    appendLog("Cluster map: requesting ${it.widthPixels}x${it.heightPixels} on ${size.x}x${size.y} smallWindow=$smallWindow safeArea=${it.safeArea} url=${it.initialUrl}")
                }
            }
        }
        // Fallback for head units without physical cluster projection (e.g. DiLink 3.0/3.5 without digital cluster):
        // Provide standard virtual cluster stream (1280x720, 16:9 aspect) for CenterMapOverlay and MapEmbedService.
        MapMirrors.streamAspect = MapMirrors.VIRTUAL_STREAM_ASPECT
        return CarPlayClusterDisplay.config(
            widthPixels = 1280,
            heightPixels = 720,
            scalePercent = 100,
            content = AirPlayPersistence.loadClusterContent(this),
            baseSafeArea = CarPlayClusterDisplay.VIRTUAL_SAFE_AREA_PERCENT,
        ).also {
            appendLog("Cluster map: requesting virtual ${it.widthPixels}x${it.heightPixels} (16:9) stream for launcher/center card")
        }
    }

    // Hardware navigation belongs to the iPhone-rendered CarPlay UI, not Android View focus.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val physicalKey = Triple(event.deviceId, event.keyCode, event.scanCode)
        val downOrUp = event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP
        if (downOrUp && physicalKey in legacySiriPresses) {
            if (event.action == KeyEvent.ACTION_UP) {
                legacySiriPresses.remove(physicalKey)
                requestLegacySiri(event.keyCode)
            }
            return true
        }
        // A release/repeat belongs to its original press even if a call, session or setting changed.
        if (downOrUp && siriKeyPresses.hasConsumedPress(physicalKey)) {
            siriKeyPresses.filter(physicalKey, event.action == KeyEvent.ACTION_DOWN, event.repeatCount == 0) {
                WheelZoomKeys.Action.PASS
            }
            return true
        }
        // Foreground fallback for head units with no accessible wheel-key service. The service
        // owns the same physical key when its input filter is active, so only one route fires.
        // Leave all existing remote/keyboard events completely untouched when the opt-in
        // remap is off. A consumed release still belongs to its original down after toggling.
        val remappedMedia = if (downOrUp &&
            (WheelZoomSettings.mediaPlayPause(this) || mediaKeyPresses.hasConsumedPress(physicalKey))) mediaKeyPresses.filter(
            physicalKey, event.action == KeyEvent.ACTION_DOWN, event.repeatCount == 0,
        ) {
            if (activeAirPlaySession == null || inCall(this) ||
                !WheelZoomSettings.isMediaPlayPauseKey(this, WheelKey.of(event))) {
                WheelZoomKeys.Action.PASS
            } else {
                val sent = controller?.sendMediaButton(CarPlayMediaButton.PLAY_PAUSE) == true
                appendLog("Media: assigned wheel key ${event.keyCode} -> CarPlay play/pause sent=$sent")
                WheelZoomKeys.Action.CONSUME
            }
        } else WheelZoomKeys.Action.PASS
        if (remappedMedia != WheelZoomKeys.Action.PASS) return true
        if (!menuOpen &&
            (AndroidTvInputMode.shouldUseKnobAsPrimaryInput(this) ||
                CarPlayRemoteKeys.fromExternalController(event, AirPlayPersistence.loadExternalController(this))) &&
            CarPlayRemoteKeys.dispatch(event, controller)) {
            if (event.repeatCount == 0) {
                Log.d(
                    TAG,
                    "remote key ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action}",
                )
            }
            return true
        }

        // During a CarPlay call the wheel's call key answers on the iPhone instead of opening BYD's phone app.
        if (CarPlayCallKeys.onKey(this, event.keyCode, event.action == KeyEvent.ACTION_DOWN, controller)) return true

        // The wheel key service, when it runs, takes an assigned Siri key before this window sees it.
        val wheelKey = WheelKey.of(event)
        val assignedKey = WheelZoomSettings.isSiriKey(this, wheelKey)
        val doublePress = WheelZoomSettings.siriDoublePress(this)
        val activeSession = activeAirPlaySession
        val calling = inCall(this)
        pendingDoubleSiri?.let { pending ->
            if (!doublePress || !WheelZoomSettings.isSiriKey(this, pending.assignedKey) ||
                activeSession !== pending.session) {
                pendingDoubleSiri = null
                doubleSiriFirstPressWasInCall = false
                siriKey.reset()
            }
        }
        if (downOrUp && assignedKey && doublePress && activeSession != null) {
            var confirmed = false
            var confirmedPair = false
            var doubleAction: WheelSiriKey.DoublePressAction? = null
            val handledByService = WheelKeyService.observedDoubleSiri(event)
            if (handledByService && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                pendingDoubleSiri = null
                doubleSiriFirstPressWasInCall = false
                siriKey.reset()
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                pendingDoubleSiri?.physicalKey == physicalKey) {
                pendingDoubleSiri = null
            }
            if (!handledByService && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val intervalMillis = WheelZoomSettings.siriDoublePressIntervalMillis(this)
                doubleAction = siriKey.onDoublePress(event.eventTime, intervalMillis.toLong())
                if (doubleAction == WheelSiriKey.DoublePressAction.FIRST) {
                    doubleSiriFirstPressWasInCall = calling
                }
                confirmedPair = doubleAction == WheelSiriKey.DoublePressAction.CONFIRMED
                confirmed = confirmedPair && !doubleSiriFirstPressWasInCall
                if (confirmedPair) doubleSiriFirstPressWasInCall = false
                if (confirmed) {
                    pendingDoubleSiri = PendingAssignedSiriDoublePress(
                        physicalKey,
                        wheelKey,
                        event.keyCode,
                        activeSession,
                        event.eventTime,
                        intervalMillis,
                        WheelZoomSettings.siriTriggerDelayMillis(this),
                    )
                }
            }
            val matchingRelease = pendingDoubleSiri?.takeIf {
                event.action == KeyEvent.ACTION_UP && it.physicalKey == physicalKey
            }
            val release = matchingRelease?.takeIf {
                event.eventTime - it.confirmedAtMillis in 0L..WheelSiriKey.MAX_SECOND_PRESS_MILLIS
            }
            if (matchingRelease != null) pendingDoubleSiri = null
            if (release != null) {
                delayedDoubleSiri = release
                mainHandler.removeCallbacks(requestDelayedAssignedSiri)
                mainHandler.postDelayed(requestDelayedAssignedSiri, release.triggerDelayMillis.toLong())
            }
            return super.dispatchKeyEvent(event)
        }
        val assignedAction = if (downOrUp) siriKeyPresses.filter(
            physicalKey, event.action == KeyEvent.ACTION_DOWN, event.repeatCount == 0,
        ) {
            if (activeAirPlaySession == null || !assignedKey || inCall(this)) {
                return@filter WheelZoomKeys.Action.PASS
            }
            if (siriKey.opens(event.eventTime)) {
                val message = "Siri: assigned key ${event.keyCode} sent=${controller?.requestSiri() == true}"
                Log.i(WheelKeyService.TAG, message)
                appendLog(message)
            }
            WheelZoomKeys.Action.CONSUME
        } else WheelZoomKeys.Action.PASS
        if (assignedAction != WheelZoomKeys.Action.PASS) return true
        if (downOrUp && assignedKey) return super.dispatchKeyEvent(event)

        // Steering-wheel next/previous, claimed by the CarPlay screen itself. BYD gives these keys to
        // whichever window is in front, and this is the only route that reaches CarPlay without the
        // wheel key service — which a head unit with no ADB cannot turn on at all.
        val mediaPress = CarPlayMediaButton.forCarPlayWindow(
            event.keyCode,
            sessionActive = activeAirPlaySession != null,
            inCall = inCall(this),
        )
        if (downOrUp && mediaPress != null) {
            // A media button is a tap, and BYD sends each tap as an instant down/up pair: send once,
            // on the press. The release is swallowed rather than passed on, or BYD's own player would
            // receive an unpaired key.
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val sent = controller?.sendMediaButton(mediaPress) == true
                appendLog("Media: wheel key ${event.keyCode} -> CarPlay $mediaPress sent=$sent")
            }
            return true
        }

        // Keep DiPlay's existing steering-wheel/voice-key Siri handling intact.
        if (!CarPlayMediaButton.opensSiri(event.keyCode)) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) legacySiriPresses.add(physicalKey)
        if (event.action == KeyEvent.ACTION_UP) {
            requestLegacySiri(event.keyCode)
        }
        return true
    }

    private fun requestLegacySiri(keyCode: Int) {
        val sent = controller?.requestSiri() == true
        appendLog("Siri: voice key $keyCode sent=$sent")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            refreshConfiguration(source = ThemeModeDiagnostics.Source.WINDOW_FOCUS)
            applyFullscreenMode()
            onClusterLaunchTick()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("carplay_night_active", darkMode)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        cancelTemporarySystemBars()
        ClusterActivityOutput.setTurnCameraHostForeground(this, false)
        (clusterLayers.values + listOfNotNull(clusterPresentation)).distinct().forEach {
            it.setTurnCameraExperimentActive(false)
        }
        hostAppearanceResumed = false
        updateCallPopupGuard()
        AppAppearanceRuntime.clearHost(this)
        nightModeController.pause()
        super.onPause()
    }

    override fun onStop() {
        fpsCounter?.stop()
        closePicturePanel()
        // The controller, USB/iAP2 link, and VPN attachment intentionally outlive the UI.
        isActivityStarted = false
        logThemeState(ThemeModeDiagnostics.Source.STOP, resources.configuration)
        mainHandler.removeCallbacks(pollConfiguration)
        super.onStop()
        // Off screen there are no system bars to hide, so a launch waiting for focus can go now.
        onClusterLaunchTick()
        if (!isFinishing && !isChangingConfigurations) {
            CenterMapOverlay.scheduleShow()
            LauncherBubble.scheduleShow()
        }
    }

    /** Shows the dashboard map as a card on the centre screen while DiPlay is in the background. */
    private fun showCenterMap() {
        if (isDestroyed || shuttingDown.get() || sink == null || isActivityStarted) return
        if (playerMode() || !AirPlayPersistence.loadCenterMapOverlay(this) || !AirPlayPersistence.loadClusterMapEnabled(this)) return
        if (!AirPlayPersistence.loadCenterMapFollowsDashboard(this)) return
        if (MapMirrors.launcherShowsMap) return // the launcher has the map on its own screen
        // Without the stream the card would stay black; it follows once the stream starts.
        if (SCREEN_TYPE_ALT !in activeScreenStreamTypes) return
        if (!CenterMapOverlay.permitted(this)) {
            appendLog("Centre map: no permission to draw over other apps")
            return
        }
        // Without Usage Access or when auto-hide is disabled, the card shows over any app, as before.
        if (AirPlayPersistence.loadCenterMapAutoHide(this) && HomeScreenMonitor.hasAccess(this)) {
            val monitor = homeMonitor ?: HomeScreenMonitor(this, ::onHomeScreenVisible).also { homeMonitor = it }
            if (!monitor.running) {
                monitor.start() // its first answer shows the card
                return
            }
            if (homeScreenVisible != true) {
                CenterMapOverlay.hide()
                return
            }
        }
        if (CenterMapOverlay.shown) return
        val shown = CenterMapOverlay.show(applicationContext, MapMirrors.streamAspect, ::onCenterMapSurface) {
            OwnScreenStart.start(this, CarPlayScreen.intent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), ::appendLog)
        }
        appendLog("Centre map: card ${if (shown) "shown" else "failed"} streamActive=${SCREEN_TYPE_ALT in activeScreenStreamTypes}")
    }

    private fun onHomeScreenVisible(visible: Boolean) {
        homeScreenVisible = visible
        appendLog("Centre map: home screen ${if (visible) "in front" else "not in front"}")
        if (!AirPlayPersistence.loadCenterMapAutoHide(this)) {
            homeMonitor?.stop()
            if (!isActivityStarted && !CenterMapOverlay.diPlayInFront()) showCenterMap()
        } else if (!visible) CenterMapOverlay.hide()
        else if (!isActivityStarted && !CenterMapOverlay.diPlayInFront()) showCenterMap()
    }

    private fun onCenterMapSurface(surface: Surface?) {
        MapMirrors.set(MapMirrors.CARD, surface)
        appendLog(if (surface != null) "Centre map: mirroring the dashboard stream" else "Centre map: mirror stopped")
    }

    // The dashboard map pause must not stop the stream while a copy of the map is on screen.
    private fun updateClusterMapShown() {
        val outputs = com.shilapi.xcertplay.hud.BydNavigationOutputs
        val signal = outputs.clusterMapSignal(
            presentation = clusterPresentation != null,
            confirmedRoute = ClusterActivityOutput.hasConfirmedRoute(),
            clusterSurface = clusterSurface != null,
            mirrors = MapMirrors.any,
            player = playerMode(),
        )
        outputs.setClusterMapShown(signal.shown, signal.mirrored)
        // Wheel zoom needs a physical map; centre-screen copies must not suppress that eligibility.
        val surface = clusterSurface?.takeIf { it.isValid }
        val presentation = clusterPresentation
        val presented = surface != null && presentation?.isShowing == true && presentation.mapVisible &&
            presentation.outputSurface === surface
        val direct = surface != null && adbClusterConfigured && ClusterActivityOutput.hasConfirmedRoute()
        controller?.setDashboardMapOutputVisible(!playerMode() && (presented || direct))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshConfiguration(newConfig, ThemeModeDiagnostics.Source.CALLBACK)
        applyFullscreenMode()
        stageStatusView?.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        connectionHelpView?.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        scrollLogsToBottom()
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        if (isInMultiWindowMode) cancelTemporarySystemBars()
        applyFullscreenMode()
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun onDestroy() {
        // A forwarded screen set nothing up, and must not clear what the open screen registered.
        if (forwarded) {
            super.onDestroy()
            return
        }
        CarPlayScreen.destroyed(this)
        runCatching { unregisterReceiver(bluetoothOnReceiver) }
        mainHandler.removeCallbacks(hideTemporarySystemBars)
        // Queued icon work still finishes, so a discarded icon edit is not lost.
        iconExecutor.shutdown()
        dropHeldTouch()
        discardLastPicture()
        if (pictureCopyThreadStarted) pictureCopyThread.quitSafely()
        resetSidePanel()
        releaseSidePanelEffects()
        hostAppearanceResumed = false
        updateCallPopupGuard()
        AppAppearanceRuntime.clearHost(this)
        nightModeController.pause()
        pictureBinding?.close()
        pictureBinding = null
        removeVideoSurfaceProbe()
        fallbackVideoView?.holder?.removeCallback(fallbackSurfaceCallback)
        mainHandler.removeCallbacks(refreshTurnOverlay)
        mainHandler.removeCallbacks(clusterLaunchTick)
        mainHandler.removeCallbacks(requestDelayedAssignedSiri)
        doubleSiriFirstPressWasInCall = false
        pendingDoubleSiri = null
        delayedDoubleSiri = null
        AirPlayPersistence.overlaySettingsListener = null
        com.shilapi.xcertplay.hud.BydNavigationOutputs.setTurnOverlayListener(null)
        com.shilapi.xcertplay.hud.BydNavigationOutputs.setClusterNaviModeListener(null)
        clusterMonitor?.stop()
        getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.unregisterDisplayListener(clusterDisplayListener)
        mainHandler.removeCallbacks(hideIdleCenterMap)
        mainHandler.removeCallbacks(releaseIdleCluster)
        homeMonitor?.stop()
        CenterMapOverlay.hide()
        if (CenterMapOverlay.requestShow == (::showCenterMap)) CenterMapOverlay.requestShow = null
        if (MapMirrors.sink === mirrorSink) {
            MapMirrors.sink = null
            MapMirrors.setStreamActive(false)
        }
        if (MapMirrors.onChanged === mirrorsChanged) MapMirrors.onChanged = null
        stopPlayerSettings?.invoke(); stopPlayerSettings = null
        dismissClusterPresentation()
        mainHandler.removeCallbacks(applyDisplaySize)
        mainHandler.removeCallbacks(recheckSizeAfterVideoPlayer)
        videoPlayerSettling = false
        videoPlayerHeldSize = false
        mainHandler.removeCallbacks(expireOldLogLines)
        mainHandler.removeCallbacks(pollConfiguration)
        videoSurfaceOwner.clear()
        currentSurfaceTexture = null
        fallbackVideoView = null
        fallbackVideoBounds = null
        phoneAudioDiagnostics?.let { own ->
            if (com.shilapi.xcertplay.telecom.PhoneAudioRoute.diagnostics === own) {
                com.shilapi.xcertplay.telecom.PhoneAudioRoute.diagnostics = null
            }
        }
        phoneAudioDiagnostics = null
        sessionLog?.append("Activity destroyed")
        sessionLog?.close()
        sessionLog = null
        super.onDestroy()
    }

    private fun buildContentView(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val video = TextureView(this).apply {
            isOpaque = false
            surfaceTextureListener = textureListener
        }
        pictureBinding = CarPlayPicture.Binding(video)
        val gestureLayer = View(this).apply {
            isClickable = true
            setOnTouchListener { view, event -> onHostTouch(view, event) }
        }
        root.addView(video, FrameLayout.LayoutParams(-1, -1))
        // 等待画面位于连接面板与菜单层下方。
        projectionWaiting = ProjectionWaitingView(this, appNight).apply { visibility = View.GONE }
        root.addView(projectionWaiting, FrameLayout.LayoutParams(-1, -1))
        // 只在有效本地快照存在时启用分屏衔接。
        resizeBridge = SplitResizeBridge(this).also { root.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        blackCornerOverlay = CarPlayBlackCornerOverlay(this).also { overlay ->
            overlay.radiusDp = localCornerRadius()
            root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(gestureLayer, FrameLayout.LayoutParams(-1, -1))
        // Measure the preparation content naturally, then fit it inside the safe viewport.
        val viewport = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                getChildAt(0)?.measure(
                    View.MeasureSpec.makeMeasureSpec((measuredWidth - paddingLeft - paddingRight).coerceAtLeast(0), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                )
            }
        }.apply {
            isClickable = true
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_carplay)
            contentDescription = getString(R.string.carplay)
        }
        panel.addView(icon, LinearLayout.LayoutParams(dp(88), dp(88)))
        val title = TextView(this).apply {
            text = getString(R.string.carplay)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        panel.addView(title)
        val stage = TextView(this).apply {
            text = getString(R.string.getting_carplay_ready)
            gravity = Gravity.CENTER
        }
        panel.addView(stage)
        val stageHint = TextView(this).apply {
            gravity = Gravity.CENTER
            text = getString(R.string.connection_stage_diagnostic_hint)
        }
        panel.addView(stageHint)
        val instructions = TextView(this).apply {
            text = connectionInstructions(null)
            gravity = Gravity.CENTER
        }
        panel.addView(instructions)
        val help = TextView(this).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        panel.addView(help)
        val recovery = DiPlayButton(this).apply {
            text = getString(R.string.reset_carplay_wi_fi)
            visibility = View.GONE
            setOnClickListener { showDiPlayHome("wireless-recovery") }
            wifiRecoveryButton = this
        }
        panel.addView(recovery, LinearLayout.LayoutParams(dp(300), dp(64)).apply { bottomMargin = dp(12) })
        val retry = DiPlayButton(this).apply {
            text = getString(R.string.retry_carplay_connection)
            visibility = View.GONE
            setOnClickListener {
                if (shuttingDown.get() || menuOpen || handshakeResetInProgress) return@setOnClickListener
                // A wired start blocked after a disconnect has no session and no owner yet.
                if (controller == null && !CarPlayBackgroundSession.hasSession()) {
                    startupRetryBudget.manualRetry()
                    startupRetryStopped = false
                    reconnectAttempts = 0
                    visibility = View.GONE
                    setConnectionStage(R.string.connecting_to_your_iphone)
                    maybeStartCarPlay()
                    return@setOnClickListener
                }
                if (!CarPlayBackgroundSession.isOwner(this@CarPlayHostActivity)) return@setOnClickListener
                startupRetryBudget.manualRetry()
                startupRetryStopped = false
                reconnectAttempts = 0
                visibility = View.GONE
                restartCarPlay(getString(R.string.connecting_to_your_iphone))
            }
            startupRetryButton = this
        }
        panel.addView(retry, LinearLayout.LayoutParams(dp(300), dp(64)).apply { bottomMargin = dp(12) })
        val back = DiPlayButton(this).apply {
            text = getString(R.string.back_to_diplay)
            setOnClickListener { showDiPlayHome() }
        }
        panel.addView(back, LinearLayout.LayoutParams(dp(300), dp(64)))
        val gestureHint = TextView(this).apply {
            text = settingsGestureHintText()
            gravity = Gravity.CENTER
        }
        panel.addView(gestureHint)
        paintWaitingScreen = {
            val colors = WaitingScreenColors.of(darkMode)
            viewport.setBackgroundColor(colors.background)
            title.setTextColor(colors.text)
            stage.setTextColor(colors.text)
            stageHint.setTextColor(colors.secondary)
            instructions.setTextColor(colors.secondary)
            help.setTextColor(colors.secondary)
            gestureHint.setTextColor(colors.secondary)
            val buttonPalette = DiPlayPalette.of(darkMode)
            back.style(DiPlayButtonKind.PRIMARY, buttonPalette, overlay = false)
            retry.style(DiPlayButtonKind.SECONDARY, buttonPalette, overlay = false)
            recovery.style(DiPlayButtonKind.SECONDARY, buttonPalette, overlay = false)
        }
        paintWaitingScreen()
        viewport.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        root.addView(viewport, FrameLayout.LayoutParams(-1, -1))
        // Above the video and gesture layer, below the menus.
        sidePanelBlur = ImageView(this).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_XY
        }.also { root.addView(it, FrameLayout.LayoutParams(0, 0)) }
        sidePanel = buildSidePanel().also { root.addView(it, FrameLayout.LayoutParams(0, 0)) }
        sidePanelTab = buildSidePanelTab().also { root.addView(it, FrameLayout.LayoutParams(0, 0)) }
        var preparationHeight = -1
        fun updatePreparationLayout() {
            val height = viewport.height - viewport.paddingTop - viewport.paddingBottom
            if (height <= 0) return
            // Interpolate within the short viewport range; keep regular screens at their existing size.
            val fraction = ((height.toFloat() / resources.displayMetrics.density - 240f) / 240f).coerceIn(0f, 1f)
            fun size(short: Float, regular: Float) = short + (regular - short) * fraction
            fun spacing(short: Float, regular: Float) = dp(size(short, regular).toInt())
            val availableWidth = viewport.width - viewport.paddingLeft - viewport.paddingRight - dp(48)
            val buttonWidth = minOf(dp(300), availableWidth.coerceAtLeast(dp(48)))
            for (button in listOf(back, recovery, retry)) {
                if (button.layoutParams.width != buttonWidth) {
                    button.layoutParams = button.layoutParams.apply { width = buttonWidth }
                }
            }
            if (preparationHeight == height) return
            preparationHeight = height
            panel.setPadding(dp(24), spacing(16f, 32f), dp(24), spacing(16f, 32f))
            val iconSize = spacing(54f, 88f)
            icon.layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
            title.textSize = size(26f, 34f)
            title.setPadding(0, spacing(8f, 18f), 0, spacing(6f, 14f))
            stage.textSize = size(19f, 22f)
            stageHint.textSize = size(14f, 16f)
            stageHint.setPadding(0, spacing(5f, 8f), 0, 0)
            instructions.textSize = size(15f, 17f)
            instructions.setPadding(0, spacing(8f, 14f), 0, spacing(12f, 24f))
            help.textSize = size(15f, 17f)
            help.setPadding(0, spacing(8f, 14f), 0, spacing(12f, 24f))
            for (button in listOf(back, recovery, retry)) {
                button.textSize = size(17f, 18f)
                button.layoutParams = button.layoutParams.apply { this.height = spacing(50f, 64f) }
            }
            gestureHint.textSize = size(12.5f, 13f)
            gestureHint.setPadding(0, spacing(10f, 20f), 0, 0)
        }
        fun fitPreparationContent() {
            val availableHeight = viewport.height - viewport.paddingTop - viewport.paddingBottom
            if (panel.height <= 0 || availableHeight <= 0) return
            val landscape = viewport.width - viewport.paddingLeft - viewport.paddingRight > availableHeight
            val scale = if (landscape) minOf(1f, availableHeight.toFloat() / panel.height) else 1f
            panel.scaleX = scale
            panel.scaleY = scale
        }
        panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreparationContent() }
        viewport.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updatePreparationLayout()
            fitPreparationContent()
        }
        ViewCompat.setOnApplyWindowInsetsListener(viewport) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            viewport.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            viewport.post { updatePreparationLayout() }
            insets
        }
        ViewCompat.requestApplyInsets(viewport)
        // Over the picture and the connection panel, under the settings menu.
        fpsCounter = FpsCounterOverlay(this, mainHandler) { sink?.liveVideoCounters() }.also { counter ->
            // CarPlay's picture is never mirrored, so the counter stays top-right in right-to-left locales too.
            root.addView(counter.view, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.RIGHT).apply {
                setMargins(0, dp(12), dp(12), 0)
            })
        }
        settingsMenu = buildSettingsMenu().apply { visibility = View.GONE }
        root.addView(settingsMenu, FrameLayout.LayoutParams(-1, -1))
        safeAreaEditor = buildSafeAreaEditor().apply { visibility = View.GONE }
        root.addView(safeAreaEditor, FrameLayout.LayoutParams(-1, -1))
        videoView = video
        smoothVideo = AirPlayPersistence.loadSmoothVideo(this)
        directVideoOutput = AirPlayPersistence.loadDirectVideoOutput(this)
        observeVideoWindow(video)
        gestureOverlay = gestureLayer
        settingsGestureHint = gestureHint
        stageStatusView = stage
        stageHintView = stageHint
        connectionInstructionsView = instructions
        connectionHelpView = help
        connectionPanel = viewport
        updateDebugOverlays()
        return root
    }

    // DiPlay's side panel: placed over the part of the stream CarPlay leaves black (placeSidePanel), so it
    // follows the video when it is letterboxed; touches elsewhere still reach the gesture layer and CarPlay.
    private fun buildSidePanel(): LinearLayout {
        // The tiles take every touch on them (taps, long presses, the scroll), so the panel's own edge drag
        // (onSidePanelTouch) would never see one. A drag across the edge that faces CarPlay is taken back
        // from them here once it passes the touch slop; a tap, a scroll or a held long press stays with them.
        val panel = object : LinearLayout(this) {
            private var edgeDown: MotionEvent? = null

            override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dropEdgeDown()
                        if (sidePanelScreen != null && nearSidePanelEdge(this, event)) {
                            edgeDown = MotionEvent.obtain(event)
                            showSidePanelGripHint() // a touch on the edge shows its grip, as before the tiles
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val down = edgeDown ?: return false
                        val dx = event.x - down.x
                        val dy = event.y - down.y
                        val moved = maxOf(Math.abs(dx), Math.abs(dy))
                        if (moved <= ViewConfiguration.get(context).scaledTouchSlop) return false
                        edgeDown = null
                        // The first move past the slop decides, as the tiles' scroll does: along the drag axis and
                        // before a long press would lift a tile, it is the edge drag, started where the finger went down.
                        val along = Math.abs(if (sidePanelEdge == Gravity.TOP) dy else dx)
                        val quick = event.eventTime - down.eventTime < ViewConfiguration.getLongPressTimeout()
                        val taken = along >= moved && quick && onSidePanelTouch(this, down)
                        down.recycle()
                        return taken
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dropEdgeDown()
                }
                return false
            }

            private fun dropEdgeDown() {
                edgeDown?.recycle()
                edgeDown = null
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            visibility = View.GONE
            background = sidePanelBackground()
        }
        panel.setOnTouchListener { view, event -> onSidePanelTouch(view, event) }
        return panel
    }

    /**
     * Builds the panel's tiles the first time the panel opens. Every session builds the (hidden) panel view,
     * so composing the tiles there would run Compose for drivers who never use the side panel.
     */
    private fun ensureSidePanelContents() {
        if (sidePanelCompose != null) return
        val panel = sidePanel ?: return
        val model = com.shilapi.xcertplay.panel.SidePanelModel(com.shilapi.xcertplay.panel.SidePanelLayoutStore.load(this))
            .also { it.context = applicationContext }
        sidePanelTilePalette.value = sidePanelPalette()
        val compose = androidx.compose.ui.platform.ComposeView(this).apply {
            setViewViewTreeOwners()
            setContent {
                sidePanelTilePalette.value?.let { com.shilapi.xcertplay.panel.SidePanelPanel(model, it) }
            }
        }
        sidePanelModel = model
        sidePanelCompose = compose
        panel.addView(compose, LinearLayout.LayoutParams(-1, -1))
    }

    // The host is a ComponentActivity, so its lifecycle and SavedStateOwners drive the ComposeView.
    private fun androidx.compose.ui.platform.ComposeView.setViewViewTreeOwners() {
        this.setViewTreeLifecycleOwner(this@CarPlayHostActivity)
        this.setViewTreeViewModelStoreOwner(this@CarPlayHostActivity)
        this.setViewTreeSavedStateRegistryOwner(this@CarPlayHostActivity)
    }

    /** The tile colours, taken from the overlay palette so the panel follows day/night like the rest. */
    private fun sidePanelPalette(): com.shilapi.xcertplay.panel.TilePalette {
        val p = overlayPalette
        fun rgb(value: Int) = androidx.compose.ui.graphics.Color(value)
        // Tiles are frosted glass: a translucent fill the card shows through, edged with a hairline.
        // The day tint is a light neutral so a tile still reads against the white card; night is a raised dark.
        val glass = if (appNight) 0xFF2C2C34.toInt() else 0xFF8A8A8E.toInt()
        val glassEdge = if (appNight) 0x1FFFFFFF else 0x1F000000
        return com.shilapi.xcertplay.panel.TilePalette(
            secondary = rgb(p.overlaySecondaryText),
            primary = rgb(p.overlayPrimaryText),
            accent = rgb(p.overlayAccent),
            warn = rgb(p.overlayDanger),
            good = rgb(p.overlayOnAccent),
            tile = rgb(glass).copy(alpha = if (appNight) 0.62f else 0.22f),
            tileEdit = rgb(if (appNight) glass else 0xFFFFFFFF.toInt()).copy(alpha = 0.96f),
            tileBorder = rgb(glassEdge),
        )
    }

    // A rounded card like CarPlay's, with a grip on the edge that faces CarPlay.
    private fun sidePanelBackground(): Drawable {
        val card = GradientDrawable().apply {
            setColor(SIDE_PANEL_CARD)
            cornerRadius = dp(28).toFloat()
        }
        val across = sidePanelEdge != Gravity.TOP
        val grip = GradientDrawable().apply {
            // The grip sits in the black gap beside CarPlay, so it stays light in either theme.
            setColor(Color.rgb(170, 180, 190))
            cornerRadius = dp(3).toFloat()
            setSize(if (across) dp(6) else dp(72), if (across) dp(72) else dp(6))
        }
        grip.alpha = sidePanelGripAlpha
        sidePanelGrip = grip
        return LayerDrawable(arrayOf(card, grip)).apply {
            // A gap only towards CarPlay, with the grip in it; beside CarPlay the bottom ends level with its dock.
            val bottom = if (across) dp(6) else 0
            when (sidePanelEdge) {
                Gravity.TOP -> setLayerInset(0, 0, dp(10), 0, 0)
                Gravity.END -> setLayerInset(0, 0, 0, dp(10), bottom)
                else -> setLayerInset(0, dp(10), 0, 0, bottom)
            }
            setLayerInset(1, 0, 0, 0, bottom)
            setLayerGravity(1, when (sidePanelEdge) {
                Gravity.TOP -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
                Gravity.END -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
                else -> Gravity.LEFT or Gravity.CENTER_VERTICAL
            })
        }
    }

    /**
     * Drags the panel edge that faces CarPlay: the panel follows the finger, and on release CarPlay moves to the
     * declared share nearest to where the edge was let go (two thirds, half or one third of the screen), or to
     * the whole screen, closing the panel, when it was let go nearer the far side.
     */
    private fun onSidePanelTouch(panel: View, event: MotionEvent): Boolean {
        val screen = sidePanelScreen ?: return false
        val params = panel.layoutParams as? FrameLayout.LayoutParams ?: return false
        val vertical = sidePanelEdge == Gravity.TOP
        val raw = if (vertical) event.rawY else event.rawX
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Only a touch near that edge drags; the rest of the panel keeps its taps.
                if (!nearSidePanelEdge(panel, event)) return false
                showSidePanelGripHint()
                val edge = when (sidePanelEdge) {
                    Gravity.TOP -> params.topMargin.toFloat()
                    Gravity.END -> (params.leftMargin + params.width).toFloat()
                    else -> params.leftMargin.toFloat()
                }
                sidePanelDrag = floatArrayOf(raw, edge)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val drag = sidePanelDrag ?: return false
                // CarPlay keeps at least a quarter of the screen and can take all of it.
                val quarter = sidePanelEdgeAt(screen, 0.25f)
                val whole = sidePanelEdgeAt(screen, 1f)
                val edge = (drag[1] + raw - drag[0]).coerceIn(minOf(quarter, whole), maxOf(quarter, whole))
                startSidePanelBlur()
                panel.alpha = if (sidePanelCarPlayShare(screen, edge) > SIDE_PANEL_CLOSE_SHARE) 0.5f else 1f
                when (sidePanelEdge) {
                    Gravity.TOP -> { params.topMargin = Math.round(edge); params.height = Math.round(screen.bottom - edge) }
                    Gravity.END -> { params.leftMargin = Math.round(screen.left); params.width = Math.round(edge - screen.left) }
                    else -> { params.leftMargin = Math.round(edge); params.width = Math.round(screen.right - edge) }
                }
                panel.layoutParams = params
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val drag = sidePanelDrag ?: return false
                sidePanelDrag = null
                panel.alpha = 1f
                val carPlay = sidePanelCarPlayShare(screen, drag[1] + raw - drag[0])
                if (event.actionMasked == MotionEvent.ACTION_UP && carPlay > SIDE_PANEL_CLOSE_SHARE) {
                    appendLog("Side panel closed by dragging its edge")
                    endSidePanelBlur()
                    showSidePanel(false)
                    if (sidePanelShown) videoView?.let { updateVideoLayout(it.width, it.height) }
                    return true
                }
                val sixths = CarPlayViewAreas.nearestSidePanelSixths(carPlay.toDouble())
                if (event.actionMasked == MotionEvent.ACTION_UP && sixths != SidePanelSettings.sixths(this)) {
                    SidePanelSettings.setSixths(this, sixths)
                    appendLog("Side panel resized: CarPlay $sixths/6 of the screen")
                    endSidePanelBlur()
                    showSidePanel(true)
                } else {
                    endSidePanelBlur()
                    videoView?.let { updateVideoLayout(it.width, it.height) }
                }
                return true
            }
        }
        return false
    }

    // Whether a touch on the panel is close enough to the edge that faces CarPlay to drag that edge.
    private fun nearSidePanelEdge(panel: View, event: MotionEvent): Boolean {
        val distance = when (sidePanelEdge) {
            Gravity.TOP -> event.y
            Gravity.END -> panel.width - event.x
            else -> event.x
        }
        return distance <= dp(56)
    }

    private fun showSidePanelGripHint() {
        if (sidePanelGripAlpha < 255) animateSidePanelGrip(255, 200L)
        mainHandler.removeCallbacks(sidePanelGripFade)
        mainHandler.postDelayed(sidePanelGripFade, SIDE_PANEL_TAB_HINT_MILLIS)
    }

    private fun animateSidePanelGrip(to: Int, millis: Long) {
        sidePanelGripAnimator?.cancel()
        sidePanelGripAnimator = ValueAnimator.ofInt(sidePanelGripAlpha, to).setDuration(millis).apply {
            addUpdateListener {
                sidePanelGripAlpha = it.animatedValue as Int
                sidePanelGrip?.alpha = sidePanelGripAlpha
            }
            start()
        }
    }

    // Where the panel edge is when CarPlay has [share] of the screen, and CarPlay's share with the edge at [edge].
    private fun sidePanelEdgeAt(screen: RectF, share: Float): Float = when (sidePanelEdge) {
        Gravity.TOP -> screen.top + screen.height() * share
        Gravity.END -> screen.right - screen.width() * share
        else -> screen.left + screen.width() * share
    }

    private fun sidePanelCarPlayShare(screen: RectF, edge: Float): Float = when (sidePanelEdge) {
        Gravity.TOP -> (edge - screen.top) / screen.height()
        Gravity.END -> (screen.right - edge) / screen.width()
        else -> (edge - screen.left) / screen.width()
    }

    // The panel's strip of the stream, mapped through the video's layout in the window.
    private fun placeSidePanel(viewWidth: Int, viewHeight: Int) {
        val panel = sidePanel ?: return
        val display = sessionDisplay ?: return
        val strip = display.viewAreas?.let { it.panelRect(it.current) } ?: return
        val content = contentRect(viewWidth, viewHeight)
        val scaleX = content.width / display.width
        val scaleY = content.height / display.height
        val left = Math.round(content.left + strip.originX * scaleX)
        val top = Math.round(content.top + strip.originY * scaleY)
        panel.layoutParams = FrameLayout.LayoutParams(
            Math.round(content.left + (strip.originX + strip.width) * scaleX) - left,
            Math.round(content.top + (strip.originY + strip.height) * scaleY) - top,
            // Stream coordinates are physical pixels, independent of the UI's reading direction.
            Gravity.TOP or Gravity.LEFT,
        ).apply { leftMargin = left; topMargin = top }
        val screen = display.viewAreas?.let { it.layoutArea(it.current) } ?: return
        sidePanelScreen = sidePanelScreenRect(viewWidth, viewHeight)
        sidePanelEdge = when {
            strip.height < screen.height -> Gravity.TOP
            strip.originX > screen.originX -> Gravity.START
            else -> Gravity.END
        }
        panel.background = sidePanelBackground()
    }

    // The whole screen CarPlay lays out by (the panel's strip included), in the window.
    private fun sidePanelScreenRect(viewWidth: Int, viewHeight: Int): RectF? {
        val display = sessionDisplay ?: return null
        val screen = display.viewAreas?.let { it.layoutArea(it.current) } ?: return null
        val content = contentRect(viewWidth, viewHeight)
        val scaleX = content.width / display.width
        val scaleY = content.height / display.height
        return RectF(content.left + screen.originX * scaleX, content.top + screen.originY * scaleY,
            content.left + (screen.originX + screen.width) * scaleX, content.top + (screen.originY + screen.height) * scaleY)
    }

    // A small pill on CarPlay's edge, a little in from the screen edge, whose own back swipe the head unit keeps.
    private fun buildSidePanelTab(): View = View(this).apply {
        visibility = View.GONE
        setOnTouchListener { view, event -> onSidePanelTabTouch(view, event) }
    }

    private fun placeSidePanelTab(viewWidth: Int, viewHeight: Int) {
        val tab = sidePanelTab ?: return
        val from = sidePanelOpenEdge()
        val screen = sidePanelScreenRect(viewWidth, viewHeight)
        if (from == null || screen == null || sidePanelTabDrag != null) {
            if (sidePanelTabDrag == null) tab.visibility = View.GONE
            return
        }
        val across = from != Gravity.BOTTOM
        val reach = dp(64)
        val length = dp(160)
        if (from != sidePanelTabFrom) tab.background = sidePanelTabPill(from).apply { alpha = if (sidePanelTabHint) 255 else 0 }
        sidePanelTabFrom = from
        val areas = sessionDisplay?.viewAreas
        if (areas !== sidePanelTabHintFor) {
            sidePanelTabHintFor = areas
            showSidePanelTabHint()
        }
        val params = FrameLayout.LayoutParams(if (across) reach else length, if (across) length else reach,
            Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = Math.round(when (from) {
                Gravity.BOTTOM -> screen.centerX() - length / 2f
                Gravity.LEFT -> screen.left
                else -> screen.right - reach
            })
            topMargin = Math.round(if (across) screen.centerY() - length / 2f else screen.bottom - reach)
        }
        val old = tab.layoutParams as? FrameLayout.LayoutParams
        if (old == null || old.width != params.width || old.height != params.height ||
            old.leftMargin != params.leftMargin || old.topMargin != params.topMargin) tab.layoutParams = params
        tab.visibility = View.VISIBLE
    }

    private fun showSidePanelTabHint() {
        sidePanelTabHint = true
        sidePanelTab?.background?.let { pill ->
            if (pill.alpha < 255) ObjectAnimator.ofInt(pill, "alpha", pill.alpha, 255).setDuration(200L).start()
        }
        mainHandler.removeCallbacks(sidePanelTabFade)
        mainHandler.postDelayed(sidePanelTabFade, SIDE_PANEL_TAB_HINT_MILLIS)
    }

    private fun sidePanelTabPill(from: Int): Drawable {
        val across = from != Gravity.BOTTOM
        val pill = GradientDrawable().apply {
            setColor(0xDDFFFFFF.toInt())
            setStroke(dp(1), 0x66000000)
            cornerRadius = dp(4).toFloat()
            setSize(if (across) dp(8) else dp(88), if (across) dp(88) else dp(8))
        }
        return LayerDrawable(arrayOf(pill)).apply {
            setLayerGravity(0, when (from) {
                Gravity.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                Gravity.LEFT -> Gravity.LEFT or Gravity.CENTER_VERTICAL
                else -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
            })
            when (from) {
                Gravity.BOTTOM -> setLayerInsetBottom(0, dp(20))
                Gravity.LEFT -> setLayerInsetLeft(0, dp(20))
                else -> setLayerInsetRight(0, dp(20))
            }
        }
    }

    /**
     * The tab follows the finger out as the panel itself; on release CarPlay moves to the declared share nearest to
     * where it was let go, and nothing happens when it was let go nearer the screen edge. A tap shows the pill again.
     */
    private fun onSidePanelTabTouch(tab: View, event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            sidePanelTabToCarPlay = false
            dropHeldSidePanelTabTouch()
        }
        if (sidePanelTabToCarPlay) {
            forwardSidePanelTabTouch(tab, event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                sidePanelTabToCarPlay = false
            }
            return true
        }
        val panel = sidePanel ?: return false
        val vertical = sidePanelOpenEdge() == Gravity.BOTTOM
        val position = if (vertical) tab.y + event.y else tab.x + event.x
        val across = if (vertical) tab.x + event.x else tab.y + event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val from = sidePanelOpenEdge() ?: return false
                val view = videoView ?: return false
                sidePanelScreen = sidePanelScreenRect(view.width, view.height) ?: return false
                sidePanelEdge = when (from) {
                    Gravity.BOTTOM -> Gravity.TOP
                    Gravity.LEFT -> Gravity.END
                    else -> Gravity.START
                }
                // The panel comes out from the left towards the right, otherwise towards smaller x or y.
                sidePanelTabDrag = floatArrayOf(position, 0f, across, if (from == Gravity.LEFT) 1f else -1f)
                holdSidePanelTabTouch(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val drag = sidePanelTabDrag ?: return false
                val screen = sidePanelScreen ?: return false
                if (drag[1] == 0f) {
                    when (sidePanelTabIntent((position - drag[0]) * drag[3], Math.abs(across - drag[2]), dp(8).toFloat())) {
                        SidePanelTabIntent.UNDECIDED -> {
                            holdSidePanelTabTouch(event)
                            return true
                        }
                        SidePanelTabIntent.CARPLAY -> {
                            handSidePanelTabTouchToCarPlay(tab, event)
                            return true
                        }
                        SidePanelTabIntent.OPEN_PANEL -> dropHeldSidePanelTabTouch()
                    }
                }
                drag[1] = 1f
                tab.alpha = 0f
                startSidePanelBlur()
                val quarter = sidePanelEdgeAt(screen, 0.25f)
                val whole = sidePanelEdgeAt(screen, 1f)
                val edge = position.coerceIn(minOf(quarter, whole), maxOf(quarter, whole))
                panel.alpha = if (sidePanelCarPlayShare(screen, edge) > SIDE_PANEL_CLOSE_SHARE) 0.5f else 1f
                panel.layoutParams = (panel.layoutParams as FrameLayout.LayoutParams).apply {
                    gravity = Gravity.TOP or Gravity.LEFT
                    when (sidePanelEdge) {
                        Gravity.TOP -> { leftMargin = Math.round(screen.left); width = Math.round(screen.width()); topMargin = Math.round(edge); height = Math.round(screen.bottom - edge) }
                        Gravity.END -> { leftMargin = Math.round(screen.left); width = Math.round(edge - screen.left); topMargin = Math.round(screen.top); height = Math.round(screen.height()) }
                        else -> { leftMargin = Math.round(edge); width = Math.round(screen.right - edge); topMargin = Math.round(screen.top); height = Math.round(screen.height()) }
                    }
                }
                if (panel.visibility != View.VISIBLE) {
                    panel.background = sidePanelBackground()
                    refreshSidePanel()
                    panel.visibility = View.VISIBLE
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // More fingers never drag the panel (the settings swipe, a pinch): they go to CarPlay.
                if (sidePanelTabDrag?.get(1) == 0f) handSidePanelTabTouchToCarPlay(tab, event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val drag = sidePanelTabDrag ?: return false
                if (drag[1] == 0f) {
                    // Not a drag: a tap goes to CarPlay under the tab and shows the pill again.
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        handSidePanelTabTouchToCarPlay(tab, event)
                        sidePanelTabToCarPlay = false
                        showSidePanelTabHint()
                    } else {
                        dropHeldSidePanelTabTouch()
                        sidePanelTabDrag = null
                    }
                    return true
                }
                sidePanelTabDrag = null
                panel.alpha = 1f
                tab.alpha = 1f
                val screen = sidePanelScreen
                val carPlay = if (screen != null) sidePanelCarPlayShare(screen, position) else null
                if (event.actionMasked == MotionEvent.ACTION_UP && carPlay != null && carPlay <= SIDE_PANEL_CLOSE_SHARE) {
                    SidePanelSettings.setSixths(this, CarPlayViewAreas.nearestSidePanelSixths(carPlay.toDouble()))
                    appendLog("Side panel opened from its tab: CarPlay ${SidePanelSettings.sixths(this)}/6 of the screen")
                    showSidePanel(true)
                }
                endSidePanelBlur()
                if (!sidePanelShown) {
                    panel.visibility = View.GONE
                    // The drag's preview ticked the tiles' reads; an open that did not happen stops them again.
                    sidePanelModel?.closed()
                }
                videoView?.let { updateVideoLayout(it.width, it.height) }
                return true
            }
        }
        return false
    }

    private fun holdSidePanelTabTouch(event: MotionEvent) {
        if (sidePanelTabHeld.isEmpty()) {
            mainHandler.postDelayed(sidePanelTabLongPress, ViewConfiguration.getLongPressTimeout().toLong())
        }
        sidePanelTabHeld += MotionEvent.obtain(event)
    }

    private fun dropHeldSidePanelTabTouch() {
        mainHandler.removeCallbacks(sidePanelTabLongPress)
        sidePanelTabHeld.forEach(MotionEvent::recycle)
        sidePanelTabHeld.clear()
    }

    /** The touch on the tab is not a drag: CarPlay gets what it held back, [event], and the rest of the touch. */
    private fun handSidePanelTabTouchToCarPlay(tab: View, event: MotionEvent? = null) {
        mainHandler.removeCallbacks(sidePanelTabLongPress)
        sidePanelTabHeld.forEach { held ->
            forwardSidePanelTabTouch(tab, held)
            held.recycle()
        }
        sidePanelTabHeld.clear()
        event?.let { forwardSidePanelTabTouch(tab, it) }
        sidePanelTabDrag = null
        sidePanelTabToCarPlay = true
    }

    /** Delivers a tab touch to the CarPlay touch layer under the tab, in that layer's coordinates. */
    private fun forwardSidePanelTabTouch(tab: View, event: MotionEvent) {
        val layer = gestureOverlay ?: return
        val forwarded = MotionEvent.obtain(event)
        forwarded.offsetLocation(tab.x - layer.x, tab.y - layer.y)
        try {
            onHostTouch(layer, forwarded)
        } finally {
            forwarded.recycle()
        }
    }

    /**
     * Blurs CarPlay and the panel's contents while the panel edge moves, as CarPlay blurs apps whose size changes:
     * CarPlay's last picture, copied small and blurred, covers the video until the finger lifts.
     * Android 12 and later only (RenderEffect).
     */
    private fun startSidePanelBlur() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || sidePanelBlurring) return
        val overlay = sidePanelBlur ?: return
        val view = videoView ?: return
        sidePanelBlurring = true
        sidePanelBlurActive = true
        val generation = ++sidePanelBlurGeneration
        mainHandler.removeCallbacks(sidePanelBlurEnd)
        overlay.animate().cancel()
        val radius = dp(24).toFloat()
        val contents = dp(32).toFloat()
        sidePanelCompose?.setRenderEffect(
            RenderEffect.createBlurEffect(contents, contents, Shader.TileMode.DECAL))
        val content = contentRect(view.width, view.height)
        val width = (content.width / 4).toInt().coerceAtLeast(1)
        val height = (content.height / 4).toInt().coerceAtLeast(1)
        val show = { picture: Bitmap ->
            if (generation == sidePanelBlurGeneration && sidePanelBlurActive) {
                overlay.setImageBitmap(picture)
                overlay.layoutParams = FrameLayout.LayoutParams(Math.round(content.width), Math.round(content.height),
                    Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = Math.round(content.left)
                    topMargin = Math.round(content.top)
                }
                overlay.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
                overlay.alpha = 1f
                overlay.visibility = View.VISIBLE
            }
        }
        val surface = fallbackVideoView
        if (surface != null) {
            val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            runCatching {
                PixelCopy.request(surface, picture, { result ->
                    if (result == PixelCopy.SUCCESS) show(picture)
                }, mainHandler)
            }
        } else {
            (view as? TextureView)?.getBitmap(width, height)?.let(show)
        }
    }

    // Lifts the blur when the finger lifts; CarPlay then blurs its own picture while it changes size.
    private fun endSidePanelBlur() {
        if (!sidePanelBlurring) return
        sidePanelBlurring = false
        mainHandler.removeCallbacks(sidePanelBlurEnd)
        mainHandler.post(sidePanelBlurEnd)
    }

    /**
     * Sends the CarPlay view-area move for the panel's show or hide. False when a move was required
     * but the session could not take it yet (worth retrying); true when it was sent, or when there is
     * no view area to move at all.
     */
    private fun sendSidePanelArea(show: Boolean): Boolean {
        val areas = sessionDisplay?.viewAreas ?: return true
        val view = videoView ?: return true
        val split = isMultiWindowActive()
        val portrait = if (split) screenPortrait() else view.height > view.width
        val target = if (show) {
            areas.sidePanel(portrait, SidePanelSettings.sixths(this))
        } else {
            areas.indexFor(view.width, view.height, split, portrait)
        }
        val sent = target != null && controller?.showViewArea(target) == true
        appendLog("Side panel ${if (show) "shown" else "hidden"}: view area $target sent=$sent")
        if (sent && target != null) areas.use(target)
        return target == null || sent
    }

    /**
     * Shows or hides the panel. The CarPlay view-area move is fire-and-forget with a short retry, and
     * the panel's own surface shows regardless: a refused command (the session's token not ready on a
     * first open) must not leave an opened tab with nothing behind it.
     */
    private fun showSidePanel(show: Boolean) {
        val view = videoView ?: return
        if (show && sessionDisplay?.viewAreas == null) {
            appendLog("Side panel ${if (show) "shown" else "hidden"}: no session view areas yet")
            return
        }
        mainHandler.removeCallbacks(sidePanelAreaRetry)
        sidePanelAreaForShow = show
        sidePanelAreaAttempts = 0
        if (!sendSidePanelArea(show)) {
            mainHandler.postDelayed(sidePanelAreaRetry, sidePanelRetryDelay(0))
        }
        sidePanelShown = show
        sidePanel?.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            sidePanelOpenSplit = isMultiWindowActive()
            sidePanelOpenPortrait = if (sidePanelOpenSplit) screenPortrait() else view.height > view.width
        }
        mainHandler.removeCallbacks(sidePanelTick)
        if (show) {
            startSidePanelTyres()
            sidePanelTick.run()
            showSidePanelGripHint()
        } else {
            sidePanelModel?.closed()
            com.shilapi.xcertplay.hud.BydTyreStatus.stop()
        }
        updateVideoLayout(view.width, view.height)
    }

    private fun resetSidePanel() {
        mainHandler.removeCallbacks(sidePanelAreaRetry)
        sidePanelShown = false
        sidePanel?.visibility = View.GONE
        mainHandler.removeCallbacks(sidePanelTick)
        sidePanelModel?.closed()
        com.shilapi.xcertplay.hud.BydTyreStatus.stop()
        videoView?.let { placeSidePanelTab(it.width, it.height) }
    }

    // Tyres through the head unit's adb shell; the reader stops by itself where there is no BYD autoservice.
    private fun startSidePanelTyres() {
        com.shilapi.xcertplay.hud.BydTyreStatus.start(this)
    }

    // Stops the hints and the blur of a host that goes away.
    private fun releaseSidePanelEffects() {
        dropHeldSidePanelTabTouch()
        sidePanelTabToCarPlay = false
        mainHandler.removeCallbacks(sidePanelGripFade)
        mainHandler.removeCallbacks(sidePanelTabFade)
        mainHandler.removeCallbacks(sidePanelBlurEnd)
        sidePanelGripAnimator?.cancel()
        sidePanelBlurring = false
        sidePanelBlurActive = false
        sidePanelBlur?.animate()?.cancel()
        sidePanelBlur?.setImageDrawable(null)
    }

    // The screen edge the side panel would take now (where its tab is), or null when it is shown or unavailable.
    private fun sidePanelOpenEdge(): Int? {
        if (sidePanelShown) return null
        val areas = sessionDisplay?.viewAreas ?: return null
        val view = videoView ?: return null
        val portrait = if (isMultiWindowActive()) screenPortrait() else view.height > view.width
        val index = areas.sidePanel(portrait, SidePanelSettings.sixths(this)) ?: return null
        return when {
            portrait -> Gravity.BOTTOM
            areas.areas[index].originX > 0 -> Gravity.LEFT
            else -> Gravity.RIGHT
        }
    }

    // One panel tick: tell the repository which fields the placed tiles need, and recompose with fresh values.
    // Every way the panel opens (the menu, its tab, a host adopting a session with the panel shown) ticks first.
    private fun refreshSidePanel() {
        ensureSidePanelContents()
        sidePanelModel?.refresh(applicationContext)
    }

    private val overlayPalette: DiPlayPalette get() = DiPlayPalette.of(appNight)
    private val settingsOverlayTheme: SettingsTheme get() = SettingsTheme.overlay(overlayPalette)
    private val MENU_BACKGROUND: Int get() = overlayPalette.overlayBackground
    // The side panel card follows the app theme: black when dark, white (for now) when light.
    private val SIDE_PANEL_CARD: Int get() = if (appNight) Color.BLACK else Color.WHITE
    private val MENU_PRIMARY: Int get() = overlayPalette.overlayPrimaryText
    private val MENU_SECONDARY: Int get() = overlayPalette.overlaySecondaryText
    private val MENU_ACCENT: Int get() = overlayPalette.overlayAccent
    private val MENU_ACCENT_TRACK: Int get() = overlayPalette.overlayAccentTrack
    private val MENU_TRACK_OFF: Int get() = overlayPalette.overlayTrackOff
    private val MENU_BUTTON_TEXT: Int get() = overlayPalette.overlayOnAccent
    private val MENU_DANGER: Int get() = overlayPalette.overlayDanger

    private fun refreshAppAppearance() {
        val nextNight = resolveAppNightNow(darkMode)
        if (nextNight == appNight) return
        appNight = nextNight

        settingsMenu?.let { previous ->
            val parent = previous.parent as? ViewGroup ?: return@let
            val index = parent.indexOfChild(previous)
            val visible = previous.visibility
            val scrollY = overlaySettingsContentScroll?.scrollY ?: 0
            val focusDescription = previous.findFocus()?.contentDescription?.toString()
            parent.removeView(previous)
            val replacement = buildSettingsMenu().apply { visibility = visible }
            settingsMenu = replacement
            parent.addView(replacement, index, FrameLayout.LayoutParams(-1, -1))
            replacement.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(view: View, left: Int, top: Int, right: Int, bottom: Int,
                    oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int) {
                    view.removeOnLayoutChangeListener(this)
                    overlaySettingsContentScroll?.scrollTo(0, scrollY)
                    if (focusDescription != null) {
                        findDescendants(replacement).firstOrNull {
                            it.contentDescription?.toString() == focusDescription
                        }?.requestFocus()
                    }
                }
            })
        }

        safeAreaEditor?.let { overlay ->
            overlay.setBackgroundColor(MENU_BACKGROUND)
            safeAreaEditorView?.applyPalette(overlayPalette)
            (overlay as? ViewGroup)?.let { group ->
                (group.getChildAt(1) as? TextView)?.setTextColor(MENU_PRIMARY)
            }
        }
        repaintSidePanel()
        (picturePanel as? CarPlayPicturePanel)?.applyPalette(overlayPalette)
    }

    // The card and, once composed, the tiles follow the app theme.
    private fun repaintSidePanel() {
        val panel = sidePanel ?: return
        panel.background = sidePanelBackground()
        if (sidePanelCompose != null) sidePanelTilePalette.value = sidePanelPalette()
        sidePanelModel?.refreshTheme()
    }

    private inline fun <reified T : View> findDescendant(root: View): T? =
        findDescendants(root).filterIsInstance<T>().firstOrNull()

    private fun findDescendants(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) yieldAll(findDescendants(root.getChildAt(index)))
        }
    }

    private fun settingsGestureHintText(): String =
        if (gestureFingerCount == 0) getString(R.string.settings_gesture_disabled_hint)
        else getString(R.string.open_diplay_settings_hint, gestureFingerCount)

    private fun settingsGestureButtonText(): String =
        if (gestureFingerCount == 0) getString(R.string.settings_gesture_disabled_action)
        else getString(R.string.settings_gesture_fingers, gestureFingerCount)
    private data class OverlayCategory(val key: String, val title: String, val icon: Int, val subtitle: String)

    private fun buildSettingsMenu(): View {
        val overlay = object : FrameLayout(this) {
            var fitContents: ((Int) -> Unit)? = null

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                getChildAt(0)?.let { panel ->
                    val available = (MeasureSpec.getSize(widthMeasureSpec) - dp(OVERLAY_SIDE_MARGIN_DP * 2))
                        .coerceAtLeast(1)
                    val panelWidth = minOf(available, dp(MAX_SETTINGS_MENU_WIDTH_DP))
                    panel.layoutParams.width = panelWidth
                    val availableHeight = MeasureSpec.getSize(heightMeasureSpec)
                    panel.layoutParams.height = minOf((availableHeight * 94) / 100,
                        (availableHeight - dp(OVERLAY_SIDE_MARGIN_DP * 2)).coerceAtLeast(1))
                    fitContents?.invoke(panelWidth)
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            setBackgroundColor(0xB3000000.toInt())
            isClickable = true
            isSaveFromParentEnabled = false
            layoutDirection = this@CarPlayHostActivity.resources.configuration.layoutDirection
        }
        val panel = FrameLayout(this).apply {
            setBackgroundDrawable(GradientDrawable().apply {
                setColor(MENU_BACKGROUND)
                cornerRadius = dp(OVERLAY_PANEL_RADIUS_DP).toFloat()
                setStroke(dp(1), overlayPalette.overlayFieldStroke)
            })
            clipToOutline = true
            elevation = dp(16).toFloat()
        }
        val topbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(68)
            setPadding(dp(24), dp(10), dp(24), dp(10))
            background = overlayGlassChrome(overlayPalette.overlayTopbar,
                OVERLAY_PANEL_RADIUS_DP, topCornersOnly = true)
        }
        val title = menuText(getString(R.string.carplay_settings), 20f, MENU_PRIMARY, bold = true)
        val fullSettings = overlayChromeButton(getString(R.string.open_full_settings)) {
            leaveSettingsMenu { showDiPlayHome("settings") }
        }
        val statusPill = buildOverlayStatusPill()
        val closeButton = overlayChromeButton(getString(R.string.close)) { cancelSettingsEdits() }.apply {
            contentDescription = getString(R.string.discard_changes_and_exit_settings)
        }

        val categories = listOf(
            OverlayCategory("connection", getString(R.string.connection), R.drawable.ic_dp_connection, getString(R.string.settings_connection_summary)),
            OverlayCategory("navigation", getString(R.string.settings_navigation), R.drawable.ic_dp_navigation, getString(R.string.settings_navigation_summary)),
            OverlayCategory("display", getString(R.string.settings_display), R.drawable.ic_dp_display, getString(R.string.settings_display_summary)),
            OverlayCategory("sound", getString(R.string.audio), R.drawable.ic_dp_audio, getString(R.string.settings_audio_summary)),
            OverlayCategory("vehicle", getString(R.string.settings_vehicle), R.drawable.ic_dp_vehicle, getString(R.string.settings_vehicle_summary)),
            OverlayCategory("more", getString(R.string.settings_more), R.drawable.ic_dp_advanced, getString(R.string.settings_advanced_subtitle)),
        )
        val pages = buildOverlayPages(categories)
        val selectedKey = overlayMenuCategoryKey?.takeIf { key -> pages.containsKey(key) } ?: categories.first().key
        overlayMenuCategoryKey = selectedKey
        pages.forEach { (key, page) -> page.visibility = if (key == selectedKey) View.VISIBLE else View.GONE }
        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(20), dp(28), dp(28))
        }
        pages.values.forEach(mainColumn::addView)
        val mainScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(mainColumn, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        overlaySettingsContentScroll = mainScroll
        fun select(key: String) {
            if (overlayMenuCategoryKey == key) return
            overlayMenuCategoryKey = key
            pages.forEach { (candidate, page) ->
                page.visibility = if (candidate == key) View.VISIBLE else View.GONE
            }
            mainScroll.scrollTo(0, 0)
        }

        revealInSettingsMenu = { view ->
            pages.entries.firstOrNull { (_, page) ->
                generateSequence(view.parent) { it.parent }.any { it === page }
            }?.let { select(it.key) }
        }
        val bodyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(24), dp(10), dp(24), dp(10))
            background = overlayGlassChrome(overlayPalette.overlayFooter,
                OVERLAY_PANEL_RADIUS_DP, bottomCornersOnly = true)
        }
        val saveButton = overlayPrimaryButton("⟳  " + getString(R.string.save_and_reconnect)) { saveSettingsAndReconnect() }
        val saveNotice = menuText(getString(R.string.settings_save_notice), 12f, MENU_SECONDARY).apply {
            gravity = Gravity.CENTER
        }

        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        shell.addView(topbar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        shell.addView(bodyRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        shell.addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(shell, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        ))
        overlay.addView(
            panel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 94) / 100,
                Gravity.CENTER,
            ).apply {
                leftMargin = dp(OVERLAY_SIDE_MARGIN_DP)
                rightMargin = dp(OVERLAY_SIDE_MARGIN_DP)
            },
        )
        var shownWide: Boolean? = null
        var shownStackedHeader: Boolean? = null
        var shownFooterMode: Pair<Boolean, Boolean>? = null
        fun detach(view: View) { (view.parent as? ViewGroup)?.removeView(view) }
        overlay.fitContents = { panelWidth ->
            val fontScale = resources.configuration.fontScale.coerceAtLeast(1f)
            // Measuring an attached button with UNSPECIFIED here can overwrite its measured
            // width before LinearLayout reuses its measure cache on the same pass.
            fun desiredWidth(view: TextView): Int =
                (view.paint.measureText(view.text.toString()) + 0.5f).toInt() +
                    view.paddingLeft + view.paddingRight
            val railNeeded = maxOf(OVERLAY_RAIL_MIN_WIDTH_DP,
                (OVERLAY_RAIL_FONT_MIN_WIDTH_DP * fontScale).roundToInt())
            val wide = panelWidth >= dp(railNeeded)
            if (shownWide != wide) {
                shownWide = wide
                bodyRow.removeAllViews()
                detach(mainScroll)
                if (wide) {
                    val railScroll = ScrollView(this).apply {
                        isFillViewport = true
                        background = overlayGlassChrome(overlayPalette.overlaySidebar)
                        addView(buildOverlayRail(categories, overlayMenuCategoryKey ?: selectedKey, onSelect = ::select))
                    }
                    bodyRow.addView(railScroll, LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.MATCH_PARENT))
                    bodyRow.addView(View(this).apply { setBackgroundColor(overlayPalette.overlayStroke) },
                        LinearLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT))
                    bodyRow.addView(mainScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                } else {
                    val chips = HorizontalScrollView(this).apply {
                        isHorizontalScrollBarEnabled = false
                        background = overlayGlassChrome(overlayPalette.overlaySidebar)
                        addView(buildOverlayRail(categories, overlayMenuCategoryKey ?: selectedKey,
                            horizontal = true, onSelect = ::select))
                    }
                    val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    column.addView(chips, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                    column.addView(mainScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                    bodyRow.addView(column, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT))
                }
            }
            val headerNeeded = desiredWidth(title) + desiredWidth(fullSettings) + desiredWidth(closeButton) +
                (if (statusPill.visibility == View.GONE) 0 else dp(160 + 12)) + dp(24 * 2 + 14)
            val stackHeader = headerNeeded > panelWidth
            if (shownStackedHeader != stackHeader) {
                shownStackedHeader = stackHeader
                topbar.removeAllViews()
                listOf(title, fullSettings, statusPill, closeButton).forEach(::detach)
                topbar.orientation = if (stackHeader) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                if (stackHeader) {
                    topbar.setPadding(dp(16), dp(10), dp(16), dp(10))
                    val titleLine = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    titleLine.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    titleLine.addView(closeButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                    topbar.addView(titleLine, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                    topbar.addView(fullSettings, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(OVERLAY_ACTION_GAP_DP) })
                    if (statusPill.visibility != View.GONE) topbar.addView(statusPill,
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(OVERLAY_ACTION_GAP_DP) })
                } else {
                    topbar.setPadding(dp(24), dp(10), dp(24), dp(10))
                    topbar.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                    topbar.addView(fullSettings, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(14) })
                    topbar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    topbar.addView(statusPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(12) })
                    topbar.addView(closeButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
            val primaryWidth = maxOf(dp(200), desiredWidth(saveButton) + dp(OVERLAY_ACTION_GAP_DP))
            val footerNeeded = primaryWidth + dp(24 * 2) +
                (if (wide) dp(160 + OVERLAY_BLOCK_GAP_DP * 2) else 0)
            val stackFooter = footerNeeded > panelWidth
            if (shownFooterMode != (stackFooter to wide)) {
                shownFooterMode = stackFooter to wide
                footer.removeAllViews()
                listOf(saveButton, saveNotice).forEach(::detach)
                footer.orientation = if (stackFooter) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                if (stackFooter) {
                    footer.setPadding(dp(16), dp(10), dp(16), dp(10))
                    footer.addView(saveButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                } else {
                    footer.setPadding(dp(24), dp(10), dp(24), dp(10))
                    if (wide) footer.addView(saveNotice, LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(OVERLAY_BLOCK_GAP_DP)
                        marginEnd = dp(OVERLAY_BLOCK_GAP_DP)
                    }) else footer.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    footer.addView(saveButton, LinearLayout.LayoutParams(primaryWidth,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
        }
        val initialPanelWidth = minOf(
            (resources.displayMetrics.widthPixels - dp(OVERLAY_SIDE_MARGIN_DP * 2)).coerceAtLeast(1),
            dp(MAX_SETTINGS_MENU_WIDTH_DP),
        )
        settingsMenuShows = settingsMenuState()
        settingsMenuBuiltIn = settingsMenuSurroundings()
        overlay.fitContents?.invoke(initialPanelWidth)
        updateHotspotStatusBlock()
        updateResolutionMenu()
        return overlay
    }

    /** A restrained glass-like chrome layer; content cards below remain opaque for legibility. */
    private fun overlayGlassChrome(base: Int, radiusDp: Int = 0,
        topCornersOnly: Boolean = false, bottomCornersOnly: Boolean = false): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(
            ColorUtils.blendARGB(base, Color.WHITE, if (appNight) 0.11f else 0.58f),
            base,
        )).apply {
            val radius = dp(radiusDp).toFloat()
            val top = if (bottomCornersOnly) 0f else radius
            val bottom = if (topCornersOnly) 0f else radius
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
            setStroke(dp(1), ColorUtils.blendARGB(overlayPalette.overlayFieldStroke,
                Color.WHITE, if (appNight) 0.22f else 0.38f))
        }

    private fun buildOverlayStatusPill(): View {
        val smallWindow = AirPlayPersistence.loadClusterMapEnabled(this) &&
            AirPlayPersistence.loadClusterSmallWindowMode(this) != 0
        val text = when {
            smallWindow -> {
                val mode = AirPlayPersistence.loadClusterSmallWindowMode(this)
                when {
                    mode == CLUSTER_SMALL_WINDOW_ON -> getString(R.string.settings_cluster_menu_small_state_small)
                    smallWindowActive() -> getString(R.string.settings_cluster_menu_small_state_small)
                    adbNaviMode == com.shilapi.xcertplay.hud.BydClusterNaviMode.FULL ||
                        detectedCluster.mapVisible -> getString(R.string.settings_cluster_menu_small_state_full)
                    else -> getString(R.string.settings_cluster_menu_small_state_unknown)
                }
            }
            CarPlayBackgroundSession.active -> getString(R.string.carplay_connected)
            else -> null
        }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(10), dp(15), dp(10))
            background = overlayGlassChrome(overlayPalette.overlayField, OVERLAY_GLASS_PILL_RADIUS_DP)
        }
        if (text == null) {
            pill.visibility = View.GONE
            return pill
        }
        pill.addView(View(this).apply {
            background = GradientDrawable().apply {
                setColor(if (CarPlayBackgroundSession.active) Color.rgb(37, 213, 171) else overlayPalette.overlayTrackOff)
                shape = GradientDrawable.OVAL
            }
        }, LinearLayout.LayoutParams(dp(8), dp(8)))
        pill.addView(
            menuText(text, 13f, MENU_SECONDARY),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) },
        )
        return pill
    }

    private fun overlayChromeButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            setTextColor(MENU_PRIMARY)
            setPadding(dp(18), dp(11), dp(18), dp(11))
            minWidth = 0
            minHeight = dp(OVERLAY_ACTION_HEIGHT_DP)
            stateListAnimator = null
            background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(overlayPalette.overlayAccentTrack),
                overlayGlassChrome(overlayPalette.overlayField, OVERLAY_GLASS_PILL_RADIUS_DP),
                null,
            )
            setOnClickListener { onClick() }
        }

    private fun overlayPrimaryButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 16f
            setTextColor(MENU_BUTTON_TEXT)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(23), dp(12), dp(23), dp(12))
            minWidth = 0
            minHeight = dp(OVERLAY_ACTION_HEIGHT_DP)
            stateListAnimator = null
            background = GradientDrawable().apply {
                setColor(MENU_ACCENT)
                setStroke(dp(1), ColorUtils.blendARGB(MENU_ACCENT, Color.WHITE, 0.32f))
                cornerRadius = dp(OVERLAY_GLASS_PILL_RADIUS_DP).toFloat()
            }
            setOnClickListener { onClick() }
        }

    private fun overlayDestructiveButton(label: String, onClick: () -> Unit): Button =
        overlayChromeButton(label, onClick).apply {
            setTextColor(MENU_DANGER)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            val surface = ColorUtils.blendARGB(overlayPalette.overlayField, MENU_DANGER,
                if (appNight) 0.16f else 0.10f)
            background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(MENU_DANGER, 0x2e)),
                overlayGlassChrome(surface, OVERLAY_GLASS_PILL_RADIUS_DP).apply {
                    setStroke(dp(1), ColorUtils.blendARGB(surface, MENU_DANGER, 0.44f))
                },
                null,
            )
        }

    private fun buildOverlayRail(
        categories: List<OverlayCategory>,
        selected: String,
        horizontal: Boolean = false,
        onSelect: (String) -> Unit,
    ): LinearLayout {
        class RailRow(val key: String, val row: LinearLayout, val icon: ImageView, val label: TextView)

        val rail = LinearLayout(this).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val rows = mutableListOf<RailRow>()
        fun paintRow(entry: RailRow, active: Boolean) {
            entry.row.background = if (active) GradientDrawable().apply {
                orientation = GradientDrawable.Orientation.TL_BR
                colors = intArrayOf(
                    ColorUtils.blendARGB(overlayPalette.overlayAccent, Color.WHITE, 0.12f),
                    ColorUtils.blendARGB(overlayPalette.overlayAccentTrack,
                        overlayPalette.overlayAccent, 0.58f),
                )
                setStroke(dp(1), ColorUtils.blendARGB(overlayPalette.overlayAccent,
                    Color.WHITE, 0.28f))
                cornerRadius = dp(OVERLAY_RAIL_PILL_RADIUS_DP).toFloat()
            } else GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(OVERLAY_RAIL_PILL_RADIUS_DP).toFloat()
            }
            entry.icon.imageTintList = ColorStateList.valueOf(
                if (active) Color.WHITE else overlayPalette.overlaySecondaryText,
            )
            entry.label.setTextColor(if (active) Color.WHITE else overlayPalette.overlaySecondaryText)
        }
        categories.forEach { category ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                contentDescription = category.title
                setPadding(dp(15), dp(13), dp(15), dp(13))
                minimumHeight = if (horizontal) dp(46) else dp(52)
            }
            val icon = ImageView(this).apply { setImageResource(category.icon) }
            val label = menuText(category.title, 16f, MENU_PRIMARY, bold = true)
            row.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) })
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val entry = RailRow(category.key, row, icon, label)
            rows += entry
            paintRow(entry, category.key == selected)
            row.setOnClickListener {
                onSelect(category.key)
                rows.forEach { other -> paintRow(other, other.key == category.key) }
            }
            rail.addView(
                row,
                if (horizontal) {
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }
                } else {
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
                },
            )
        }
        return rail
    }

    private fun overlayPageHero(category: OverlayCategory): View {
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(20))
        }
        hero.addView(FrameLayout(this).apply {
            background = GradientDrawable().apply {
                orientation = GradientDrawable.Orientation.TL_BR
                colors = intArrayOf(overlayPalette.overlayAccent, overlayPalette.overlayAccentTrack)
                setStroke(1, overlayPalette.overlayFieldStroke)
                cornerRadius = dp(16).toFloat()
            }
            addView(ImageView(this@CarPlayHostActivity).apply {
                setImageResource(category.icon)
                imageTintList = ColorStateList.valueOf(Color.WHITE)
            }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(58), dp(58)))
        val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textColumn.addView(menuText(category.title, 26f, MENU_PRIMARY, bold = true))
        textColumn.addView(menuText(category.subtitle, 13f, MENU_SECONDARY).apply { setPadding(0, dp(4), 0, 0) })
        hero.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16) })
        return hero
    }

    private fun overlayCard(title: String?, subtitle: String?, rows: List<View>): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(14))
            background = GradientDrawable().apply {
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(overlayPalette.overlaySurfaceTop, overlayPalette.overlaySurfaceBottom)
                setStroke(1, overlayPalette.overlayStroke)
                cornerRadius = dp(OVERLAY_CARD_RADIUS_DP).toFloat()
            }
        }
        if (title != null) {
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(View(this).apply {
                background = GradientDrawable().apply { setColor(MENU_ACCENT); cornerRadius = dp(2).toFloat() }
            }, LinearLayout.LayoutParams(dp(4), dp(16)).apply { marginEnd = dp(10) })
            head.addView(menuText(title, 17f, MENU_PRIMARY, bold = true))
            card.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (subtitle != null) {
                card.addView(
                    menuText(subtitle, 12f, MENU_SECONDARY).apply { setPadding(dp(14), dp(4), 0, dp(8)) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
        }
        rows.forEachIndexed { index, row ->
            if (index > 0) {
                card.addView(
                    View(this).apply { setBackgroundColor(overlayPalette.overlayHairline) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1),
                )
            }
            card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return card
    }

    /**
     * A setting row: label (and optional hint) with its control. Inline keeps the control beside the
     * label; stacked drops it to its own full-width line, which wide controls like a 5-way segment
     * picker need on the card's remaining width.
     */
    private fun overlayRowContainer(
        name: String,
        hint: String? = null,
        control: View? = null,
        stacked: Boolean = true,
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(12), 0, dp(12))
        val detail = LinearLayout(this@CarPlayHostActivity).apply { orientation = LinearLayout.VERTICAL }
        detail.addView(menuText(name, 15f, MENU_PRIMARY, bold = true))
        hint?.let {
            detail.addView(menuText(it, 12f, MENU_SECONDARY).apply { setPadding(0, dp(4), 0, 0) })
        }
        if (stacked) {
            addView(detail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            control?.let {
                addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            }
        } else {
            val line = LinearLayout(this@CarPlayHostActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(40)
            }
            line.addView(detail, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(14) })
            control?.let {
                line.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun overlayDeck(cards: List<View>): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            cards.forEach { card ->
                addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(OVERLAY_BLOCK_GAP_DP) })
            }
        }
    private fun <T> overlaySegmentPills(
        options: List<Pair<T, String>>,
        selected: T,
        vertical: Boolean = false,
        onPick: (T) -> Unit,
    ): RadioGroup {
        val group = object : RadioGroup(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (!vertical && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                    val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                    var needed = paddingLeft + paddingRight
                    for (index in 0 until childCount) {
                        val pill = getChildAt(index)
                        pill.measure(unspecified, unspecified)
                        val margins = pill.layoutParams as? ViewGroup.MarginLayoutParams
                        needed += pill.measuredWidth + (margins?.leftMargin ?: 0) + (margins?.rightMargin ?: 0)
                    }
                    orientation = if (needed > MeasureSpec.getSize(widthMeasureSpec)) VERTICAL else HORIZONTAL
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            orientation = if (vertical) RadioGroup.VERTICAL else RadioGroup.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                setColor(overlayPalette.overlayField)
                setStroke(1, overlayPalette.overlayFieldStroke)
                cornerRadius = dp(OVERLAY_SEGMENT_RADIUS_DP).toFloat()
            }
        }
        var selectedId = View.NO_ID
        options.forEach { (value, label) ->
            val pill = RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 14f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setButtonDrawable(null)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(10), dp(14), dp(10))
                minWidth = dp(68)
                minHeight = dp(38)
                setTextColor(ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(MENU_BUTTON_TEXT, overlayPalette.overlaySecondaryText),
                ))
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_checked), GradientDrawable().apply {
                        orientation = GradientDrawable.Orientation.TOP_BOTTOM
                        colors = intArrayOf(
                            ColorUtils.blendARGB(MENU_ACCENT, Color.WHITE, 0.13f), MENU_ACCENT)
                        setStroke(dp(1), ColorUtils.blendARGB(MENU_ACCENT, Color.WHITE, 0.28f))
                        cornerRadius = dp(OVERLAY_SEGMENT_ITEM_RADIUS_DP).toFloat()
                    })
                    addState(intArrayOf(), android.graphics.drawable.RippleDrawable(
                        ColorStateList.valueOf(overlayPalette.overlayAccentTrack),
                        GradientDrawable().apply {
                            setColor(Color.TRANSPARENT)
                            cornerRadius = dp(OVERLAY_SEGMENT_ITEM_RADIUS_DP).toFloat()
                        },
                        null,
                    ))
                }
                tag = value
            }
            if (value == selected) selectedId = pill.id
            group.addView(pill, RadioGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(3)
                bottomMargin = if (vertical) dp(3) else 0
            })
        }
        if (selectedId != View.NO_ID) group.check(selectedId)
        group.setOnCheckedChangeListener { checkedGroup, checkedId ->
            val index = checkedGroup.indexOfChild(checkedGroup.findViewById<View>(checkedId))
            if (index in options.indices) onPick(options[index].first)
        }
        return group
    }

    private fun overlaySliderRowContainer(
        name: String,
        values: List<Int>,
        selectedValue: Int,
        label: (Int) -> String,
        onValue: (Int) -> Unit,
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(12), 0, dp(12))
        val head = LinearLayout(this@CarPlayHostActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(menuText(name, 15f, MENU_PRIMARY, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueView = menuText(label(selectedValue), 15f, MENU_ACCENT, bold = true)
        head.addView(valueView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(SeekBar(this@CarPlayHostActivity).apply {
            max = (values.size - 1).coerceAtLeast(0)
            progress = values.indexOf(selectedValue).coerceAtLeast(0)
            progressTintList = ColorStateList.valueOf(MENU_ACCENT)
            thumbTintList = ColorStateList.valueOf(MENU_ACCENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val next = values.getOrNull(progress) ?: return
                    valueView.text = label(next)
                    if (fromUser) onValue(next)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
    }

    private fun buildOverlayPages(categories: List<OverlayCategory>): LinkedHashMap<String, LinearLayout> {
        val pages = LinkedHashMap<String, LinearLayout>()
        for (category in categories) {
            val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            page.addView(overlayPageHero(category))
            val cards = when (category.key) {
                "connection" -> buildConnectionCards()
                "navigation" -> buildNavigationCards()
                "display" -> buildDisplayCards()
                "sound" -> buildSoundCards()
                "vehicle" -> buildVehicleCards()
                else -> buildMoreCards()
            }
            page.addView(overlayDeck(cards))
            if (category.key == "more") {
                // Exiting ends CarPlay. Keep it at the end of the scrollable More page, away
                // from the fixed Save action that a driver may reach for while scrolling.
                page.addView(overlayDestructiveButton(getString(R.string.exit_application)) {
                    exitApplication()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(OVERLAY_BLOCK_GAP_DP) })
            }
            pages[category.key] = page
        }
        return pages
    }

    private fun buildConnectionCards(): List<View> {
        val wirelessRow = settingsSwitchRow(
            label = getString(R.string.wireless_carplay_2),
            checked = wirelessEnabled,
            description = getString(R.string.wireless_carplay_transport),
            contentDescription = getString(R.string.wireless_carplay_transport),
        ) { checked ->
            if (wirelessEnabled == checked) return@settingsSwitchRow
            wirelessEnabled = checked
            hotspotStatus = HotspotStatus(state = if (wirelessEnabled) getString(R.string.hotspot_state_stopped) else getString(R.string.hotspot_state_off))
            updateHotspotStatusBlock()
            appendLog("Wireless CarPlay ${if (checked) "enabled" else "disabled"}; applies when settings close")
            requestStartupPrerequisites()
        }
        val statusBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(overlayPalette.overlayField)
                setStroke(1, overlayPalette.overlayStroke)
                cornerRadius = dp(10).toFloat()
            }
        }
        statusBox.addView(View(this).apply {
            background = GradientDrawable().apply {
                setColor(if (wirelessEnabled) Color.rgb(37, 213, 171) else overlayPalette.overlayTrackOff)
                shape = GradientDrawable.OVAL
            }
        }, LinearLayout.LayoutParams(dp(8), dp(8)))
        statusBox.addView(
            menuText("", 13f, MENU_SECONDARY).also { hotspotStatusView = it },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) },
        )
        val autoRows = listOf(
            settingsSwitchRow(
                label = getString(R.string.auto_start_on_boot),
                checked = autoStartOnBoot,
                description = getString(R.string.start_carplay_automatically_after_device_boot),
            ) { checked ->
                autoStartOnBoot = checked
                appendLog("Boot auto-start ${if (checked) "enabled" else "disabled"}")
            },
            settingsSwitchRow(
                label = getString(R.string.connect_when_diplay_opens),
                checked = overlayConnectOnOpen,
                description = getString(R.string.default_connection_description),
            ) { checked -> overlayConnectOnOpen = checked },
            settingsSwitchRow(
                label = getString(R.string.connect_when_iphone_bluetooth_connects),
                checked = overlayConnectOnBluetooth,
                description = getString(R.string.connect_when_iphone_bluetooth_connects_description),
            ) { checked -> overlayConnectOnBluetooth = checked },
        )
        return listOf(
            overlayCard(getString(R.string.wireless_carplay_2), null, listOf(wirelessRow, buildHotspotModeSection(), statusBox)),
            overlayCard(getString(R.string.automatic_connection), null, autoRows),
            overlayCard(null, null, listOf(buildMfiTargetSection())),
        )
    }

    private fun buildNavigationCards(): List<View> {
        val clusterRow = overlayRowContainer(
            getString(R.string.settings_cluster_menu_small_title),
            null,
            overlaySegmentPills(
                listOf(
                    0 to getString(R.string.cluster_small_window_off),
                    1 to getString(R.string.cluster_small_window_on),
                    2 to getString(R.string.cluster_small_window_auto),
                ),
                overlaySmallWindowMode,
            ) { value -> overlaySmallWindowMode = value },
            stacked = true,
        )
        val accessWarning = if (AirPlayPersistence.loadClusterMapEnabled(this) &&
            AirPlayPersistence.loadClusterSmallWindowMode(this) == CLUSTER_SMALL_WINDOW_AUTO &&
            adbNaviMode == null && !DiLink51ClusterMonitor.hasAccess(this)) {
            menuText(getString(R.string.cluster_small_window_access_missing), 12f, MENU_DANGER).apply { setPadding(0, dp(6), 0, dp(6)) }
        } else null
        val locationRow = SettingsWidgets.createSwitchRow(
            context = this,
            label = getString(R.string.report_location_to_iphone),
            description = getString(R.string.sends_precise_android_location_as_carplay_gps_data_when_th),
            checked = locationReportingEnabled,
            theme = settingsOverlayTheme,
            contentDescription = getString(R.string.report_android_location_to_the_iphone),
            labelSizeSp = 15f,
            onChanged = { checked -> onLocationReportingChanged(checked) },
        ).also { locationReportingSwitch = it.switch }.rowView
        val infoRows = listOf(
            locationRow,
            settingsSwitchRow(
                label = getString(R.string.turn_card_show_arrival),
                checked = overlayShowArrival,
                description = getString(R.string.turn_card_show_arrival_description),
            ) { checked ->
                overlayShowArrival = checked
                applyClusterTurnOverlay()
            },
        )
        val mapRow = settingsSwitchRow(
            label = getString(R.string.dashboard_map_only_in_small_and_full_navi),
            checked = overlayClusterMapOnlyNavi,
            description = getString(R.string.dashboard_map_only_in_small_and_full_navi_description),
        ) { checked -> overlayClusterMapOnlyNavi = checked }
        return listOf(
            overlayCard(getString(R.string.settings_navigation), null, listOfNotNull(clusterRow, accessWarning, mapRow)),
            overlayCard(null, null, infoRows),
        )
    }

    private fun buildDisplayCards(): List<View> {
        val nightModes = CarPlayNightMode.entries
        val nightRow = overlayRowContainer(
            getString(R.string.carplay_night_mode),
            null,
            overlaySegmentPills(
                nightModes.map { mode ->
                    mode to getString(
                        when (mode) {
                            CarPlayNightMode.SYSTEM -> R.string.carplay_night_system
                            CarPlayNightMode.AMBIENT -> R.string.carplay_night_ambient
                            CarPlayNightMode.DAY -> R.string.carplay_night_day
                            CarPlayNightMode.NIGHT -> R.string.carplay_night_night
                            CarPlayNightMode.SCHEDULE -> R.string.carplay_night_schedule
                        },
                    )
                },
                carPlayNightMode,
            ) { mode ->
                carPlayNightMode = mode
                nightModeController.configure(
                    carPlayNightMode,
                    nightModeOrNull(resources.configuration.uiMode) ?: false,
                    ambientLightThreshold,
                    ambientDelaySeconds,
                    nightSchedule,
                )
                refreshAppAppearance()
                paintWaitingScreen()
            },
            stacked = true,
        )
        val bydCallPopupRow = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && CarHotspotSetup.isBydHeadUnit(this)) {
            settingsSwitchRow(
                label = getString(R.string.settings_hide_byd_call_popup),
                checked = hideBydCallPopup,
                description = getString(R.string.settings_hide_byd_call_popup_description),
            ) { hideBydCallPopup = it }
        } else null

        val resolutionControl = DisplaySettingsSection.createResolutionSlider(
            context = this,
            initialPercent = displayScalePercent,
            theme = settingsOverlayTheme,
        ) { percent ->
            displayScalePercent = percent
            displayScaleTenths = CarPlayDisplayScale.sanitize((percent + 5) / 10)
            updateResolutionMenu()
        }
        resolutionValueView = resolutionControl.valueTextView
        val fpsRow = overlaySliderRowContainer(
            getString(R.string.frame_rate),
            (AirPlayDisplaySettings.MIN_FPS..AirPlayDisplaySettings.MAX_FPS step AirPlayDisplaySettings.FPS_STEP).toList(),
            fps,
            label = { "$it fps" },
        ) { value ->
                fps = value
                updateResolutionMenu()
            }
        val dockSection = buildDockSection()
        val pictureRow = overlayRowContainer(
            getString(R.string.picture_adjustments),
            null,
            overlayChromeButton(getString(R.string.picture_adjustments) + " ›") {
                cancelSettingsEdits()
                openPicturePanel()
            },
        )
        val preview = menuText("", 12f, MENU_SECONDARY)
        resolutionPreviewView = preview
        val sidePanelRow = settingsSwitchRow(
            label = getString(R.string.side_panel_show),
            checked = sidePanelShown,
            description = getString(R.string.side_panel_settings_hint),
            enabled = sessionDisplay?.viewAreas?.sidePanel() != null,
        ) { checked -> showSidePanel(checked) }
        return listOf(
            overlayCard(getString(R.string.settings_display), null, listOf(
                nightRow,
                resolutionControl.container,
                fpsRow,
                dockSection,
            )),
            overlayCard(null, null, listOfNotNull(bydCallPopupRow) + listOf(
                buildFullscreenSection(),
                sidePanelRow,
                buildSafeAreaSection(),
                pictureRow,
                preview,
            )),
        )
    }

    private fun buildSoundCards(): List<View> {
        val mediaRow = overlaySliderRowContainer(
            getString(R.string.contrib_audio_home_media_channel_label),
            AirPlayPersistence.AUDIO_CHANNELS.toList(),
            overlayMediaChannel,
            label = { "$it" },
        ) { value -> overlayMediaChannel = value }
        val navRow = overlaySliderRowContainer(
            getString(R.string.contrib_audio_home_nav_channel_label),
            AirPlayPersistence.AUDIO_CHANNELS.toList(),
            overlayNavigationChannel,
            label = { "$it" },
        ) { value -> overlayNavigationChannel = value }
        val bufferRow = overlayRowContainer(
            getString(R.string.settings_music_buffer_wireless),
            null,
            overlaySegmentPills(
                com.shilapi.xcertplay.media.MediaAudioBuffer.presets.map { millis ->
                    millis to getString(
                        when (millis) {
                            500 -> R.string.s_300_ms_default
                            1000 -> R.string.s_1000_ms_most_stable
                            else -> R.string.s_300_ms_default
                        },
                    )
                },
                overlayMediaBufferMillis,
            ) { value -> overlayMediaBufferMillis = value },
            stacked = true,
        )
        val playRows = listOf(
            settingsSwitchRow(
                label = getString(R.string.bt_suspend_during_carplay),
                checked = overlayBtSuspend,
                description = getString(R.string.bt_suspend_during_carplay_description),
            ) { checked -> overlayBtSuspend = checked },
            settingsSwitchRow(
                label = getString(R.string.smooth_video),
                checked = overlaySmoothVideo,
                description = getString(R.string.smooth_video_description),
            ) { checked ->
                overlaySmoothVideo = checked
                appendLog("Smooth video ${if (checked) "enabled" else "disabled"}; applies when settings close")
            },
        )
        val advanced = if (advancedAudioChannelMappingSupported) {
            settingsSwitchRow(
                label = getString(R.string.advanced_audio_channel_mapping),
                checked = advancedAudioChannelMapping,
                description = getString(R.string.use_usage_content_type_routing_instead_of_stream_type),
            ) { checked ->
                advancedAudioChannelMapping = checked
                appendLog("Advanced audio channel mapping ${if (checked) "enabled" else "disabled"}; applies when settings close")
                updateResolutionMenu()
            }
        } else null
        return listOf(
            overlayCard(getString(R.string.audio), null, listOf(mediaRow, navRow, bufferRow)),
            overlayCard(null, null, playRows + listOfNotNull(advanced)),
        )
    }

    private fun buildVehicleCards(): List<View> {
        val drivingRow = buildDrivingSideSection()
        val tapRow = settingsSwitchRow(
            label = getString(R.string.settings_launcher_returns_to_carplay),
            checked = overlayLauncherReturnsToCarPlay,
            description = getString(R.string.settings_launcher_returns_to_carplay_description),
        ) { checked -> overlayLauncherReturnsToCarPlay = checked }
        return listOf(
            overlayCard(getString(R.string.settings_vehicle), null, listOf(drivingRow, tapRow)),
            overlayCard(null, null, listOf(
                buildIdentitySettingsSection(),
                buildAirPlayIconSection(),
            )),
        )
    }

    private fun buildMoreCards(): List<View> {
        val languageRow = overlayRowContainer(
            getString(R.string.language_app_language),
            getString(R.string.language_hint),
            overlayChromeButton(getString(R.string.language_app_language) + " ›") {
                AppLocale.showPicker(this@CarPlayHostActivity)
            },
        )
        val gestureButton = overlayChromeButton(settingsGestureButtonText()) {}
        gestureButton.setOnClickListener {
            gestureFingerCount = when (gestureFingerCount) {
                0, 1 -> 2
                2 -> 3
                3 -> 4
                else -> 0
            }
            gestureButton.text = settingsGestureButtonText()
        }
        val fingersRow = overlayRowContainer(getString(R.string.carplay_controls), null, gestureButton)
        val swipeRow = overlayRowContainer(
            getString(R.string.settings_swipe_target_label),
            null,
            overlaySegmentPills(
                listOf(
                    false to getString(R.string.settings_swipe_target_overlay),
                    true to getString(R.string.settings_swipe_target_full),
                ),
                swipeOpensFullSettings,
            ) { value ->
                swipeOpensFullSettings = value
            },
            stacked = true,
        )
        val hevcRow = DisplaySettingsSection.createHevcRow(
            context = this,
            checked = hevcEnabled,
            theme = settingsOverlayTheme,
        ) { checked ->
            if (hevcEnabled == checked) return@createHevcRow
            hevcEnabled = checked
            appendLog("HEVC (H.265) ${if (hevcEnabled) "enabled" else "disabled"}; applies when settings close")
            updateResolutionMenu()
        }
        val softwareHevcRow = DisplaySettingsSection.createSoftwareHevcRow(
            context = this,
            checked = hevcSoftwareDecoderEnabled,
            theme = settingsOverlayTheme,
        ) { checked ->
            if (hevcSoftwareDecoderEnabled == checked) return@createSoftwareHevcRow
            hevcSoftwareDecoderEnabled = checked
            appendLog("HEVC software decoder ${if (hevcSoftwareDecoderEnabled) "enabled" else "disabled"}; applies when settings close")
            updateResolutionMenu()
        }
        val videoRows = mutableListOf(hevcRow.rowView)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) videoRows += softwareHevcRow.rowView
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            videoRows += menuText(getString(R.string.settings_android9_compat), 12f, MENU_SECONDARY)
        }
        val basisRow = overlayRowContainer(
            getString(R.string.physical_size_basis),
            null,
            overlaySegmentPills(
                listOf(
                    AirPlayPhysicalSizeBasis.WIDTH to getString(R.string.widest_width),
                    AirPlayPhysicalSizeBasis.HEIGHT to getString(R.string.longest_height),
                ),
                physicalSizeBasis,
            ) { value ->
                physicalSizeBasis = value
                updateResolutionMenu()
            },
            stacked = true,
        )
        val lengthRow = overlaySliderRowContainer(
            getString(R.string.physical_length),
            (AirPlayDisplaySettings.MIN_WIDTH_PHYSICAL_MM..AirPlayDisplaySettings.MAX_WIDTH_PHYSICAL_MM
                step AirPlayDisplaySettings.WIDTH_PHYSICAL_MM_STEP).toList(),
            widthPhysicalMm,
            label = { "$it mm" },
        ) { value ->
                widthPhysicalMm = value
                updateResolutionMenu()
            }
        val debugRow = settingsSwitchRow(
            label = getString(R.string.debug_logs),
            checked = debugLogsEnabled,
            description = getString(R.string.show_on_screen_debug_logs),
        ) { checked ->
            debugLogsEnabled = checked
            appendLog("Debug logs ${if (checked) "enabled" else "disabled"}")
            updateDebugOverlays()
        }
        return listOf(
            overlayCard(getString(R.string.settings_more), null, listOf(languageRow, fingersRow, swipeRow)),
            overlayCard(getString(R.string.settings_advanced_media), null, videoRows),
            overlayCard(getString(R.string.physical_size_basis), null, listOf(basisRow, lengthRow)),
            overlayCard(getString(R.string.diagnostics), null, listOf(debugRow)),
        )
    }

    /**
     * Everything the menu's own controls change. While it equals [settingsMenuShows], and
     * [settingsMenuSurroundings] is still what the menu was built in, the built menu already shows it all.
     */
    private fun settingsMenuState(): List<Any?> = menuSettingsValues() + listOf(
        hideBydCallPopup, overlayMenuCategoryKey,
    )

    /**
     * What else [buildSettingsMenu] reads. The session, the car or Android can change it, also while the
     * menu is open, and a menu built before does not show that.
     */
    private fun settingsMenuSurroundings(): List<Any?> = listOf(
        sidePanelShown, sessionDisplay?.viewAreas?.sidePanel() != null,
        advancedAudioChannelMappingSupported, appNight,
        resources.configuration.densityDpi, resources.configuration.fontScale,
        resources.configuration.locales.toLanguageTags(), resources.configuration.layoutDirection,
    )

    /** Brings a reused menu's status lines, icon and messages up to date, as a new menu would show them. */
    private fun refreshReusedSettingsMenu() {
        updateMfiTargetFields()
        updateManualHotspotFields()
        manualHotspotErrorView?.visibility = View.GONE
        updateHotspotStatusBlock()
        updateAirPlayIconPreview()
    }

    private fun persistMenuSettings() {
        AirPlayPersistence.saveHideBydCallPopup(this, hideBydCallPopup)
        AirPlayPersistence.saveSettingsGestureFingers(this, gestureFingerCount)
        AirPlayPersistence.saveSwipeOpensFullSettings(this, swipeOpensFullSettings)
        AirPlayPersistence.saveWirelessEnabled(this, wirelessEnabled)
        AirPlayPersistence.saveMfiTarget(this, mfiTarget)
        AirPlayPersistence.saveMfiI2cPath(this, mfiI2cPath)
        AirPlayPersistence.saveRemoteMfiServer(this, remoteMfiServer)
        AirPlayPersistence.saveRemoteMfiToken(this, remoteMfiToken)
        AirPlayPersistence.saveWirelessHotspotMode(this, wirelessHotspotMode)
        AirPlayPersistence.saveExistingWifiCredentials(this, existingWifiSsid, existingWifiPassphrase)
        AirPlayPersistence.saveExistingWifiInterface(this, existingWifiInterface)
        AirPlayPersistence.saveManualHotspotSsid(this, manualHotspotSsid)
        AirPlayPersistence.saveManualHotspotPassphrase(this, manualHotspotPassphrase)
        AirPlayPersistence.saveManualHotspotBand(this, manualHotspotBand)
        AirPlayPersistence.saveManualHotspotChannel(this, manualHotspotChannel)
        AirPlayPersistence.saveManualHotspotSecurity(this, manualHotspotSecurity)
        AirPlayPersistence.saveManualHotspotInterface(this, manualHotspotInterface)
        AirPlayPersistence.saveLocationReportingEnabled(this, locationReportingEnabled)
        AirPlayPersistence.saveAutoStartOnBoot(this, autoStartOnBoot)
        AirPlayPersistence.saveClusterSmallWindowMode(this, overlaySmallWindowMode)
        DiPlayPreferences.saveAutoConnect(this, overlayConnectOnOpen)
        DiPlayPreferences.saveConnectOnPhoneBluetooth(this, overlayConnectOnBluetooth)
        AirPlayPersistence.saveClusterTurnCardShowLanes(this, overlayShowLanes)
        AirPlayPersistence.saveClusterTurnCardShowArrival(this, overlayShowArrival)
        com.shilapi.xcertplay.hud.BydOutputSettings.setClusterStreamPause(this, overlayClusterMapOnlyNavi)
        AirPlayPersistence.saveLauncherReturnsToCarPlay(this, overlayLauncherReturnsToCarPlay)
        AirPlayPersistence.saveBtSuspendDuringCarplay(this, overlayBtSuspend)
        AirPlayPersistence.saveSmoothVideo(this, overlaySmoothVideo)
        AirPlayPersistence.saveMediaAudioChannel(this, overlayMediaChannel)
        AirPlayPersistence.saveNavigationAudioChannel(this, overlayNavigationChannel)
        AirPlayPersistence.saveMediaBufferMillis(this, wirelessEnabled, overlayMediaBufferMillis)
        AirPlayPersistence.saveCarPlayNightMode(this, carPlayNightMode)
        AirPlayPersistence.saveAdvancedAudioChannelMapping(this, advancedAudioChannelMapping)
        AirPlayPersistence.saveDisplayScaleTenths(this, displayScaleTenths)
        AirPlayPersistence.saveDisplayScalePercent(this, displayScalePercent)
        AirPlayPersistence.saveFps(this, fps)
        AirPlayPersistence.saveWidthPhysicalMm(this, widthPhysicalMm)
        AirPlayPersistence.savePhysicalSizeBasis(this, physicalSizeBasis)
        AirPlayPersistence.saveHevcEnabled(this, hevcEnabled)
        AirPlayPersistence.saveHevcSoftwareDecoderEnabled(this, hevcSoftwareDecoderEnabled)
        AirPlayPersistence.saveManufacturer(this, manufacturer)
        AirPlayPersistence.saveModel(this, model)
        AirPlayPersistence.saveOemLabel(this, oemLabel)
        AirPlayPersistence.saveDebugLogsEnabled(this, debugLogsEnabled)
        AirPlayPersistence.saveRightHandDrive(this, rightHandDrive)
        CarPlayDock.save(this, carPlayDock)
        AirPlayPersistence.saveHideTopBar(this, hideTopBar)
        AirPlayPersistence.saveHideBottomBar(this, hideBottomBar)
        AirPlayPersistence.saveTemporarySystemBars(this, temporarySystemBarsEnabled)
        AirPlayPersistence.saveSafeAreaDrawOutside(this, safeAreaDrawOutside)
        AirPlayPersistence.saveMainDisplayDisableSafeArea(this, mainDisplayDisableSafeArea)
        AirPlayPersistence.saveBlackCornerRadiusDp(this, blackCornerRadiusDp)
    }

    /**
     * The fields [validateManualHotspotSettings] checks and the wireless switch, hashed like
     * [menuSettingsSignature]. Switching to wireless puts the hotspot to use, so it is checked again.
     */
    private fun wirelessNetworkSignature(): Int = listOf(
        wirelessEnabled, wirelessHotspotMode, existingWifiSsid, existingWifiPassphrase, existingWifiInterface,
        manualHotspotSsid,
        manualHotspotPassphrase, manualHotspotBand, manualHotspotChannel, manualHotspotSecurity,
    ).joinToString("|").hashCode()

    /**
     * Shows why Save and reconnect did not save. The message sits under the setting, often on another
     * page or below the visible part of it, so without this the button seemed to do nothing (#848).
     */
    private fun showRejectedSetting(message: TextView?, what: String) {
        // Not the message itself: it can name the SSID or password, and the log drops such lines.
        appendLog("Settings not saved; $what rejected")
        message ?: return
        revealInSettingsMenu(message)
        message.post { message.requestRectangleOnScreen(Rect(0, 0, message.width, message.height), true) }
    }

    private fun menuSettingsSignature(): List<Any?> = menuSettingsValues()

    /** Mirrors [persistMenuSettings]: a field staged there belongs here too. */
    private fun menuSettingsValues(): List<Any?> = listOf(
        gestureFingerCount, swipeOpensFullSettings, wirelessEnabled, mfiTarget, mfiI2cPath, remoteMfiServer, remoteMfiToken,
        overlaySmallWindowMode, overlayConnectOnOpen, overlayConnectOnBluetooth, overlayShowLanes, overlayShowArrival,
        overlayClusterMapOnlyNavi, overlayLauncherReturnsToCarPlay, overlayBtSuspend, overlaySmoothVideo,
        overlayMediaChannel, overlayNavigationChannel, overlayMediaBufferMillis, carPlayNightMode, manualHotspotInterface,
        wirelessHotspotMode, existingWifiSsid, existingWifiPassphrase, existingWifiInterface,
        manualHotspotSsid,
        manualHotspotPassphrase, manualHotspotBand, manualHotspotChannel, manualHotspotSecurity,
        locationReportingEnabled, autoStartOnBoot, advancedAudioChannelMapping, displayScaleTenths,
        displayScalePercent, fps, widthPhysicalMm, physicalSizeBasis, hevcEnabled,
        hevcSoftwareDecoderEnabled, manufacturer, model, oemLabel, debugLogsEnabled, rightHandDrive,
        carPlayDock, hideTopBar, hideBottomBar, temporarySystemBarsEnabled,
        safeAreaDrawOutside, mainDisplayDisableSafeArea, blackCornerRadiusDp,
    )

    private fun captureSettingsBaseline(): SettingsBaseline {
        val safeAreaSize = currentActivitySize()
        val customIcon = CustomAirPlayIconRollback(this)
        runIconIo(customIcon::capture)
        return SettingsBaseline(
            safeAreaRects = mutableMapOf<DisplaySize, SafeAreaRect?>().apply {
                safeAreaSize?.let { put(it, AirPlayPersistence.loadSafeAreaRect(this@CarPlayHostActivity, it.width, it.height)) }
            },
            customIcon = customIcon,
            hotspotStatus = hotspotStatus,
        )
    }

    private fun runIconIo(task: () -> Unit) {
        try {
            iconExecutor.execute(task)
        } catch (_: RejectedExecutionException) {
            // The activity is gone; nothing shows or keeps this icon work any more.
        }
    }

    /** Keeps the icon the menu opened with before the menu replaces or removes it. */
    private fun retainSettingsBaselineIcon() {
        val customIcon = settingsBaseline?.customIcon ?: return
        menuChangedIcon = true
        runIconIo(customIcon::retainOriginal)
    }

    /**
     * A session can start in the same turn that closes the menu, while [iconExecutor] is still removing
     * the icon or putting a discarded one back. Reading the file then would send the discarded icon to
     * the iPhone, or find it half written and delete it as broken. So the first session after the menu
     * changed the icon waits for the queued icon work.
     */
    private fun awaitMenuIconChange() {
        if (!menuChangedIcon) return
        menuChangedIcon = false
        try {
            iconExecutor.submit(Runnable {}).get(iconIoWaitMillis, TimeUnit.MILLISECONDS)
        } catch (error: Exception) {
            // Shut down, or storage slower than the wait: the session reads the icon as it is now.
            Log.w(TAG, "Icon work still queued as the session reads the car-button icon", error)
        }
    }

    private fun restoreSettingsBaseline() {
        val baseline = settingsBaseline ?: return
        val previewChangedSystemBars = hideTopBar != AirPlayPersistence.loadHideTopBar(this) ||
            hideBottomBar != AirPlayPersistence.loadHideBottomBar(this)
        val fitBefore = fitsScreenShape()
        loadPersistedSettings()
        baseline.safeAreaRects.forEach { (size, savedRect) ->
            savedRect?.let { rect ->
                AirPlayPersistence.saveSafeAreaRect(
                    this,
                    size.width,
                    size.height,
                    rect,
                    commit = true,
                )
            } ?: AirPlayPersistence.clearSafeAreaRect(
                this,
                size.width,
                size.height,
                commit = true,
            )
        }
        runIconIo { baseline.customIcon.restore() }
        settingsBaseline = null
        locationPermissionAvailable = hasFineLocationPermission()
        hotspotStatus = baseline.hotspotStatus
        syncMfiSettingsControls()
        updateManualHotspotFields()
        updateAirPlayIconPreview()
        updateSafeAreaSummary()
        blackCornerOverlay?.radiusDp = localCornerRadius()
        if (blackCornerRadiusDp != CarPlayBlackCornerOverlay.IPHONE_MASK) clearIphoneCornerMask()
        updateHotspotStatusBlock()
        updateResolutionMenu()
        updateDebugOverlays()
        // Closing an unchanged menu must not schedule a display renegotiation. Real bar and
        // fit previews still need to restore the window and re-measure after cancellation.
        if (previewChangedSystemBars) {
            applyFullscreenMode()
            refreshDisplaySizeAfterLayout()
        } else {
            refreshWindowIfFitChanged(fitBefore)
        }
    }

    private fun buildMfiTargetSection(): View {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        mfiTargetGroup = overlaySegmentPills(
            listOf(
                MfiTarget.LOCAL to getString(R.string.local_offline),
                MfiTarget.USB_CH341 to getString(R.string.usb_ch341),
            ),
            mfiTarget,
        ) { target ->
            if (mfiTarget == target) return@overlaySegmentPills
            mfiTarget = target
            updateMfiTargetFields()
            appendLog("MFI target: ${mfiTargetLabel(target)}; applies when settings close")
        }
        section.addView(
            mfiTargetGroup,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val i2cFields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                settingsInputRow(
                    getString(R.string.i2c_device),
                    mfiI2cPath,
                    onInputCreated = { mfiI2cPathInput = it },
                ) { value ->
                    mfiI2cPath = value
                    mfiErrorView?.visibility = View.GONE
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                menuText(getString(R.string.linux_device_path_for_example_dev_i2c_1), 14f, MENU_SECONDARY),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(4) },
            )
        }
        section.addView(
            i2cFields,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
        mfiI2cFields = i2cFields

        val remoteFields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                settingsInputRow(
                    getString(R.string.server_address),
                    remoteMfiServer,
                    onInputCreated = { remoteMfiServerInput = it },
                ) { value ->
                    remoteMfiServer = value
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                settingsInputRow(
                    getString(R.string.token_optional),
                    remoteMfiToken,
                    password = true,
                    onInputCreated = { remoteMfiTokenInput = it },
                ) { value ->
                    remoteMfiToken = value
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) },
            )
            addView(
                menuText(
                    getString(R.string.settings_mfi_address_hint),
                    14f,
                    MENU_SECONDARY,
                ),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(4) },
            )
        }
        section.addView(
            remoteFields,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
        mfiRemoteFields = remoteFields
        val error = menuText("", 14f, MENU_DANGER).apply {
            visibility = View.GONE
        }
        section.addView(
            error,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) },
        )
        mfiErrorView = error
        updateMfiTargetFields()
        return section
    }

    private fun updateMfiTargetFields() {
        mfiI2cFields?.visibility = if (mfiTarget == MfiTarget.I2C) View.VISIBLE else View.GONE
        mfiRemoteFields?.visibility = if (mfiTarget == MfiTarget.REMOTE) View.VISIBLE else View.GONE
        mfiErrorView?.visibility = View.GONE
    }

    private fun syncMfiSettingsControls() {
        mfiTargetGroup?.let { group ->
            val button = (0 until group.childCount)
                .map { group.getChildAt(it) }
                .filterIsInstance<RadioButton>()
                .firstOrNull { it.tag == mfiTarget }
            button?.let { group.check(it.id) }
        }
        if (mfiI2cPathInput?.text?.toString() != mfiI2cPath) {
            mfiI2cPathInput?.setText(mfiI2cPath)
        }
        if (remoteMfiServerInput?.text?.toString() != remoteMfiServer) {
            remoteMfiServerInput?.setText(remoteMfiServer)
        }
        if (remoteMfiTokenInput?.text?.toString() != remoteMfiToken) {
            remoteMfiTokenInput?.setText(remoteMfiToken)
        }
        updateMfiTargetFields()
    }

    private fun mfiTargetLabel(target: MfiTarget): String = when (target) {
        MfiTarget.LOCAL -> getString(R.string.local_offline)
        MfiTarget.USB_CH341 -> getString(R.string.usb_ch341)
        MfiTarget.I2C -> getString(R.string.i2c)
        MfiTarget.REMOTE -> getString(R.string.remote)
    }

    private fun buildIdentitySettingsSection(): View {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        section.addView(
            settingsInputRow(getString(R.string.manufacturer), manufacturer) { value ->
                manufacturer = value
                updateResolutionMenu()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        section.addView(
            settingsInputRow(getString(R.string.model), model) { value ->
                model = value
                updateResolutionMenu()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )
        section.addView(
            settingsInputRow(getString(R.string.oem_label), oemLabel) { value ->
                oemLabel = value
                updateResolutionMenu()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )
        return section
    }

    private fun onLocationReportingChanged(checked: Boolean) {
        if (locationReportingEnabled == checked) return
        locationReportingEnabled = checked
        appendLog(
            "Location reporting ${if (locationReportingEnabled) "enabled" else "disabled"}; " +
                "applies when settings close",
        )
        updateResolutionMenu()
        if (locationReportingEnabled && !locationPermissionAvailable) {
            requestLocationPermission()
        }
    }

    private fun buildDebugLogsSection(): View =
        settingsSwitchRow(
            label = getString(R.string.debug_logs),
            checked = debugLogsEnabled,
            description = getString(R.string.show_on_screen_debug_logs),
        ) { checked ->
            debugLogsEnabled = checked
            appendLog("Debug logs ${if (debugLogsEnabled) "enabled" else "disabled"}")
            updateDebugOverlays()
        }

    private fun buildStepSliderSection(
        title: String,
        values: List<Int>,
        selectedValue: Int,
        label: (Int) -> String,
        onValueChanged: (Int) -> Unit,
    ): View {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            menuText(title, 20f, MENU_SECONDARY),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val selectedIndex = values.indexOf(selectedValue)
            .takeIf { it >= 0 }
            ?: 0
        val valueView = menuText(label(values[selectedIndex]), 22f, MENU_ACCENT, bold = true)
        header.addView(
            valueView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        section.addView(
            header,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        val seekBar = SeekBar(this).apply {
            max = (values.size - 1).coerceAtLeast(0)
            progress = selectedIndex
            splitTrack = false
            progressTintList = ColorStateList.valueOf(MENU_ACCENT)
            thumbTintList = ColorStateList.valueOf(MENU_ACCENT)
            setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                        val value = values.getOrNull(progress) ?: return
                        valueView.text = label(value)
                        if (fromUser) onValueChanged(value)
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
                },
            )
        }
        section.addView(
            seekBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
        return section
    }

    private fun buildAirPlayIconSection(): View {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        section.addView(
            menuText(getString(R.string.airplay_icon), 20f, MENU_SECONDARY),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(MENU_TRACK_OFF)
            }
        }
        row.addView(
            preview,
            LinearLayout.LayoutParams(dp(ICON_PREVIEW_DP), dp(ICON_PREVIEW_DP)),
        )
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        actions.addView(
            DiPlayButton(this).apply {
                text = getString(R.string.choose_image)
                style(DiPlayButtonKind.SECONDARY, overlayPalette, overlay = true)
                setOnClickListener {
                    externalActivityInProgress = true
                    retainSettingsBaselineIcon()
                    launchCarButtonImagePicker(
                        openDocument = { imageDocumentPicker.launch(arrayOf("image/*")) },
                        getContent = { imagePicker.launch("image/*") },
                        documentPickerIsSystem = documentPickerIsSystem(),
                    ).onFailure {
                        externalActivityInProgress = false
                        appendLog("No image picker: ${it.javaClass.simpleName}")
                        android.widget.Toast.makeText(this@CarPlayHostActivity,
                            getString(R.string.this_head_unit_has_no_image_picker),
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        actions.addView(
            DiPlayButton(this).apply {
                text = getString(R.string.default_icon)
                style(DiPlayButtonKind.SECONDARY, overlayPalette, overlay = true)
                setOnClickListener {
                    retainSettingsBaselineIcon()
                    runIconIo { AirPlayPersistence.clearCustomAirPlayIcon(this@CarPlayHostActivity) }
                    updateAirPlayIconPreview()
                }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
        row.addView(
            actions,
            LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply { marginStart = dp(16) },
        )
        section.addView(
            row,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )
        // Pin to the view's start edge (right in RTL) so Latin badge names line up under the icon too.
        val status = menuText("", 14f, MENU_SECONDARY).apply {
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
        section.addView(
            status,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
        iconPreviewView = preview
        iconStatusView = status
        updateAirPlayIconPreview()
        return section
    }

    // Between the driver's side and the bottom the dock moves at once (and is saved at once) when the
    // running session declared both; to or from automatic waits for Save, which reconnects.
    private fun buildDockSection(): View =
        overlayRowContainer(getString(R.string.carplay_dock), null, overlaySegmentPills(
            CarPlayDock.entries.map { dock ->
                dock to getString(
                    when (dock) {
                        CarPlayDock.AUTOMATIC -> R.string.carplay_dock_automatic
                        CarPlayDock.DRIVER_SIDE -> R.string.carplay_dock_driver_side
                        CarPlayDock.BOTTOM -> R.string.carplay_dock_bottom
                    },
                )
            },
            carPlayDock,
        ) { dock ->
            carPlayDock = dock
            val from = sessionDock
            val areas = sessionDisplay?.viewAreas
            val target = dock.edge?.let { areas?.withDock(it) }
            if (from != null && areas != null && target != null && CarPlayDock.movesLive(from, dock) &&
                controller?.showViewArea(target) == true
            ) {
                areas.use(target)
                CarPlayDock.save(this, dock)
            }
        },
            stacked = true,
        )

    private fun buildDrivingSideSection(): View =
        overlayRowContainer(getString(R.string.driving_side), null, overlaySegmentPills(
            listOf(
                false to getString(R.string.left_hand_drive),
                true to getString(R.string.right_hand_drive),
            ),
            rightHandDrive,
        ) { right ->
            rightHandDrive = right
            updateResolutionMenu()
        }, stacked = true)

    private fun buildFullscreenSection(): View {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        section.addView(
            menuText(getString(R.string.fullscreen), 20f, MENU_SECONDARY),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        addSystemBarControls(
            hideTopBar = hideTopBar,
            hideBottomBar = hideBottomBar,
            onHideTopBarChanged = { checked ->
                hideTopBar = checked
                applyFullscreenMode()
                refreshDisplaySizeAfterLayout()
            },
            onHideBottomBarChanged = { checked ->
                hideBottomBar = checked
                applyFullscreenMode()
                refreshDisplaySizeAfterLayout()
            },
        ) { label, checked, onChanged ->
            section.addView(
                settingsSwitchRow(getString(label), checked, getString(label), onChanged = onChanged),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(10) },
            )
        }
        section.addView(
            settingsSwitchRow(
                getString(R.string.temporary_system_bars),
                temporarySystemBarsEnabled,
                getString(R.string.temporary_system_bars_description),
            ) { checked ->
                temporarySystemBarsEnabled = checked
                if (!checked) cancelTemporarySystemBars()
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) },
        )
        return section
    }

    private fun buildSafeAreaSection(): View {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        section.addView(
            menuText(getString(R.string.safe_area), 20f, MENU_SECONDARY),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        val summary = menuText("", 15f, MENU_ACCENT)
        section.addView(
            summary,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) },
        )
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        buttons.addView(
            DiPlayButton(this).apply {
                text = getString(R.string.set)
                style(DiPlayButtonKind.PRIMARY, overlayPalette, overlay = true)
                setOnClickListener { openSafeAreaEditor() }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        buttons.addView(
            DiPlayButton(this).apply {
                text = getString(R.string.reset)
                style(DiPlayButtonKind.SECONDARY, overlayPalette, overlay = true)
                setOnClickListener { resetSafeAreaForCurrentSize() }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            },
        )
        section.addView(
            buttons,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )
        section.addView(
            settingsSwitchRow(
                label = getString(R.string.draw_outside_safe_area),
                checked = safeAreaDrawOutside,
                description = getString(R.string.allow_carplay_ui_outside_the_safe_area),
            ) { checked ->
                safeAreaDrawOutside = checked
                updateResolutionMenu()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) },
        )
        section.addView(
            settingsSwitchRow(
                label = getString(R.string.rect_fill_disable_safe_area),
                checked = mainDisplayDisableSafeArea,
                description = getString(R.string.rect_fill_disable_safe_area_description),
            ) { checked ->
                val fitBefore = fitsScreenShape()
                mainDisplayDisableSafeArea = checked
                updateSafeAreaSummary()
                updateResolutionMenu()
                refreshWindowIfFitChanged(fitBefore)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) },
        )
        section.addView(
            menuText(getString(R.string.black_corner_overlay_description), 15f, MENU_SECONDARY),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) },
        )
        section.addView(
            buildStepSliderSection(
                getString(R.string.black_corner_overlay),
                CarPlayBlackCornerOverlay.RADII_DP,
                blackCornerRadiusDp,
                { value ->
                    if (value == CarPlayBlackCornerOverlay.IPHONE_MASK) getString(R.string.iphone_corner_mask_mode)
                    else if (value == 0) getString(R.string.black_corner_overlay_off)
                    else getString(R.string.black_corner_overlay_value, value)
                },
            ) { value ->
                val fitBefore = fitsScreenShape()
                blackCornerRadiusDp = value
                blackCornerOverlay?.radiusDp = localCornerRadius()
                clearIphoneCornerMask()
                appendLog("Local black corner radius preview=$value dp")
                refreshWindowIfFitChanged(fitBefore)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) },
        )
        safeAreaSummaryView = summary
        updateSafeAreaSummary()
        return section
    }

    private fun buildSafeAreaEditor(): View {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(MENU_BACKGROUND)
            isClickable = true
        }
        val editor = SafeAreaEditorView(this, overlayPalette)
        overlay.addView(
            editor,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        overlay.addView(
            menuText(getString(R.string.safe_area), 24f, MENU_PRIMARY, bold = true).apply {
                setPadding(dp(16), dp(12), dp(16), dp(8))
            },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ),
        )
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(16))
        }
        controls.addView(
            DiPlayButton(this).apply {
                text = getString(R.string.cancel)
                style(DiPlayButtonKind.SECONDARY, overlayPalette, overlay = true)
                setOnClickListener { closeSafeAreaEditor() }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        controls.addView(
            DiPlayButton(this).apply {
                text = getString(R.string.save)
                style(DiPlayButtonKind.PRIMARY, overlayPalette, overlay = true)
                setOnClickListener { saveSafeAreaEditor() }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            },
        )
        overlay.addView(
            controls,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        safeAreaEditorView = editor
        return overlay
    }

    private fun settingsInputRow(
        label: String,
        value: String,
        password: Boolean = false,
        numeric: Boolean = false,
        onInputCreated: ((EditText) -> Unit)? = null,
        onChanged: (String) -> Unit,
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(
            menuText(label, 18f, MENU_SECONDARY).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        addView(
            EditText(this@CarPlayHostActivity).apply {
                setText(value)
                textSize = 18f
                setTextColor(MENU_PRIMARY)
                setHintTextColor(MENU_SECONDARY)
                backgroundTintList = ColorStateList.valueOf(MENU_ACCENT)
                minHeight = dp(48)
                isSingleLine = true
                inputType = when {
                    numeric -> InputType.TYPE_CLASS_NUMBER
                    password -> InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_VARIATION_PASSWORD or
                        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                addTextChangedListener(afterTextChanged(onChanged))
                onInputCreated?.invoke(this)
            },
            LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply { marginStart = dp(12) },
        )
    }

    private fun settingsSwitchRow(
        label: String,
        checked: Boolean,
        description: String,
        enabled: Boolean = true,
        contentDescription: String = description,
        labelSize: Float = 15f,
        onChanged: (Boolean) -> Unit,
    ): View = SettingsWidgets.createSwitchRow(
        context = this,
        label = label,
        description = description,
        checked = checked,
        theme = settingsOverlayTheme,
        contentDescription = contentDescription,
        enabled = enabled,
        labelSizeSp = labelSize,
        onChanged = onChanged,
    ).rowView

    private fun afterTextChanged(onChanged: (String) -> Unit): TextWatcher =
        object : TextWatcher {
            override fun beforeTextChanged(
                text: CharSequence?,
                start: Int,
                count: Int,
                after: Int,
            ) = Unit

            override fun onTextChanged(
                text: CharSequence?,
                start: Int,
                before: Int,
                count: Int,
            ) = Unit

            override fun afterTextChanged(text: Editable?) {
                onChanged(text?.toString().orEmpty())
            }
        }

    private fun buildHotspotModeSection(): View {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        section.addView(
            menuText(getString(R.string.wi_fi_session), 15f, MENU_PRIMARY, bold = true),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val modes = buildList {
            add(WirelessHotspotMode.MANUAL to getString(R.string.settings_built_in_car_hotspot_recommended))
            add(WirelessHotspotMode.WIFI_P2P to getString(R.string.wi_fi_p2p_5_ghz))
            add(WirelessHotspotMode.EXISTING_WIFI to getString(R.string.existing_wifi_title))
        }
        val group = overlaySegmentPills(modes, wirelessHotspotMode) { selected ->
            if (wirelessHotspotMode == selected) return@overlaySegmentPills
            wirelessHotspotMode = selected
            hotspotStatus = HotspotStatus(state = if (wirelessEnabled) getString(R.string.hotspot_state_stopped) else getString(R.string.hotspot_state_off))
            updateHotspotStatusBlock()
            updateManualHotspotFields()
            appendLog(
                "Wi-Fi session mode: ${hotspotModeLabel(wirelessHotspotMode)}; " +
                    "applies when settings close",
            )
        }
        section.addView(
            group,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val manualFields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        manualFields.addView(
            settingsInputRow(getString(R.string.hotspot_ssid), manualHotspotSsid) { value ->
                manualHotspotSsid = value
                manualHotspotErrorView?.visibility = View.GONE
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        manualFields.addView(
            settingsChoiceRow(
                label = getString(R.string.band),
                options = listOf(
                    ManualHotspotBand.AUTO to getString(R.string.auto),
                    ManualHotspotBand.GHZ_2_4 to getString(R.string.s_2_4_ghz),
                    ManualHotspotBand.GHZ_5 to getString(R.string.s_5_ghz),
                ),
                selected = manualHotspotBand,
            ) { value ->
                manualHotspotBand = value
                manualHotspotErrorView?.visibility = View.GONE
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )

        manualFields.addView(
            settingsInputRow(
                label = getString(R.string.channel_0_auto),
                value = manualHotspotChannel.toString(),
                numeric = true,
            ) { value ->
                manualHotspotChannel = value.toIntOrNull() ?: -1
                manualHotspotErrorView?.visibility = View.GONE
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )

        manualFields.addView(
            settingsInputRow(
                label = getString(R.string.hotspot_password),
                value = manualHotspotPassphrase,
                password = true,
            ) { value ->
                manualHotspotPassphrase = value
                manualHotspotErrorView?.visibility = View.GONE
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )

        manualFields.addView(
            settingsChoiceRow(
                label = getString(R.string.security),
                options = listOf(
                    ManualHotspotSecurity.OPEN to getString(R.string.open),
                    ManualHotspotSecurity.WPA2 to getString(R.string.wpa2),
                    ManualHotspotSecurity.WPA3_TRANSITION to getString(R.string.wpa3_transition),
                    ManualHotspotSecurity.WPA3 to getString(R.string.wpa3),
                ),
                selected = manualHotspotSecurity,
            ) { value ->
                manualHotspotSecurity = value
                manualHotspotErrorView?.visibility = View.GONE
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )

        val error = menuText("", 14f, MENU_DANGER).apply {
            visibility = View.GONE
        }
        manualFields.addView(
            error,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )

        section.addView(
            manualFields,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
        manualHotspotFields = manualFields
        manualHotspotErrorView = error
        val existingFields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(menuText(getString(R.string.existing_wifi_instructions), 14f, MENU_SECONDARY))
            addView(settingsInputRow(getString(R.string.existing_wifi_ssid), existingWifiSsid) {
                existingWifiSsid = it
                existingWifiErrorView?.visibility = View.GONE
            })
            addView(settingsInputRow(getString(R.string.existing_wifi_password), existingWifiPassphrase, password = true) {
                existingWifiPassphrase = it
                existingWifiErrorView?.visibility = View.GONE
            })
            addView(settingsInputRow(getString(R.string.settings_existing_wifi_interface), existingWifiInterface) {
                existingWifiInterface = it
                existingWifiErrorView?.visibility = View.GONE
            })
            addView(menuText(getString(R.string.settings_existing_wifi_interface_description), 14f, MENU_SECONDARY))
        }
        existingWifiErrorView = menuText("", 14f, MENU_DANGER).apply { visibility = View.GONE }
        existingFields.addView(existingWifiErrorView)
        section.addView(existingFields)
        existingWifiFields = existingFields
        updateManualHotspotFields()
        return section
    }

    private fun updateManualHotspotFields() {
        existingWifiFields?.visibility = if (wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI) View.VISIBLE else View.GONE
        existingWifiErrorView?.visibility = View.GONE
        val visible = wirelessHotspotMode == WirelessHotspotMode.MANUAL
        manualHotspotFields?.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) manualHotspotErrorView?.visibility = View.GONE
    }

    private fun validateMfiSettings(): Boolean {
        val error = when {
            mfiTarget == MfiTarget.LOCAL && runCatching { DiPlayBootstrap.ensure(this, mfiTarget) }.isFailure ->
                getString(R.string.setup_error_auth)
            mfiTarget == MfiTarget.I2C && mfiI2cPath.isBlank() ->
                getString(R.string.i2c_device_path_is_required)
            mfiTarget == MfiTarget.REMOTE && remoteMfiServer.isBlank() ->
                getString(R.string.remote_server_address_is_required)
            mfiTarget == MfiTarget.REMOTE &&
                !remoteMfiServer.trim().startsWith("http://") &&
                !remoteMfiServer.trim().startsWith("https://") ->
                getString(R.string.remote_server_address_must_start_with_http_or_https)
            '\u0000' in mfiI2cPath -> getString(R.string.i2c_device_path_contains_u_0000)
            '\u0000' in remoteMfiServer -> getString(R.string.remote_server_address_contains_u_0000)
            '\u0000' in remoteMfiToken -> getString(R.string.remote_token_contains_u_0000)
            else -> null
        }
        mfiErrorView?.text = error.orEmpty()
        mfiErrorView?.visibility = if (error == null) View.GONE else View.VISIBLE
        return error == null
    }

    private fun validateManualHotspotSettings(): Boolean {
        if (wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI) {
            val error = com.shilapi.xcertplay.orchestration.ManualHotspotValidation.error(existingWifiSsid, existingWifiPassphrase)
            existingWifiErrorView?.text = error?.let { getString(it.messageResource()) }.orEmpty()
            existingWifiErrorView?.visibility = if (error == null) View.GONE else View.VISIBLE
            return error == null
        }
        if (wirelessHotspotMode != WirelessHotspotMode.MANUAL) return true
        val error = when {
            manualHotspotSsid.isBlank() -> getString(R.string.hotspot_ssid_is_required)
            manualHotspotSsid.encodeToByteArray().size > 32 ->
                getString(R.string.hotspot_ssid_must_be_at_most_32_utf_8_bytes)
            '\u0000' in manualHotspotSsid -> getString(R.string.hotspot_ssid_contains_u_0000)
            manualHotspotChannel !in 0..196 -> getString(R.string.channel_must_be_0_or_1_196)
            manualHotspotChannel != 0 &&
                !isManualHotspotChannelCompatible(manualHotspotBand, manualHotspotChannel) ->
                getString(R.string.channel_is_not_valid_for_the_selected_band)
            '\u0000' in manualHotspotPassphrase -> getString(R.string.hotspot_password_contains_u_0000)
            manualHotspotSecurity == ManualHotspotSecurity.OPEN &&
                manualHotspotPassphrase.isNotEmpty() ->
                getString(R.string.password_must_be_empty_when_security_is_open)
            manualHotspotSecurity != ManualHotspotSecurity.OPEN &&
                manualHotspotPassphrase.length !in 8..63 ->
                getString(R.string.wpa2_wpa3_password_must_be_8_63_characters)
            else -> null
        }
        manualHotspotErrorView?.text = error.orEmpty()
        manualHotspotErrorView?.visibility = if (error == null) View.GONE else View.VISIBLE
        return error == null
    }

    private fun hotspotModeLabel(mode: WirelessHotspotMode): String = when (mode) {
        WirelessHotspotMode.WIFI_P2P -> getString(R.string.wi_fi_p2p_5_ghz)
        WirelessHotspotMode.LOCAL_ONLY_HOTSPOT -> getString(R.string.localonlyhotspot)
        WirelessHotspotMode.MANUAL -> getString(R.string.manual_hotspot)
        WirelessHotspotMode.EXISTING_WIFI -> getString(R.string.existing_wifi_title)
    }

    /** Rounded in-session menu button: one shape for primary, danger and quiet actions. */
    private fun menuButton(label: String, bgColor: Int, fgColor: Int, onClick: (Button) -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 17f
            setTextColor(fgColor)
            setPadding(dp(20), 0, dp(20), 0)
            minHeight = dp(52)
            stateListAnimator = null
            setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), 0x2EFFFFFF)
            })
            setOnClickListener { onClick(it as Button) }
        }

    private fun menuText(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        includeFontPadding = false
    }

    private fun updateHotspotStatus(status: CarPlayStatus) {
        if (!wirelessEnabled) return
        when (status) {
            CarPlayStatus.StartingHotspot -> CarPlayBackgroundSession.hotspotReady = null
            is CarPlayStatus.HotspotReady -> CarPlayBackgroundSession.hotspotReady = status
            else -> Unit
        }
        hotspotStatus = when (status) {
            CarPlayStatus.StartingHotspot -> HotspotStatus(state = getString(R.string.starting))
            is CarPlayStatus.HotspotReady -> HotspotStatus(
                state = getString(R.string.ready),
                ssid = status.ssid,
                band = status.band,
                channel = status.channel,
                backend = status.backend,
            )
            CarPlayStatus.WaitingForPairedIphone ->
                hotspotStatus.copy(state = getString(R.string.waiting_for_paired_iphone))
            CarPlayStatus.ConnectingBluetooth ->
                hotspotStatus.copy(state = getString(R.string.connecting_bluetooth))
            CarPlayStatus.RunningWireless ->
                hotspotStatus.copy(state = getString(R.string.running))
            CarPlayStatus.WirelessActive, CarPlayStatus.WirelessActiveFallback ->
                hotspotStatus.copy(state = getString(R.string.active))
            CarPlayStatus.AttachingNetwork ->
                hotspotStatus.copy(state = getString(R.string.starting_airplay_service))
            is CarPlayStatus.Failed -> hotspotStatus.copy(state = getString(R.string.error))
            else -> return
        }
        updateHotspotStatusBlock()
    }

    private fun updateHotspotStatusBlock() {
        if (!wirelessEnabled) {
            hotspotStatusView?.text = getString(R.string.wireless_hotspot_off)
            return
        }
        val status = hotspotStatus
        hotspotStatusView?.text = buildString {
            append(getString(R.string.hotspot_wireless_prefix)).append(status.state)
            status.ssid?.let { append(getString(R.string.hotspot_ssid_prefix)).append(it) }
            status.backend?.let { append(getString(R.string.hotspot_backend_prefix)).append(it) }
            status.band?.let { append(getString(R.string.hotspot_band_prefix)).append(it) }
            status.channel?.let {
                append(getString(R.string.hotspot_channel_prefix)).append(if (it == 0) getString(R.string.auto_label) else it.toString())
            }
        }
    }

    private fun <T> settingsChoiceRow(
        label: String,
        options: List<Pair<T, String>>,
        selected: T,
        onSelected: (T) -> Unit,
    ): View = SettingsWidgets.createChoiceRow(
        context = this,
        label = label,
        options = options,
        selected = selected,
        theme = settingsOverlayTheme,
        onSelected = onSelected,
    ).container

    private fun updateResolutionMenu() {
        resolutionValueView?.text = "${displayScalePercent}%"
        // The size the request starts from (see createAirPlayConfig), so the preview names what is requested.
        val native = (activeDisplaySize ?: currentActivitySize())?.let(::evenDisplaySize)
        val resolution = if (native == null) {
            getString(R.string.handshake_resolution_waiting_for_display)
        } else {
            val negotiated = CarPlayDisplayScale.applyPercent(
                AirPlayDisplayConfig(
                    widthPixels = native.width,
                    heightPixels = native.height,
                    widthPhysicalMm = widthPhysicalMm,
                    fps = fps,
                ),
                displayScalePercent,
            )
            "${getString(R.string.resolution_handshake_prefix)}${native.width} x ${native.height} -> " +
                "${negotiated.widthPixels} x ${negotiated.heightPixels}"
        }
        val transport = if (!hevcEnabled) {
            "H.264"
        } else {
            getString(R.string.preview_transport_hevc, getString(
                if (hevcSoftwareDecoderEnabled) R.string.preview_decoder_software else R.string.preview_decoder_hardware))
        }
        val fullscreen = buildString {
            append(if (hideTopBar) getString(R.string.fullscreen_top_hidden) else getString(R.string.fullscreen_top_shown))
            append(getString(R.string.preview_list_separator))
            append(if (hideBottomBar) getString(R.string.fullscreen_bottom_hidden) else getString(R.string.fullscreen_bottom_shown))
        }
        resolutionPreviewView?.text = buildString {
            append(resolution).append('\n')
            append(getString(R.string.preview_identity)).append(normalizedManufacturer()).append(" / ")
                .append(normalizedModel()).append('\n')
            append(getString(R.string.preview_oem_label)).append(oemLabel.ifBlank { getString(R.string.preview_empty) }).append('\n')
            append(getString(R.string.preview_frame_rate)).append(fps).append(" fps\n")
            append(getString(R.string.preview_detected_maximum))
                .append(maximumDetectedWidthPixels).append(" x ")
                .append(maximumDetectedHeightPixels).append(" px\n")
            append(getString(R.string.preview_physical_reference))
                .append(
                    when (physicalSizeBasis) {
                        AirPlayPhysicalSizeBasis.WIDTH -> getString(R.string.basis_widest_width)
                        AirPlayPhysicalSizeBasis.HEIGHT -> getString(R.string.basis_longest_height)
                    },
                )
                .append(" = ").append(widthPhysicalMm).append(" mm\n")
            native?.let { size ->
                val physical = resolvePhysicalSize(size)
                append(getString(R.string.preview_carplay_physical_size))
                    .append(physical.widthMm).append(" x ")
                    .append(physical.heightMm).append(" mm\n")
            }
            append(getString(R.string.preview_driving_side)).append(if (rightHandDrive) getString(R.string.driving_side_right) else getString(R.string.driving_side_left)).append('\n')
            append(getString(R.string.preview_fullscreen)).append(fullscreen).append('\n')
            append(getString(R.string.preview_video_transport)).append(transport).append('\n')
            append(getString(R.string.preview_location_reporting))
                .append(if (locationReportingEnabled) getString(R.string.enabled_value) else getString(R.string.disabled_value))
                .append('\n')
            if (advancedAudioChannelMappingSupported) {
                append(getString(R.string.preview_audio_channel_mapping))
                    .append(if (advancedAudioChannelMapping) getString(R.string.mapping_aaos_buses) else getString(R.string.mapping_mobile_compatible))
                    .append('\n')
            }
            append(safeAreaSummary())
        }
    }

    private data class CanvasSupport(val supported: Boolean, val reason: String, val details: String)

    private fun largerCanvasSupport(display: AirPlayDisplayConfig): CanvasSupport =
        if (maxOf(display.widthPixels, display.heightPixels) > 3840 || minOf(display.widthPixels, display.heightPixels) > 2160) {
            CanvasSupport(false, "canvas_4k_limit", "Decoder capability check skipped: canvas exceeds enlargement limit")
        } else decoderCanvasSupport(display)

    private fun decoderCanvasSupport(display: AirPlayDisplayConfig): CanvasSupport = try {
        val mime = if (hevcEnabled) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        // Match MediaCodec.createDecoderByType's first suitable decoder; do not silently force
        // an enlarged stream through a software decoder on a slower head unit.
        val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
            !it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) }
        }
        if (decoder == null) {
            CanvasSupport(false, "no_decoder", "Decoder capability mime=$mime result=no_decoder")
        } else {
            val hardware = if (Build.VERSION.SDK_INT >= 29) decoder.isHardwareAccelerated
                else !decoder.name.startsWith("OMX.google.") && !decoder.name.startsWith("c2.android.")
            val video = decoder.getCapabilitiesForType(mime).videoCapabilities
            val sizeSupported = video?.isSizeSupported(display.widthPixels, display.heightPixels) == true
            val rateSupported = sizeSupported && video?.areSizeAndRateSupported(
                display.widthPixels, display.heightPixels, display.fps.toDouble()) == true
            val reason = when {
                !hardware -> "software_decoder"
                hevcEnabled && hevcSoftwareDecoderEnabled -> "software_hevc_selected"
                video == null -> "no_video_capabilities"
                !sizeSupported -> "canvas_dimensions_unsupported"
                !rateSupported -> "frame_rate_unsupported"
                else -> "supported"
            }
            CanvasSupport(reason == "supported", reason,
                "Decoder capability codec=${decoder.name} mime=$mime hardware=$hardware " +
                    "sizeSupported=$sizeSupported rateSupported=$rateSupported " +
                    "widths=${video?.supportedWidths} heights=${video?.supportedHeights} " +
                    "alignment=${video?.widthAlignment}x${video?.heightAlignment} " +
                    "fpsRange=${video?.supportedFrameRates} result=$reason")
        }
    } catch (error: Exception) {
        CanvasSupport(false, "capability_query_${error.javaClass.simpleName}",
            "Decoder capability query failed error=${error.javaClass.simpleName}")
    }

    private fun createAirPlayConfig(size: DisplaySize): AirPlayConfig {
        // The home settings page can change the name while this host stays alive.
        if (!menuOpen) oemLabel = AirPlayPersistence.loadOemLabel(this)
        val alignedSize = evenDisplaySize(size)
        val physical = resolvePhysicalSize(alignedSize)
        val knobPrimary = AndroidTvInputMode.shouldUseKnobAsPrimaryInput(this)
        val baseDisplay = AirPlayDisplayConfig(
            widthPixels = alignedSize.width,
            heightPixels = alignedSize.height,
            widthPhysicalMm = physical.widthMm,
            heightPhysicalMm = physical.heightMm,
            fps = fps,
            // Tell CarPlay to use its native knob/focus model on Android TV and other non-touch
            // hosts. Touch-capable head units remain touchscreen-primary.
            primaryInputDevice = if (knobPrimary) 3 else 1,
        )
        appendLog(
            "CarPlay primary input=${if (knobPrimary) "knob" else "touch"} " +
                "tv=${AndroidTvInputMode.isTelevision(this)} " +
                "touchscreen=${resources.configuration.touchscreen}",
        )
        val requestedResolutionPercent = displayScalePercent
        val requestedResolutionDisplay = CarPlayDisplayScale.applyPercent(baseDisplay, requestedResolutionPercent)
        var resolutionDisplay = requestedResolutionDisplay
        val requestedPercent = uiScalePercent
        var scaledDisplay = CarPlayUiScale.apply(resolutionDisplay, uiScalePercent)
        val candidate = scaledDisplay
        var support = when {
            uiScalePercent < CarPlayUiScale.DEFAULT && scaledDisplay === resolutionDisplay ->
                CanvasSupport(false, "canvas_4k_limit", "Decoder capability check skipped: canvas exceeds enlargement limit")
            uiScalePercent < CarPlayUiScale.DEFAULT || scaledDisplay.widthPixels > baseDisplay.widthPixels ||
                scaledDisplay.heightPixels > baseDisplay.heightPixels -> largerCanvasSupport(scaledDisplay)
            else -> CanvasSupport(true, "not_enlarging", "Decoder capability enlargement check not required")
        }
        var smallerUiFallback = false
        var resolutionFallback = false
        if (!support.supported && uiScalePercent < CarPlayUiScale.DEFAULT) {
            val failedCanvas = support
            smallerUiFallback = true
            uiScalePercent = CarPlayUiScale.DEFAULT
            AirPlayPersistence.saveUiScalePercent(this, uiScalePercent)
            scaledDisplay = resolutionDisplay
            appendLog("Larger CarPlay canvas unavailable reason=${failedCanvas.reason}; using Default icon and text size")
            // Removing the smaller-controls enlargement may leave a separately enlarged resolution.
            if (displayScalePercent > 100) {
                val resolutionSupport = largerCanvasSupport(scaledDisplay)
                support = resolutionSupport.copy(
                    reason = if (resolutionSupport.supported) failedCanvas.reason else resolutionSupport.reason,
                    details = "${failedCanvas.details}\n${resolutionSupport.details}",
                )
            }
        }
        if (!support.supported && displayScalePercent > 100) {
            resolutionFallback = true
            displayScalePercent = 100
            displayScaleTenths = CarPlayDisplayScale.DEFAULT_TENTHS
            AirPlayPersistence.saveDisplayScalePercent(this, displayScalePercent)
            AirPlayPersistence.saveDisplayScaleTenths(this, displayScaleTenths)
            resolutionDisplay = baseDisplay
            scaledDisplay = CarPlayUiScale.apply(resolutionDisplay, uiScalePercent)
            appendLog("Enlarged CarPlay resolution unavailable reason=${support.reason}; using 100%")
        }
        if (smallerUiFallback || resolutionFallback) {
            runOnUiThread {
                android.widget.Toast.makeText(this,
                    getString(if (resolutionFallback) R.string.resolution_canvas_unsupported
                        else R.string.this_head_unit_cannot_use_the_smaller_size_at_this_resolut),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
        appendLog("CarPlay size=${CarPlayUiScale.label(uiScalePercent)} canvas=${scaledDisplay.widthPixels}x${scaledDisplay.heightPixels}")
        val nativeMasks = blackCornerRadiusDp == CarPlayBlackCornerOverlay.IPHONE_MASK
        val disableSafeArea = mainDisplayDisableSafeArea || nativeMasks
        val savedSafeArea = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height)
        val fittedSafeArea = if (savedSafeArea == null && !disableSafeArea) fittedSafeArea(size) else null
        if (fittedSafeArea != null) {
            appendLog("Safe area fitted to the notch and rounded corners: ${fittedSafeArea.width}x${fittedSafeArea.height} " +
                "at (${fittedSafeArea.left}, ${fittedSafeArea.top}) in ${size.width}x${size.height}")
        }
        val display = scaledDisplay.copy(
            safeArea = if (disableSafeArea) null else AirPlaySafeArea.toInsets(
                mapping = savedSafeArea ?: fittedSafeArea,
                activityWidthPixels = size.width,
                activityHeightPixels = size.height,
                displayWidthPixels = scaledDisplay.widthPixels,
                displayHeightPixels = scaledDisplay.heightPixels,
            ),
            safeAreaDrawOutside = if (nativeMasks) false else safeAreaDrawOutside,
            mainDisplayCornerMasks = if (disableSafeArea) true else null,
            mainDisplayDisableSafeArea = disableSafeArea,
            useIphoneCornerMask = nativeMasks,
        )
        // A fixed dock, split-screen support or a turning screen declares several areas the car switches
        // between live. A session that starts in split screen sizes its canvas to that window, so it keeps
        // the plain canvas and one area for it.
        val inSplitScreen = isMultiWindowActive()
        displayTransitions = DisplayTransitionSettings.enabled(this)
        if (displayTransitions) appendLog("Display transitions (experimental) on: waiting screen, split sizes, window-change still")
        val dock = CarPlayDock.load(this).also { sessionDock = it }
        // The whole screen and CarPlay's full window in each orientation: the system bars take their
        // place in both, so a remembered split window is sized against the window of its orientation.
        val screen = android.util.DisplayMetrics().also { windowManager.defaultDisplay.getRealMetrics(it) }
        val screenLong = maxOf(screen.widthPixels, screen.heightPixels)
        val screenShort = minOf(screen.widthPixels, screen.heightPixels)
        val (landscapeWindow, portraitWindow) = CarPlayRotation.turnedWindows(size.width, size.height,
            screen.widthPixels, screen.heightPixels)
        // Before DiPlay has seen a split window, expect one from the screen, its bars and Android's divider.
        val statusBar = systemDimension("status_bar_height")
        val navigationBar = systemDimension("navigation_bar_height")
        val divider = (systemDimension("docked_stack_divider_thickness") -
            2 * systemDimension("docked_stack_divider_insets")).coerceAtLeast(0)
        val splitWindow: (Boolean) -> Pair<Float, Float>? = { portrait ->
            if (SplitScreenSettings.enabled(this) && !inSplitScreen) {
                val window = if (portrait) portraitWindow else landscapeWindow
                val expected = SplitScreenSettings.expectedWindow(portrait, screenLong, screenShort,
                    statusBar, navigationBar, divider)
                SplitScreenSettings.ofWindow(SplitScreenSettings.window(this, portrait, expected),
                    if (portrait) screenShort else screenLong, if (portrait) screenLong else screenShort,
                    window.first, window.second)
            } else null
        }
        // With the display transitions on, the split sizes seen before are declared too (three per orientation).
        val splitHistory: (Boolean) -> List<Pair<Float, Float>> = { portrait ->
            if (!displayTransitions || !SplitScreenSettings.enabled(this) || inSplitScreen) emptyList() else {
                val window = if (portrait) portraitWindow else landscapeWindow
                SplitScreenSettings.history(this, portrait).map {
                    SplitScreenSettings.ofWindow(it, if (portrait) screenShort else screenLong,
                        if (portrait) screenLong else screenShort, window.first, window.second)
                }
            }
        }
        val longPixels = maxOf(display.widthPixels, display.heightPixels)
        val square = if (CarPlayRotation.enabled(this) && !inSplitScreen) {
            CarPlayRotation.squareSide(longPixels, CarPlayRotation.picture(this), hevcEnabled, hevcSoftwareDecoderEnabled)
        } else null
        val canvas = if (square == null) display else {
            // The square is drawn across the screen's long side whatever its pixel count, so it reports that
            // side's real length: CarPlay then sizes its UI for the real screen, and a smaller square (the
            // smoother picture) only lowers the resolution, not the scale. It has no room for the custom
            // safe area.
            val squareMm = if (display.widthPixels >= display.heightPixels) display.widthPhysicalMm else display.heightPhysicalMm
            display.copy(widthPixels = square, heightPixels = square, widthPhysicalMm = squareMm,
                heightPhysicalMm = squareMm, viewArea = null, safeArea = null)
        }
        val viewAreas = if (square == null) {
            CarPlayViewAreas.build(display.widthPixels, display.heightPixels, listOf(
                CarPlayViewAreas.Screen(display.widthPixels, display.heightPixels, portrait = display.heightPixels > display.widthPixels),
            ), dock, splitWindow, startPortrait = display.heightPixels > display.widthPixels,
                sidePanel = SidePanelSettings.enabled(this), rightHandDrive = rightHandDrive,
                splitWindowHistory = splitHistory)
        } else {
            val (landscape, portrait) = CarPlayRotation.turningAreas(square, size.width, size.height,
                screen.widthPixels, screen.heightPixels)
            CarPlayViewAreas.build(square, square, listOf(
                CarPlayViewAreas.Screen(landscape.first, landscape.second, portrait = false),
                CarPlayViewAreas.Screen(portrait.first, portrait.second, portrait = true),
            ), dock, splitWindow, startPortrait = size.height > size.width, sidePanel = SidePanelSettings.enabled(this),
                rightHandDrive = rightHandDrive, splitWindowHistory = splitHistory)
        }
        pendingViewAreas = viewAreas
        val declared = if (viewAreas == null) canvas else canvas.copy(viewAreas = viewAreas.areas, initialViewArea = viewAreas.current)
        if (square != null) appendLog("Turning screen: square canvas ${square}x$square, areas ${viewAreas?.areas}")
        if (SplitScreenSettings.enabled(this) && !inSplitScreen) {
            appendLog("Split screen expected from status bar=$statusBar navigation bar=$navigationBar divider=$divider px")
        }
        val requestSummary = "Display request selected=${CarPlayUiScale.label(requestedPercent)} percent=$requestedPercent " +
            "surface=${size.width}x${size.height} resolution=${requestedResolutionPercent}% " +
            "base=${requestedResolutionDisplay.widthPixels}x${requestedResolutionDisplay.heightPixels} " +
            "candidate=${candidate.widthPixels}x${candidate.heightPixels} fps=$fps " +
            "codec=${if (hevcEnabled) "HEVC" else "H.264"} softwareHevc=$hevcSoftwareDecoderEnabled"
        val effectiveSummary = "Display effective percent=$uiScalePercent resolution=${displayScalePercent}% " +
            "canvas=${display.widthPixels}x${display.heightPixels} decision=${support.reason} " +
            "physical=${physical.widthMm}x${physical.heightMm}mm safeArea=${display.safeArea} " +
            "drawOutside=${display.safeAreaDrawOutside}"
        displayDiagnosticAttempt = DisplayDiagnosticSnapshot.begin(this, requestSummary, support.details, effectiveSummary)
        appendLog(requestSummary)
        appendLog(support.details)
        appendLog(effectiveSummary)
        val carBluetoothAudio = AirPlayPersistence.loadCarBluetoothAudio(this)
        if (carBluetoothAudio) logCarBluetoothAudio()
        // Settings → Advanced → Connection (experimental). A report must show that the listener ran with the limits.
        val limitControlConnections = AirPlayPersistence.loadLimitControlConnections(this)
        if (limitControlConnections) appendLog("AirPlay connection limits: on (limit_control_connections=true)")
        appendLog(MusicOutputDiagnostics.read(AirPlayPersistence.loadMediaAudioChannel(this))
            .summary(audioOffered = !carBluetoothAudio))
        return AirPlayConfig(
            deviceName = "DiPlay",
            deviceId = DiPlayBootstrap.deviceId(airPlayIdentity),
            btMac = DiPlayBluetooth.localAddress(this) ?: DiPlayBootstrap.deviceId(airPlayIdentity),
            sourceVersion = "950.7.1",
            main = declared,
            cluster = clusterDisplayConfig(),
            rightHandDrive = rightHandDrive,
            hevc = hevcEnabled,
            microphone = microphoneAvailable,
            microphoneOpus = com.shilapi.xcertplay.media.OpusEncoderSupport.isAvailable(),
            manufacturer = normalizedManufacturer(),
            model = normalizedModel(),
            oemLabel = oemLabel,
            icons = listOf(loadAirPlayIcon()),
            videoInCar = com.shilapi.xcertplay.hud.BydOutputSettings.videoWhileParkedActive(this),
            mainBufferedAudio = AirPlayPersistence.loadMainBufferedAudio(this),
            speechWithout8And16Khz = AirPlayPersistence.loadSpeechWithout8And16Khz(this),
            callAtCallRate = AirPlayPersistence.loadCallAtCallRate(this),
            declareAutomaticAppearance = AirPlayPersistence.loadDeclareAutomaticAppearance(this),
            disableAudioOutput = carBluetoothAudio,
            mediaOverBluetooth = AirPlayPersistence.loadMediaOverBluetooth(this),
            mediaSeekKeys = AirPlayPersistence.loadWheelLongPressSeek(this),
            limitControlConnections = limitControlConnections,
        )
    }

    /** Car Bluetooth audio: shows whether the iPhone keeps A2DP/HFP with the car now and once CarPlay runs (#1222). */
    private fun logCarBluetoothAudio() {
        appendLog("Car Bluetooth audio: on; CarPlay audio not offered")
        val adapter = runCatching { getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: android.bluetooth.BluetoothAdapter.getDefaultAdapter() }.getOrNull()
            ?: return appendLog("Car Bluetooth audio: no Bluetooth adapter")
        val probe = CarBluetoothAudioProbe(
            connectionState = adapter::getProfileConnectionState,
            requestProxy = { profile, listener -> adapter.getProfileProxy(applicationContext, listener, profile) },
            closeProxy = adapter::closeProfileProxy,
            after = { delayMillis, action -> mainHandler.postDelayed(action, delayMillis) },
            log = ::appendLog,
        )
        probe.probe("start")
        mainHandler.postDelayed({ if (!isDestroyed) probe.probe("after30s") }, 30_000L)
    }

    private fun loadAirPlayIcon(): AirPlayIcon {
        awaitMenuIconChange()
        val customBytes = try {
            AirPlayPersistence.loadCustomAirPlayIconFile(this)?.readBytes()
        } catch (_: Exception) {
            null
        }
        if (customBytes != null) {
            decodeAirPlayIcon(customBytes)?.let { return it }
            AirPlayPersistence.clearCustomAirPlayIcon(this)
        }
        return decodeAirPlayIcon(defaultAirPlayIconBytes())
            ?: throw IllegalStateException("Packaged AirPlay icon is invalid")
    }

    private fun decodeAirPlayIcon(encoded: ByteArray): AirPlayIcon? {
        val (size, bytes) = AirPlayIconSizing.fit(encoded) ?: return null
        if (bytes !== encoded) appendLog("CarPlay car-button icon resized bytes=${encoded.size}->${bytes.size} pixels=$size")
        return AirPlayIcon(size, size, bytes)
    }

    private fun defaultAirPlayIconBytes(): ByteArray =
        // Shown in CarPlay's app list as the "back to the car" button.
        resources.openRawResource(
            CarBrandBadge.fromKey(AirPlayPersistence.loadCarBrand(this)).iconRawRes,
        ).use { it.readBytes() }

    /** Decodes the icon on [iconExecutor] at about the preview's size and shows it when ready. */
    private fun updateAirPlayIconPreview() {
        val preview = iconPreviewView ?: return
        val generation = ++iconPreviewGeneration
        val targetPixels = dp(ICON_PREVIEW_DP)
        val customIcon = settingsBaseline?.customIcon
        // Without a custom image the preview is the badge preset that is sent to the iPhone.
        val badge = CarBrandBadge.fromKey(AirPlayPersistence.loadCarBrand(this))
        runIconIo {
            var customBitmap: Bitmap? = null
            val custom = AirPlayPersistence.loadCustomAirPlayIconFile(this)
            if (custom != null) {
                customBitmap = decodeIconPreview(targetPixels) { options ->
                    BitmapFactory.decodeFile(custom.absolutePath, options)
                }
                if (customBitmap == null) {
                    customIcon?.retainOriginal()
                    AirPlayPersistence.clearCustomAirPlayIcon(this)
                }
            }
            // A raw resource, so decode the stream: decodeResource would scale it up to the screen density.
            val bitmap = customBitmap ?: decodeIconPreview(targetPixels) { options ->
                resources.openRawResource(badge.iconRawRes).use { BitmapFactory.decodeStream(it, null, options) }
            }
            val isCustom = customBitmap != null
            mainHandler.post {
                if (isDestroyed || generation != iconPreviewGeneration || iconPreviewView !== preview) return@post
                preview.setImageBitmap(bitmap)
                // Share the exact settings-vehicle wording: "Custom icon", else the badge's own label.
                iconStatusView?.text =
                    if (isCustom) getString(R.string.car_button_icon_custom) else getString(badge.labelRes)
            }
        }
    }

    private fun decodeIconPreview(targetPixels: Int, decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return decode(BitmapFactory.Options().apply {
            inSampleSize = AirPlayIconSizing.previewSampleSize(bounds.outWidth, bounds.outHeight, targetPixels)
        })
    }

    private fun currentActivitySize(): DisplaySize? {
        val view = videoView
        if (view != null && view.width > 0 && view.height > 0) {
            return DisplaySize(view.width, view.height)
        }
        return activeDisplaySize
    }

    private fun resolvePhysicalSize(size: DisplaySize): AirPlayPhysicalSizeMm =
        AirPlayDisplaySettings.resolvePhysicalSizeMm(
            currentWidthPixels = size.width,
            currentHeightPixels = size.height,
            maximumWidthPixels = maxOf(maximumDetectedWidthPixels, size.width),
            maximumHeightPixels = maxOf(maximumDetectedHeightPixels, size.height),
            referenceMillimeters = widthPhysicalMm,
            basis = physicalSizeBasis,
        )

    private fun safeAreaSummary(): String {
        if (mainDisplayDisableSafeArea) {
            return getString(R.string.safe_area_disabled_rect_fill_summary)
        }
        val size = currentActivitySize() ?: return getString(R.string.safe_area_waiting_for_activity_size)
        val mapping = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height)
        val fitted = if (mapping == null) fittedSafeArea(size) else null
        return if (fitted != null) {
            getString(
                R.string.settings_safe_area_fitted_summary,
                fitted.width, fitted.height, fitted.left, fitted.top, size.width, size.height,
            )
        } else if (mapping == null) {
            "${getString(R.string.safe_area_full_screen_at)}${size.width} x ${size.height}"
        } else {
            getString(
                R.string.safe_area_mapping_summary,
                mapping.width, mapping.height, mapping.left, mapping.top, size.width, size.height,
            )
        }
    }

    /**
     * With Settings → Display → Fit around notch and rounded corners on, the safe area of the video view
     * at [size] clear of them; null when it is off, the iPhone corner mask omits the safe area, the view has
     * another size or nothing is in the way.
     */
    private fun fittedSafeArea(size: DisplaySize): SafeAreaRect? {
        if (!fitsScreenShape()) return null
        val view = videoView ?: return null
        if (view.width != size.width || view.height != size.height) return null
        val shape = AndroidScreenShape.over(view) ?: return null
        return ScreenShapeSafeArea.fit(shape, size.width, size.height)
    }

    /** Square corners and the iPhone corner mask send CarPlay no safe area, so they turn the fit off. */
    private fun fitsScreenShape(): Boolean = AirPlayPersistence.loadFitScreenShape(this) &&
        !mainDisplayDisableSafeArea && blackCornerRadiusDp != CarPlayBlackCornerOverlay.IPHONE_MASK

    /** Like the bar switches, the menu moves the window at once, so Save reconnects once at the new size. */
    private fun refreshWindowIfFitChanged(fitBefore: Boolean) {
        if (fitsScreenShape() == fitBefore) return
        applyFullscreenMode()
        refreshDisplaySizeAfterLayout()
    }

    private fun updateSafeAreaSummary() {
        safeAreaSummaryView?.text = safeAreaSummary()
    }

    private fun openSafeAreaEditor() {
        val size = currentActivitySize()
        if (size == null) {
            appendLog("Safe area editor is unavailable before display layout")
            return
        }
        val editorView = safeAreaEditorView ?: return
        val initial = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height)
            ?: fittedSafeArea(size)
            ?: AirPlaySafeArea.default(size.width, size.height)
        safeAreaEditSize = size
        safeAreaEditorActive = true
        // Keep the current activity size; changing system bars here would remap the safe area.
        settingsMenu?.visibility = View.GONE
        safeAreaEditor?.visibility = View.VISIBLE
        editorView.setRect(initial, size.width, size.height)
        appendLog(
            "Safe area editor opened for ${size.width}x${size.height}; " +
                "drag the four boundaries",
        )
    }

    private fun closeSafeAreaEditor() {
        if (!safeAreaEditorActive) return
        safeAreaEditorActive = false
        safeAreaEditSize = null
        safeAreaEditor?.visibility = View.GONE
        settingsMenu?.visibility = View.VISIBLE
        updateSafeAreaSummary()
        updateResolutionMenu()
        appendLog("Safe area editor closed")
    }

    private fun saveSafeAreaEditor() {
        val size = safeAreaEditSize ?: currentActivitySize() ?: return
        val rect = safeAreaEditorView?.currentRectForSource() ?: return
        rememberSafeAreaBeforeEdit(size)
        AirPlayPersistence.saveSafeAreaRect(this, size.width, size.height, rect)
        appendLog(
            "Safe area saved for ${size.width}x${size.height}: " +
                "${rect.width}x${rect.height} at (${rect.left}, ${rect.top})",
        )
        closeSafeAreaEditor()
    }

    private fun resetSafeAreaForCurrentSize() {
        val size = currentActivitySize()
        if (size == null) {
            appendLog("Safe area reset is unavailable before display layout")
            return
        }
        rememberSafeAreaBeforeEdit(size)
        AirPlayPersistence.clearSafeAreaRect(this, size.width, size.height)
        updateSafeAreaSummary()
        updateResolutionMenu()
        appendLog("Safe area reset to full screen for ${size.width}x${size.height}")
    }

    private fun rememberSafeAreaBeforeEdit(size: DisplaySize) {
        val baseline = settingsBaseline ?: return
        if (!baseline.safeAreaRects.containsKey(size)) {
            baseline.safeAreaRects[size] = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height)
        }
    }

    private fun refreshDisplaySizeAfterLayout() {
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    private fun normalizedManufacturer(): String =
        manufacturer.trim().ifBlank { AirPlayPersistence.DEFAULT_MANUFACTURER }

    private fun normalizedModel(): String =
        model.trim().ifBlank { AirPlayPersistence.DEFAULT_MODEL }

    private fun createMediaSink(
        videoWidth: Int,
        videoHeight: Int,
        controllerGeneration: Int,
    ): AndroidMediaSink {
        // Capture this session's log: late decoder shutdown must not write into a new session.
        val diagnosticLog = sessionLog
        return AndroidMediaSink(
            surface = null,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            preferSoftwareHevcDecoder = hevcSoftwareDecoderEnabled,
            advancedAudioChannelMapping = advancedAudioChannelMapping,
            audioFocusEnabled = AirPlayPersistence.loadAudioFocusEnabled(this),
            audioFocusAutoYield = AirPlayPersistence.loadAudioFocusAutoYield(this),
            mediaChannel = AirPlayPersistence.loadMediaAudioChannel(this),
            navigationChannel = AirPlayPersistence.loadNavigationAudioChannel(this),
            navigationAttenuationDb = AirPlayPersistence.loadNavigationAudioAttenuationDb(this),
            callAttenuationDb = AirPlayPersistence.loadCallAudioAttenuationDb(this),
            context = this,
            navigationStreamType = navigationStreamType,
            onScreenStreamActiveChanged = { type, active ->
                onScreenStreamStateChanged(controllerGeneration, type, active)
            },
            mediaBufferMillis = AirPlayPersistence.loadMediaBufferMillis(this, wireless = wirelessEnabled),
            callBufferMillis = MediaAudioBuffer.callMillis(wireless = wirelessEnabled),
            onAudioDiagnostic = { message ->
                if (message.startsWith("Microphone: ")) {
                    AsyncDiagnosticLog.append(diagnosticLog, message)
                } else {
                    diagnosticLog?.append(formattedLogLine(message, System.currentTimeMillis()))
                }
            },
            onMediaAudioChanged = CarPlayMediaKeys::onMediaAudioChanged,
            callEchoCancellation = AirPlayPersistence.loadCallEchoCancellation(this),
            callVoiceFilter = AirPlayPersistence.loadCallVoiceFilter(this),
            callSpeakerphone = { AirPlayPersistence.loadCallSpeakerphone(this) },
            callMediaOutput = { AirPlayPersistence.loadCallMediaOutput(this) },
            // Only a SurfaceView honours release timestamps; smooth video always selects one.
            videoPacingDelayMillis = if (smoothVideo) smoothVideoDelayMillis(fps) else 0,
            mainVideoFrameRate = fps,
            vendorLowLatencyDecoder = AirPlayPersistence.loadLowLatencyDecoder(this),
            mtkDecoderTuningEnabled = AirPlayPersistence.loadMtkDecoderTuning(this),
            navigationPromptAudioFocus = AirPlayPersistence.loadNavigationPromptAudioFocus(this),
            videoLifecycleGuardEnabled = AirPlayPersistence.loadVideoLifecycleGuard(this),
            // Hide the waiting page only for the current output version, checked again once queued on the UI thread.
            onScreenFirstFrame = { type, token ->
                runOnUiThread {
                    if (controllerGeneration == restartGeneration && !shuttingDown.get() &&
                        type in activeScreenStreamTypes && sink?.isCurrentVideoFrame(type, token) == true) {
                        if (type == SCREEN_TYPE_MAIN) projectionWaiting?.presented()
                        if (type == SCREEN_TYPE_ALT) {
                            ClusterActivityOutput.frameRendered()
                            (clusterLayers.values + listOfNotNull(clusterPresentation)).distinct().forEach { it.frameRendered() }
                        }
                    }
                }
            },
        )
    }

    private fun createMediaEngine(sink: AndroidMediaSink): CarPlayMediaEngine =
        CarPlayMediaEngine(
            sink = sink,
            microphoneEnabled = microphoneAvailable,
            audioCaptureDirectory = audioCaptureDirectory(),
            mediaOverBluetooth = AirPlayPersistence.loadMediaOverBluetooth(this),
        )

    private fun createSessionListener(controllerGeneration: Int): AirPlaySessionListener =
        object : AirPlaySessionListener {
            private val diagnosticLog = sessionLog

            override fun onCornerMask(session: AirPlaySession, png: ByteArray, displayWidth: Int) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration || shuttingDown.get() ||
                        blackCornerRadiusDp != CarPlayBlackCornerOverlay.IPHONE_MASK) return@runOnUiThread
                    val active = activeAirPlaySession
                    if (active != null && active !== session) return@runOnUiThread
                    pendingIphoneCornerMask = session to (png to displayWidth)
                    if (active === session) installIphoneCornerMask(session, png, displayWidth)
                }
            }

            override fun onSessionActive(session: AirPlaySession) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration) {
                        return@runOnUiThread
                    }
                    activeAirPlaySession = session
                    if (!session.hasRenderedMainFrame) clusterSurface?.let { sink?.clearSurface(SCREEN_TYPE_ALT, it) }
                    val pending = pendingIphoneCornerMask
                    if (pending?.first === session) {
                        installIphoneCornerMask(session, pending.second.first, pending.second.second)
                    } else clearIphoneCornerMask()
                    CarPlayBackgroundSession.active = true
                    LastConnectionProblem.clear(this@CarPlayHostActivity)
                    showConnectionHelp(null)
                    callPopupSessionReady = true
                    updateCallPopupGuard()
                    reconnectAttempts = 0
                    logThemeState(ThemeModeDiagnostics.Source.SESSION_ACTIVE, resources.configuration)
                    syncAirPlayDarkMode(ThemeModeDiagnostics.Source.SESSION_ACTIVE)
                    ensureClusterPresentation()
                    // A monitor result may arrive after the stream geometry was requested.
                    applyClusterTurnOverlay()
                    if (AirPlayPersistence.loadClusterSmallWindowMode(this@CarPlayHostActivity) == CLUSTER_SMALL_WINDOW_AUTO &&
                        requestedSmallWindowForStream != null &&
                        requestedSmallWindowForStream != smallWindowActive()) {
                        if (menuOpen) recoveryPendingAfterMenu = true
                        else reconnectAfterLoss("Cluster small-window navi ${if (smallWindowActive()) "on" else "off"}")
                    }
                    if (menuOpen) return@runOnUiThread
                    appendLog("AirPlay session active")
                }
            }

            override fun onVideoFrameRendered(session: AirPlaySession) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration || activeAirPlaySession !== session || shuttingDown.get()) return@runOnUiThread
                    val firstFrame = startupRetryBudget.firstFrame(session, android.os.SystemClock.elapsedRealtime())
                    if (firstFrame) appendLog("Main video first frame rendered; cluster output may start")
                    ensureClusterPresentation()
                    if (!firstFrame) return@runOnUiThread
                    mainHandler.postDelayed({
                        if (controllerGeneration == restartGeneration && activeAirPlaySession === session &&
                            !shuttingDown.get() && CarPlayBackgroundSession.isOwner(this@CarPlayHostActivity) &&
                            startupRetryBudget.resetIfStable(session, android.os.SystemClock.elapsedRealtime())) {
                            appendLog("wireless startup retry budget reset after stable video session")
                        }
                    }, WirelessStartupPolicy.STABLE_SESSION_MILLIS)
                }
            }

            override fun onSessionEnded(session: AirPlaySession) {
                runOnUiThread {
                    val active = activeAirPlaySession
                    if (active != null && active !== session) {
                        // 探针或非活动握手结束时，保留当前播放会话。
                        appendLog("Non-active AirPlay connection ended; keeping the live session")
                        return@runOnUiThread
                    }
                    if (controllerGeneration != restartGeneration || startupRetryStopped) return@runOnUiThread
                    startupRetryBudget.disconnected()
                    activeAirPlaySession = null
                    clusterSurface?.let { sink?.clearSurface(SCREEN_TYPE_ALT, it) }
                    clearIphoneCornerMask()
                    CarPlayBackgroundSession.active = false
                    callPopupSessionReady = false
                    updateCallPopupGuard()
                    if (menuOpen) {
                        recoveryPendingAfterMenu = true
                        return@runOnUiThread
                    }
                    activeScreenStreamTypes.clear()
                    ClusterActivityOutput.setStreamActive(false)
                    setConnectionStage(R.string.carplay_session_ended_reconnecting)
                    appendLog("AirPlay session ended; reconnecting from scratch")
                    reconnectAfterLoss("AirPlay session ended")
                }
            }

            override fun onTransportError(message: String) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration || startupRetryStopped) return@runOnUiThread
                    callPopupSessionReady = false
                    updateCallPopupGuard()
                    startupRetryBudget.disconnected()
                    if (menuOpen) {
                        recoveryPendingAfterMenu = true
                        return@runOnUiThread
                    }
                    activeScreenStreamTypes.clear()
                    ClusterActivityOutput.setStreamActive(false)
                    setConnectionStage(R.string.transport_error_reconnecting)
                    appendLog("CarPlay transport error: $message; reconnecting from scratch")
                    reconnectAfterLoss("CarPlay transport error: $message")
                }
            }

            override val wantsTrace: Boolean get() = false

            override fun onDebugLog(message: String) {
                if (DiagnosticRedactor.redact(message) == null) return
                if (message.startsWith(CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX + " ")) {
                    // Retain old-controller teardown evidence without accepting its UI/session state, also once
                    // this screen has closed its log.
                    AsyncDiagnosticLog.append(diagnosticLog, message, afterClose = true)
                    return
                }
                runOnUiThread {
                    if (controllerGeneration != restartGeneration) {
                        return@runOnUiThread
                    }
                    DisplayDiagnosticSnapshot.record(this@CarPlayHostActivity, displayDiagnosticAttempt, message)
                    if (menuOpen) return@runOnUiThread
                    if (message.startsWith(PROTOCOL_TRACE_PREFIX)) {
                        appendFileLog(message)
                    } else {
                        appendLog(message)
                    }
                }
            }
        }

    private fun createStatusReporter(
        controllerGeneration: Int,
    ): (CarPlayStatus) -> Unit = report@{ status ->
        if (controllerGeneration != restartGeneration) return@report
        if (status is CarPlayStatus.RunningControl || status is CarPlayStatus.RunningWireless) {
            controlRunningCount++
            lossSinceControlRunning = false
        } else if (status is CarPlayStatus.Failed || status is CarPlayStatus.ControlEnded) {
            lossSinceControlRunning = true
        }
        if (status is CarPlayStatus.Failed || status is CarPlayStatus.ControlEnded) {
            callPopupSessionReady = false
            updateCallPopupGuard()
        }
        if (menuOpen) {
            if (status is CarPlayStatus.Failed) failurePendingAfterMenu = status
            return@report
        }
        updateHotspotStatus(status)
        val description = status.describe()
        val englishDescription = status.describe(englishResources)
        val knownCause = (status as? CarPlayStatus.Failed)?.knownCause
        // Once the retries stopped, a later failure of the same attempt, such as its cleanup, keeps the line saying so.
        if (!startupRetryStopped || status !is CarPlayStatus.Failed) {
            if (knownCause != null) setConnectionStage(ConnectionFailureGuidance.stage(knownCause))
            else setConnectionStage(description, englishDescription)
            stageHintView?.text = connectionStageHint(status)
            LastConnectionProblem.follow(this, status)
        }
        connectionInstructionsView?.text = connectionInstructions(status)
        // Keep the actionable tip readable while automatic retries are in progress.
        // Only a working AirPlay session, or a new failure, replaces it.
        if (status is CarPlayStatus.Failed) showConnectionHelp(status)
        when (status) {
            is CarPlayStatus.Failed -> if (status.wifiResetRequired) {
                wifiRecoveryButton?.visibility = View.VISIBLE
            } else {
                wifiRecoveryButton?.visibility = View.GONE
                if (status.startupFailure != null) {
                    if (startupFailureGeneration == controllerGeneration) return@report
                    startupFailureGeneration = controllerGeneration
                }
                reconnectAfterLoss(description, status.startupFailure, englishDescription, status.knownCause)
            }
            else -> Unit
        }
    }

    private fun adoptBackgroundSession(): Boolean {
        val snapshot = CarPlayBackgroundSession.snapshot() ?: return false
        if (snapshot.controller.isClosed()) {
            CarPlayBackgroundSession.clear(snapshot.controller)
            return false
        }
        // The sink's pacing is fixed when it is built; a session from before a Smooth video change (for
        // example one whose reconnect stopped at a prerequisite) is stopped instead of adopted. Callers
        // retry, and the next start matches this view.
        if (!backgroundSessionMatchesView(snapshot.sink.videoPacingEnabled, smoothVideo)) {
            appendLog("Background session smooth video=${snapshot.sink.videoPacingEnabled} differs from this view; " +
                "stopping it instead of adopting it")
            CarPlayBackgroundSession.stop { mainHandler.post { if (!isDestroyed) maybeStartCarPlay() } }
            return false
        }
        displayDiagnosticAttempt = DisplayDiagnosticSnapshot.currentAttempt(this)
        adbClusterConfigured = AdbClusterRouter.enabled(this) && snapshot.controller.configuredClusterSize() ==
            (DiLink4ClusterDisplay.STREAM_WIDTH to DiLink4ClusterDisplay.STREAM_HEIGHT)
        controller = snapshot.controller
        requestedSmallWindowForStream = snapshot.requestedSmallWindowForStream
        updateClusterMapShown()
        // The host that started the session closed its log; video lines now belong in this one.
        if (snapshot.controller.videoListener === CarPlayVideo) attachVideoInCar(snapshot.controller)
        sink = snapshot.sink
        sessionDisplay = snapshot.display
        // The hotspot came up under the host that started this session; the menu keeps naming it.
        CarPlayBackgroundSession.hotspotReady?.let {
            hotspotStatus = hotspotStatus.copy(ssid = it.ssid, band = it.band, channel = it.channel, backend = it.backend)
        }
        resetSidePanel()
        if (snapshot.display.viewAreas?.let { it.kindOf(it.current) == CarPlayViewAreas.Kind.SIDE_PANEL } == true) {
            // The live stream can outlast its Activity. Restore the Android view covering its
            // unused strip instead of leaving a blank third when a new host adopts the session.
            sidePanelShown = true
            // The shape the panel was opened in, so a same-shape window change keeps it (see applyViewArea).
            sidePanelOpenSplit = isMultiWindowActive()
            sidePanelOpenPortrait = snapshot.display.viewAreas?.currentPortrait == true
            sidePanel?.visibility = View.VISIBLE
            startSidePanelTyres()
            sidePanelTick.run()
            showSidePanelGripHint()
        }
        MapMirrors.reapply()
        CarPlayBackgroundSession.store(snapshot.controller, snapshot.sink, snapshot.width, snapshot.height,
            this, snapshot.display) { completion ->
            runOnUiThread {
                shutdown(false, "DiPlay disconnect", completion)
                finish()
            }
        }
        callPopupSessionReady = CarPlayBackgroundSession.callPopupReady
        updateCallPopupGuard()
        if (snapshot.width > 0 && snapshot.height > 0) {
            activeDisplaySize = DisplaySize(snapshot.width, snapshot.height)
        }
        videoView?.let { updateVideoLayout(it.width, it.height) }
        videoView?.post {
            val view = videoView ?: return@post
            if (view.width > 0 && view.height > 0) {
                scheduleDisplaySize(view.width, view.height)
            }
        }

        val generation = restartGeneration
        snapshot.controller.attachUi(
            createSessionListener(generation),
            createStatusReporter(generation),
        )
        // A new Activity adopts the running stream without another AirPlay SETUP or session-active
        // callback, so it takes the live session from the controller: day/night, the Siri key and the
        // wheel keys reach the iPhone through it. Restore iOS's captured mask when the controller still
        // owns that live session.
        activeAirPlaySession = snapshot.controller.activeAirPlaySession()
        ensureClusterPresentation()
        if (blackCornerRadiusDp == CarPlayBlackCornerOverlay.IPHONE_MASK) {
            snapshot.controller.activeIphoneCornerMask()?.let { (session, png, width) ->
                activeAirPlaySession = session
                installIphoneCornerMask(session, png, width)
            }
        }
        snapshot.sink.setScreenStreamActiveChangedListener { type, active ->
            onScreenStreamStateChanged(restartGeneration, type, active)
        }
        currentSurface?.let(::attachSurface)
        val serviceReused = snapshot.controller.hasActiveAirPlayAttachment()
        appendLog(
            if (serviceReused) {
                "Reusing existing background CarPlay service"
            } else {
                "Reusing existing background CarPlay session"
            },
        )
        setConnectionStage(
            if (serviceReused) {
                R.string.carplay_service_already_running
            } else {
                R.string.carplay_session_already_running
            },
        )
        updateDebugOverlays()
        return true
    }

    private fun startCarPlay(size: DisplaySize) {
        if (CarPlayBackgroundSession.hasSession() && !CarPlayBackgroundSession.isOwner(this)) return
        if (shuttingDown.get() || menuOpen || handshakeResetInProgress || controller != null) return
        if (!wirelessEnabled && showPendingWiredTeardown("start")) return
        // This is a new attempt: a stop left by a blocked start must not hide its failure or its end.
        startupRetryStopped = false
        startupRetryButton?.visibility = View.GONE
        val controllerGeneration = restartGeneration
        val config = createRuntimeConfig()
        val effectiveSize = if (isMultiWindowActive() && !AirPlayPersistence.loadAdaptPipResolution(this) &&
            maximumDetectedWidthPixels >= size.width && maximumDetectedHeightPixels >= size.height &&
            (maximumDetectedWidthPixels > size.width || maximumDetectedHeightPixels > size.height)) {
            DisplaySize(maximumDetectedWidthPixels, maximumDetectedHeightPixels)
        } else {
            size
        }
        val requestedConfig = createAirPlayConfig(effectiveSize)
        val airPlayConfig = requestedConfig.forTransport(config.transport == CarPlayTransport.WIRELESS)
        if (airPlayConfig.callAtCallRate != requestedConfig.callAtCallRate) {
            appendLog("Calls at the call's own rate: wired only, not offered over Wi-Fi")
        }
        val locationProvider: Iap2LocationProvider? =
            when {
                !config.locationReportingEnabled -> null
                config.identification.vehicleSpeedEnabled &&
                    !com.shilapi.xcertplay.hud.BydOutputSettings.wheelSpeedToIphoneActive(this) ->
                    // ECARX: the head unit has no GPS of its own, so only the wheel speed goes to the iPhone.
                    VehicleSpeedLocationProvider(
                        EcarxWheelSpeed.NoPosition,
                        EcarxWheelSpeed.attach(applicationContext),
                        log = ::appendLog,
                    )
                config.identification.vehicleSpeedEnabled -> VehicleSpeedLocationProvider(
                    AndroidCarPlayLocationProvider(this),
                    com.shilapi.xcertplay.hud.BydNavigationOutputs.wheelSpeed(applicationContext),
                    log = ::appendLog,
                )
                else -> AndroidCarPlayLocationProvider(this)
            }
        appendLog(
            "Starting CarPlay controller at ${size.width}x${size.height} -> " +
                "${airPlayConfig.main.widthPixels}x${airPlayConfig.main.heightPixels} " +
                "(${displayScalePercent}%) " +
                "physical=${airPlayConfig.main.widthPhysicalMm}x" +
                "${airPlayConfig.main.heightPhysicalMm}mm " +
                "video=${if (airPlayConfig.hevc) "HEVC" else "H.264"} " +
                "decoder=${if (airPlayConfig.hevc && hevcSoftwareDecoderEnabled) "software" else "hardware"} " +
                "microphone=${airPlayConfig.microphone} " +
                "location=${if (config.locationReportingEnabled) "enabled" else "disabled"}" +
                "${if (config.identification.vehicleSpeedEnabled) "+wheel-speed" else ""} " +
                "mfi=${mfiTargetLabel(config.mfiTarget)}" +
                if (config.transport == CarPlayTransport.WIRED) " usbCharging=${config.availableCurrentMilliAmps}mA" else "",
        )
        Log.i(
            TAG,
            "starting controller display=${size.width}x${size.height} " +
                "negotiated=${airPlayConfig.main.widthPixels}x${airPlayConfig.main.heightPixels} " +
                "scale=${displayScalePercent}% " +
                "hevc=${airPlayConfig.hevc} " +
                "softwareHevc=${airPlayConfig.hevc && hevcSoftwareDecoderEnabled} " +
                "microphone=${airPlayConfig.microphone} " +
                "location=${config.locationReportingEnabled} " +
                "mfi=${config.mfiTarget}",
        )
        val renderer = createMediaSink(
            videoWidth = airPlayConfig.main.widthPixels,
            videoHeight = airPlayConfig.main.heightPixels,
            controllerGeneration = controllerGeneration,
        )
        sink = renderer
        currentSurface?.let(::attachSurface)
        MapMirrors.reapply()
        val media = createMediaEngine(renderer)
        val pairings = AirPlayPersistence.loadPairings(this) { id, key ->
            AirPlayPersistence.savePairing(this, id, key)
        }
        val next = CarPlayController(
            context = this,
            config = config,
            airPlayConfig = airPlayConfig,
            identity = airPlayIdentity,
            pairings = pairings,
            listener = createSessionListener(controllerGeneration),
            media = media,
            reportStatus = createStatusReporter(controllerGeneration),
            loadPairRecord = { devicePublicKey -> AirPlayPersistence.loadLockdownRecord(this, devicePublicKey) },
            loadNewestPairRecord = { AirPlayPersistence.loadNewestLockdownRecord(this) },
            savePairRecord = { record -> AirPlayPersistence.saveLockdownRecord(this, record) },
            clearPairRecord = { devicePublicKey -> AirPlayPersistence.clearLockdownRecord(this, devicePublicKey) },
            locationProvider = locationProvider,
            vehicleStatusProvider = if (com.shilapi.xcertplay.hud.BydOutputSettings.batteryToIphoneActive(this)) {
                com.shilapi.xcertplay.hud.BydNavigationOutputs.batteryStatus(applicationContext)
            } else {
                null
            },
        )
        controller = next
        resetSidePanel() // a new session starts without the side panel
        updateClusterMapShown()
        // Capture this session's log, as the sink's diagnostics do.
        val mediaKeysLog = sessionLog
        CarPlayMediaKeys.attach(this, next) { line -> AsyncDiagnosticLog.append(mediaKeysLog, line) }
        if (airPlayConfig.videoInCar) attachVideoInCar(next)
        val display = CarPlaySessionDisplay(
            airPlayConfig.main.widthPixels, airPlayConfig.main.heightPixels,
            displayRotation(), hideTopBar, hideBottomBar, effectiveSize.width, effectiveSize.height,
            viewAreas = pendingViewAreas,
            statusBarShown = statusBarShown(),
        )
        sessionDisplay = display
        videoView?.let { updateVideoLayout(it.width, it.height) }
        CarPlayBackgroundSession.store(next, renderer, size.width, size.height, this, display) { completion ->
            runOnUiThread {
                shutdown(terminateProcess = false, reason = "DiPlay disconnect", completion = completion)
                finish()
            }
        }
        try {
            ContextCompat.startForegroundService(this, Intent(this, DiPlaySessionService::class.java))
            next.start()
        } catch (error: RuntimeException) {
            appendLog("Connection could not start: ${error.javaClass.simpleName}")
            shutdown(false, "foreground service could not start")
            setConnectionStage(R.string.could_not_start_carplay_return_to_diplay_and_check_app_per)
        }
    }

    private fun refreshConfiguration(
        newConfig: Configuration = resources.configuration,
        source: ThemeModeDiagnostics.Source,
    ) {
        if (lastConfiguration == newConfig) {
            logThemeState(source, newConfig)
            return
        }
        // resources.configuration is mutated in place, so keep a copy to compare against.
        lastConfiguration = Configuration(newConfig)
        nightModeDiagnosticSource = source
        try {
            nightModeOrNull(newConfig.uiMode)?.let { nightModeController.systemChanged(it) }
        } finally {
            nightModeDiagnosticSource = ThemeModeDiagnostics.Source.CARPLAY_MODE
        }
        logThemeState(source, newConfig)
    }

    private fun logThemeState(source: ThemeModeDiagnostics.Source, configuration: Configuration) {
        themeDiagnostics.observe(
            source, configuration.uiMode, darkMode, activeAirPlaySession != null, SystemClock.elapsedRealtime(),
        )?.let(::appendLog)
    }

    private fun syncAirPlayDarkMode(source: ThemeModeDiagnostics.Source) {
        val session = activeAirPlaySession
        val night = darkMode
        if (session == null) {
            appendLog("THEME_DIAGNOSTIC request source=${source.label} applied=${if (night) "dark" else "light"} sessionActive=false")
            return
        }
        airPlayCommandExecutor.execute {
            try {
                val sent = session.setNightMode(night)
                // A successful write does not prove the iPhone changed its appearance.
                appendLog(
                    "THEME_DIAGNOSTIC send source=${source.label} applied=${if (night) "dark" else "light"} commandWritten=$sent",
                )
                Log.i(
                    TAG,
                    "AirPlay dark mode=${if (night) "dark" else "light"} eventChannelReady=$sent",
                )
            } catch (error: Throwable) {
                val failureClass = error.javaClass.simpleName.take(64)
                    .filter { it.isLetterOrDigit() || it == '_' || it == '$' }
                    .ifEmpty { "unknown" }
                appendLog("THEME_DIAGNOSTIC send source=${source.label} failureClass=$failureClass")
                Log.w(TAG, "Could not send AirPlay dark mode update", error)
            }
        }
    }

    private fun audioCaptureDirectory(): File? {
        if (!File(filesDir, AUDIO_CAPTURE_MARKER).isFile) return null
        return File(filesDir, AUDIO_CAPTURE_DIRECTORY)
    }

    private fun scheduleDisplaySize(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || shuttingDown.get()) return
        val size = DisplaySize(width, height)
        if (size == pendingDisplaySize) return
        mainHandler.removeCallbacks(applyDisplaySize)
        if (size == activeDisplaySize && !displayLayoutChanged()) {
            pendingDisplaySize = null
            // A rotation back can cancel the last pending resize after teardown has finished.
            maybeStartCarPlay()
            return
        }
        // Only another size cancels a pending split-size save; the same size again (onResume posts one) keeps it.
        splitHistoryGeneration++
        // The player covering the host now may close before the debounced apply runs; still check the window
        // again once the bars it hid are back, or that apply reconnects at the player's size (#1180).
        if (sessionDisplay != null && videoPlayerCoversHost()) videoPlayerHeldSize = true
        pendingDisplaySize = size
        // With a turning screen's square canvas nothing reconnects, so the turn need not wait for the size to settle.
        mainHandler.postDelayed(applyDisplaySize,
            if (sessionDisplay?.viewAreas?.turnsWithScreen == true) 0L else DISPLAY_CHANGE_DEBOUNCE_MILLIS)
    }

    private fun isMultiWindowActive(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode
    }


    private fun statusBarShown(): Boolean? =
        ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.statusBars())

    private fun applyDisplaySize(size: DisplaySize) {
        val display = sessionDisplay
        if (display != null && applyViewArea(size, display)) return
        val layoutChange = layoutChange(size)
        val layoutChanged = layoutChange != null
        if (shuttingDown.get()) return
        if (size == activeDisplaySize && !layoutChanged) {
            // Teardown may have removed the session that made this same-size rotation pending.
            maybeStartCarPlay()
            return
        }
        val previous = activeDisplaySize
        if (display != null && previous != null && !menuOpen && !handshakeResetInProgress && videoPlayerOverHost()) {
            // DiPlay's own video player hides the system bars, which grows this window behind it (#1180).
            // The session size stays as it was, so the check after the player closes compares against it.
            videoPlayerHeldSize = true
            val message = "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height} " +
                "while DiPlay's video player is open; keeping CarPlay session canvas=${display.width}x${display.height} " +
                "until DiPlay is back" + (layoutChange?.let { " ($it)" } ?: "")
            appendLog(message)
            Log.i(TAG, message)
            videoView?.let { updateVideoLayout(it.width, it.height) }
            return
        }
        activeDisplaySize = size
        noteFrontWindow(size)
        recordDetectedMaximum(size)
        updateResolutionMenu()
        if (previous == null) {
            appendLog("Display detected: ${size.width}x${size.height}")
            maybeStartCarPlay()
        } else if (menuOpen || handshakeResetInProgress) {
            appendLog(
                "Display updated while handshake is reset: " +
                    "${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
        } else if (controller == null && display == null) {
            appendLog(
                "Display updated before CarPlay startup: " +
                    "${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
            maybeStartCarPlay()
        } else if (display != null && !layoutChanged &&
            statusBarHiddenByAnotherWindow(display, size.width, size.height, statusBarShown())) {
            val message = "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height} " +
                "while another window hides the status bar; keeping CarPlay session canvas=${display.width}x${display.height}"
            appendLog(message)
            Log.i(TAG, message)
            videoView?.let { updateVideoLayout(it.width, it.height) }
        } else if (display != null && !layoutChanged &&
            size.width <= display.windowWidth && size.height <= display.windowHeight) {
            // Keep camera shrink/restore cycles within the original window connected. If the
            // session started in a camera window, growth beyond it needs a full-size canvas.
            val message = "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height}; " +
                "keeping CarPlay session canvas=${display.width}x${display.height}"
            appendLog(message)
            Log.i(TAG, message)
            videoView?.let { updateVideoLayout(it.width, it.height) }
        } else {
            val why = layoutChange ?: display?.let { "larger than the session window ${it.windowWidth}x${it.windowHeight}" }
            restartCarPlay(
                "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height}" +
                    (why?.let { " ($it)" } ?: ""),
            )
        }
    }

    /**
     * DiPlay's video player is open or opening over this screen, or DiPlay has just come back from it and the
     * system bars the player hid have not returned yet. Size changes then wait instead of reconnecting (#1180).
     */
    private fun videoPlayerOverHost(): Boolean = videoPlayerSettling || videoPlayerCoversHost()

    /** DiPlay's video player is open or opening, and this screen is not in front of it. */
    private fun videoPlayerCoversHost(): Boolean = CarPlayVideo.playerOnScreen && !hostAppearanceResumed

    /**
     * Entering or leaving the head unit's split screen, or turning the screen with a square canvas, moves
     * CarPlay to the matching view area instead of reconnecting. The split window is remembered per screen
     * orientation for the next session's area. False when the change is something else (a camera window,
     * a turn without a square canvas), which the usual path handles.
     */
    private fun applyViewArea(size: DisplaySize, display: CarPlaySessionDisplay): Boolean {
        val areas = display.viewAreas ?: return false
        if (controller == null || menuOpen || handshakeResetInProgress || shuttingDown.get()) return false
        val split = isMultiWindowActive()
        // A full window's own shape tells the screen's orientation; during a turn the display metrics and
        // rotation can lag behind the window. A split-screen window can have either shape, so it asks the
        // display, which is settled then.
        val portrait = if (split) screenPortrait() else size.height > size.width
        val previous = activeDisplaySize
        if (areas.turnsWithScreen && display.rotation != displayRotation() && size == previous) {
            // The turn arrived before the window's new size: note it and wait for the size, which picks
            // the area, instead of letting the old rotation look like a changed layout.
            sessionDisplay = display.copy(rotation = displayRotation())
            Log.i(TAG, "Screen turned before the window resized (${size.width}x${size.height}); waiting for its size")
            return true
        }
        // Against the screen of the area in use, not the last window's shape: leaving a split window that was
        // taller than wide on a landscape 16:10 screen is not a turn, and must go back to the full screen (#1176).
        val turned = previous != null && !split && areas.currentPortrait != portrait
        if (turned && !areas.turnsWithScreen) return false
        if (split) {
            // Against the whole screen, which the system bars (shown in BYD's split screen) do not change.
            val screen = android.util.DisplayMetrics().also { windowManager.defaultDisplay.getRealMetrics(it) }
            val screenLong = maxOf(screen.widthPixels, screen.heightPixels).toFloat()
            val screenShort = minOf(screen.widthPixels, screen.heightPixels).toFloat()
            if (screenLong > 0 && screenShort > 0) {
                val save = {
                    if (portrait) SplitScreenSettings.saveWindow(this, true, size.width / screenShort, size.height / screenLong)
                    else SplitScreenSettings.saveWindow(this, false, size.width / screenLong, size.height / screenShort)
                }
                if (!displayTransitions) save() else {
                    // 窗口稳定一秒后才记住比例，避免保存转场尺寸。
                    val token = ++splitHistoryGeneration
                    mainHandler.postDelayed({
                        val view = videoView
                        if (!isDestroyed && token == splitHistoryGeneration && isMultiWindowActive() &&
                            view != null && view.width == size.width && view.height == size.height) save()
                    }, 1_000L)
                }
            }
        }
        val target = areas.indexFor(size.width, size.height, split, portrait) ?: return false
        // Only a real turn, or entering/leaving split screen, ends the side panel. A same-shape window
        // change (a camera shrink, a video renegotiation) keeps CarPlay beside the panel as it was.
        if (sidePanelShown && (turned || split != sidePanelOpenSplit || portrait != sidePanelOpenPortrait)) {
            resetSidePanel()
        }
        if (sidePanelShown) {
            // The window changed but the panel's geometry did not: re-fit the video, keep the view area.
            activeDisplaySize = size
            sessionDisplay = display.copy(rotation = displayRotation())
            videoView?.let { updateVideoLayout(it.width, it.height) }
            val kept = "Window ${previous?.width}x${previous?.height} -> ${size.width}x${size.height} " +
                "split=$split portrait=$portrait: side panel kept, view area ${areas.current}"
            appendLog(kept)
            Log.i(TAG, kept)
            return true
        }
        // The same whole-screen area without a turn (a camera window, say) keeps the usual handling.
        if (!turned && target == areas.current && areas.kindOf(target) == CarPlayViewAreas.Kind.FULL_SCREEN) return false
        activeDisplaySize = size
        noteFrontWindow(size)
        sessionDisplay = display.copy(rotation = displayRotation())
        // The still frame covers a real area switch only.
        val changed = target != areas.current
        val sent = if (!changed) true else controller?.showViewArea(target) == true
        if (sent) {
            if (changed && displayTransitions) {
                showSplitResizeBridge()
            }
            areas.use(target)
        }
        videoView?.let { updateVideoLayout(it.width, it.height) }
        val message = "Window ${previous?.width}x${previous?.height} -> ${size.width}x${size.height} " +
            "split=$split portrait=$portrait turned=$turned: view area $target sent=$sent"
        appendLog(message)
        Log.i(TAG, message)
        return true
    }

    private fun clearDisplayTransition() {
        resizeBridge?.clear()
        projectionWaiting?.presented()
        // Cancel delayed dimensions from the outgoing session, too.
        splitHistoryGeneration++
        // Keep an interrupted touch sequence suppressed until a fresh DOWN.
    }

    // 无有效快照时沿原生切换，不凭空盖黑或开始吞触摸。
    private fun showSplitResizeBridge() {
        val bridge = resizeBridge ?: return
        val baseline = sink?.liveVideoCounters()?.rendered ?: 0L
        val frame = (videoView as? TextureView)?.let { runCatching { it.bitmap }.getOrNull() }
        // SurfaceView and failed captures switch without a cover; never invent a black one.
        if (frame == null || frame.isRecycled) { bridge.clear(); return }
        // Also drops a press still held back for the settings swipe: sent after this release, it would stay
        // down on the iPhone, because its own release is suppressed below.
        releaseCarPlayTouches()
        resizeTouchSuppressed = true
        bridge.show(frame) { (sink?.liveVideoCounters()?.rendered ?: -1L) > baseline }
    }

    /** Whether the screen itself is portrait now (DiPlay's own window may be a split-screen part of it). */
    @Suppress("DEPRECATION")
    private fun screenPortrait(): Boolean {
        val metrics = android.util.DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return metrics.heightPixels > metrics.widthPixels
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int = videoView?.display?.rotation ?: windowManager.defaultDisplay.rotation

    private fun displayLayoutChanged(newSize: DisplaySize? = activeDisplaySize): Boolean = layoutChange(newSize) != null

    /**
     * Why the window no longer matches the session's layout, or null: the screen turned, the saved system
     * bars changed, or (with "Adapt multi-window resolution") the window took another shape in multi-window
     * or in a launcher card or launcher PiP on another display. A full-screen window on the main display
     * changes shape only as the system bars come and go, for example as another app opens on DiLink 2.0,
     * and must not reconnect (#1219).
     */
    private fun layoutChange(newSize: DisplaySize? = activeDisplaySize): String? {
        val display = sessionDisplay ?: return null
        val rotation = displayRotation()
        if (display.rotation != rotation) return "rotation ${display.rotation} -> $rotation"
        if (display.hideTopBar != hideTopBar || display.hideBottomBar != hideBottomBar) {
            return "saved bars hideTop=${display.hideTopBar} -> $hideTopBar hideBottom=${display.hideBottomBar} -> $hideBottomBar"
        }
        if (newSize != null && newSize.width > 0 && newSize.height > 0 &&
            display.windowWidth > 0 && display.windowHeight > 0) {
            val where = sharedWindowPlace() ?: return null
            // The negotiated canvas may be square to support screen rotation; compare the
            // actual startup window instead, or every return to a landscape window looks like PiP.
            val baseAspect = display.windowWidth.toDouble() / display.windowHeight
            val currentAspect = newSize.width.toDouble() / newSize.height
            val aspectDiff = kotlin.math.abs(currentAspect / baseAspect - 1.0)
            if (aspectDiff > 0.08 && AirPlayPersistence.loadAdaptPipResolution(this)) {
                return String.format(Locale.ROOT, "%s aspect %.2f -> %.2f, adapt multi-window resolution on",
                    where, baseAspect, currentAspect)
            }
        }
        return null
    }

    /**
     * Where DiPlay's window shares the screen, so "Adapt multi-window resolution" may refit the canvas to its
     * shape: "multi-window" (split screen, freeform), "display N" when a launcher shows DiPlay on another
     * display (a launcher card or launcher PiP, which is not Android picture-in-picture and does not report
     * multi-window), or null for a window on the main display outside multi-window.
     */
    private fun sharedWindowPlace(): String? {
        if (isMultiWindowActive()) return "multi-window"
        val displayId = (videoView?.display ?: window?.peekDecorView()?.display)?.displayId ?: return null
        return if (displayId != Display.DEFAULT_DISPLAY) "display $displayId" else null
    }



    private fun contentRect(viewWidth: Int, viewHeight: Int): CarPlayVideoLayout {
        val display = sessionDisplay ?: return CarPlayVideoLayout(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        // In the head unit's split screen, or on a turning screen's square canvas, CarPlay draws in part of
        // the canvas; that area fills the window and the rest falls outside it. Video and touches both
        // follow this. An area of the whole canvas keeps the usual fit.
        display.viewAreas?.let { areas ->
            val area = areas.layoutArea(areas.current)
            if (area.width != display.width || area.height != display.height) {
                val scaleX = viewWidth.toFloat() / area.width
                val scaleY = viewHeight.toFloat() / area.height
                return CarPlayVideoLayout(-area.originX * scaleX, -area.originY * scaleY,
                    display.width * scaleX, display.height * scaleY)
            }
        }
        return CarPlayVideoLayout.fit(display.width, display.height, viewWidth, viewHeight)
    }

    private fun updateVideoLayout(viewWidth: Int, viewHeight: Int) {
        val view = videoView ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        val content = contentRect(viewWidth, viewHeight)
        blackCornerOverlay?.setContentBounds(RectF(content.left, content.top,
            content.left + content.width, content.top + content.height))
        val fallback = fallbackVideoView
        if (fallback != null) {
            val bounds = CarPlaySurfaceBounds.from(content)
            if (fallbackVideoBounds != bounds) {
                fallbackVideoBounds = bounds
                fallback.layoutParams = FrameLayout.LayoutParams(bounds.width, bounds.height,
                    Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = bounds.left
                    topMargin = bounds.top
                }
            }
        } else {
            (view as? TextureView)?.setTransform(Matrix().apply {
                setScale(content.width / viewWidth, content.height / viewHeight)
                postTranslate(content.left, content.top)
            })
        }
        if (sidePanelShown) placeSidePanel(viewWidth, viewHeight)
        placeSidePanelTab(viewWidth, viewHeight)
    }

    private fun recordDetectedMaximum(size: DisplaySize) {
        val width = maxOf(maximumDetectedWidthPixels, size.width)
        val height = maxOf(maximumDetectedHeightPixels, size.height)
        if (width == maximumDetectedWidthPixels && height == maximumDetectedHeightPixels) return
        maximumDetectedWidthPixels = width
        maximumDetectedHeightPixels = height
        AirPlayPersistence.saveMaximumDetectedDisplay(this, width, height)
    }

    private fun maybeStartCarPlay() {
        if (shuttingDown.get()) return
        if (CarPlayBackgroundSession.hasSession() && !CarPlayBackgroundSession.isOwner(this)) {
            if (!adoptBackgroundSession()) mainHandler.postDelayed({ maybeStartCarPlay() }, 500)
            return
        }
        if (controller == null && adoptBackgroundSession()) return
        // The video view is chosen once per activity; a changed Smooth video or Direct video output
        // setting needs a new one.
        if (controller == null && (AirPlayPersistence.loadSmoothVideo(this) != smoothVideo ||
                AirPlayPersistence.loadDirectVideoOutput(this) != directVideoOutput)) {
            appendLog("Video output setting changed; rebuilding the video view")
            // No session runs here, but a restart keeps this host as the session owner; the new instance
            // must be able to start its own.
            if (CarPlayBackgroundSession.isOwner(this)) CarPlayBackgroundSession.clear()
            recreate()
            return
        }
        val size = activeDisplaySize ?: return
        val transportReady = if (wirelessEnabled) wirelessPermissionsReady else vpnReady
        val locationReady = !locationReportingEnabled || locationPermissionAvailable
        if (
            !transportReady ||
            !locationReady ||
            !microphonePermissionResolved ||
            shuttingDown.get() ||
            menuOpen ||
            handshakeResetInProgress ||
            pendingDisplaySize != null ||
            controller != null
        ) {
            return
        }
        startCarPlay(startWindow(size))
    }

    /** Remembers [size] as DiPlay's full-screen window when DiPlay is in front on the main display. */
    private fun noteFrontWindow(size: DisplaySize) {
        if (!hostAppearanceResumed || temporarySystemBarsVisible || sharedWindowPlace() != null) return
        frontWindow = CarPlayFrontWindow(size.width, size.height, displayRotation(), hideTopBar, hideBottomBar)
    }

    /**
     * The window a new session starts in. Covered by another app or off screen, DiPlay's full-screen window
     * shrinks as the system bars come back for the app in front (DiLink 2.0: 1920x1080 -> 1920x952). A start
     * then, a wireless reconnect for example, takes the window DiPlay last had in front instead, or the
     * driver's return reconnects once more only to grow the canvas (#1219). In front, in multi-window or in a
     * launcher's window on another display, the window is used as it is, and nothing waits.
     */
    private fun startWindow(size: DisplaySize): DisplaySize {
        if (hostAppearanceResumed || sharedWindowPlace() != null) return size
        // The screen-shape fit measures the window on screen, which a covered window cannot give for another size.
        if (fitsScreenShape()) return size
        val front = frontWindow ?: return size
        if (!front.replaces(size.width, size.height, displayRotation(), hideTopBar, hideBottomBar)) return size
        val message = "DiPlay is not in front; starting at its full window ${front.width}x${front.height}, " +
            "not the covered ${size.width}x${size.height}"
        appendLog(message)
        Log.i(TAG, message)
        return DisplaySize(front.width, front.height)
    }

    private fun reconnectAfterLoss(
        reason: String,
        startupFailure: WirelessStartupFailure? = null,
        englishReason: String = reason,
        knownCause: ConnectionFailureCause? = null,
    ) {
        if (!CarPlayBackgroundSession.isOwner(this)) return
        // Also when a retry is already pending and this loss is dropped: that retry must not skip.
        lossSinceControlRunning = true
        if (menuOpen) recoveryPendingAfterMenu = true
        if (shuttingDown.get() || menuOpen || handshakeResetInProgress || startupRetryStopped) return
        if (reconnectScheduled) return
        val startupDelay = if (startupFailure != null && startupFailure.retryable)
            startupRetryBudget.nextDelayMillis() else null
        if (startupFailure != null && startupDelay == null) {
            startupRetryStopped = true
            startupRetryButton?.visibility = View.VISIBLE
            if (knownCause != null) {
                setConnectionStage("${getString(ConnectionFailureGuidance.stage(knownCause))}\n" +
                    getString(R.string.wireless_startup_retries_exhausted))
            } else if (startupFailure == WirelessStartupFailure.HOTSPOT_CONFIGURATION) {
                // Its cause is in English, for the report; the help line below says what to check.
                setConnectionStage("${getString(R.string.hotspot_network_not_ready)}\n" +
                    getString(R.string.wireless_startup_retries_exhausted))
            } else if (!startupFailure.retryable) {
                setConnectionStage(reason, englishReason)
            } else {
                setConnectionStage("$reason\n${getString(R.string.wireless_startup_retries_exhausted)}",
                    "$englishReason\n${englishResources.getString(R.string.wireless_startup_retries_exhausted)}")
            }
            appendLog("wireless startup recovery stopped generation=$restartGeneration reason=$startupFailure retries=${startupRetryBudget.retries}")
            return
        }
        reconnectScheduled = true
        callPopupSessionReady = false
        updateCallPopupGuard()
        val generation = restartGeneration
        val delayMillis = if (startupDelay != null) {
            startupDelay
        } else if (reason.contains("AirPlay iAP tunnel", ignoreCase = true)) {
            IAP_TUNNEL_RECONNECT_DELAY_MILLIS
        } else {
            (RECONNECT_DELAY_MILLIS * (1L shl reconnectAttempts.coerceAtMost(4))).coerceAtMost(30_000L)
        }
        reconnectAttempts += 1
        appendLog("$reason; retrying in ${delayMillis}ms generation=$generation startupFailure=$startupFailure startupRetries=${startupRetryBudget.retries}")
        val controlRunsAtFailure = controlRunningCount
        val retry = Runnable {
            reconnectScheduled = false
            pendingReconnect = null
            reconnectWaitsForBluetooth = false
            if (reason.startsWith("Cluster small-window navi") && CarPlayBackgroundSession.active &&
                requestedSmallWindowForStream == smallWindowActive()) return@Runnable
            if (menuOpen && generation == restartGeneration) recoveryPendingAfterMenu = true
            if (
                shuttingDown.get() ||
                menuOpen ||
                handshakeResetInProgress || startupRetryStopped ||
                generation != restartGeneration
            ) {
                return@Runnable
            }
            // A wired attempt can report a failure and still go on: a second CarPlay mode request
            // failed while the iPhone was already switching, and the switch then completed (#873).
            // Leave it alone only if it is still running; a loss after its recovery still restarts.
            if (controlRunningCount != controlRunsAtFailure && !lossSinceControlRunning) {
                appendLog("Not reconnecting after $reason: the same attempt is running again")
                return@Runnable
            }
            restartCarPlay("Reconnecting after $reason")
        }
        pendingReconnect = retry
        reconnectWaitsForBluetooth = englishReason.contains(BluetoothRadioCheck.RADIO_OFF_MARK, true)
        mainHandler.postDelayed(retry, delayMillis)
    }

    /** Full-stack fallback when an AirPlay-only reconnect is unavailable. */
    private fun restartCarPlay(reason: String) {
        if (!CarPlayBackgroundSession.isOwner(this)) return
        if (shuttingDown.get() || menuOpen || handshakeResetInProgress) return
        val size = activeDisplaySize ?: return
        startupRetryBudget.disconnected()
        // Every caller starts a new attempt, a display change or a switch to USB included, so the stop of the
        // last one no longer holds: its failure must be shown and a lost session reconnected.
        startupRetryStopped = false
        // A retry the last attempt left waiting would only return on the generation check, and until it fires
        // reconnectScheduled would drop the new attempt's failures, leaving no retry and no Retry button.
        pendingReconnect?.let(mainHandler::removeCallbacks)
        pendingReconnect = null
        reconnectScheduled = false
        reconnectWaitsForBluetooth = false
        startupRetryButton?.visibility = View.GONE
        appendLog(reason)
        clearDisplayTransition()
        activeScreenStreamTypes.clear()
        ClusterActivityOutput.setStreamActive(false)
        setConnectionStage(reason)
        Log.i(TAG, "$reason; rebuilding stack at ${size.width}x${size.height}")
        val generation = ++restartGeneration
        handshakeResetInProgress = true
        callPopupSessionReady = false
        updateCallPopupGuard()
        val oldController = controller
        val oldSink = sink
        if (oldController?.isWiredTransport == true) WiredTeardownGuard.hold(oldController)
        CarPlayMediaKeys.detach(oldController)
        CarPlayBackgroundSession.clear(oldController, keepOwner = true)
        controller = null
        oldSink?.let(retiringSinks::add)
        sink = null
        sessionDisplay = null
        clearIphoneCornerMask()
        discardLastPicture()
        val diagnosticLog = sessionLog
        teardownExecutor.execute {
            val started = System.nanoTime()
            closeRetiringController(oldController)
            val completed = oldController?.awaitClosed(
                if (oldController.isWiredTransport) WIRED_RESTART_CLOSE_TIMEOUT_MILLIS else CONTROLLER_CLOSE_TIMEOUT_MILLIS,
            ) ?: true
            AsyncDiagnosticLog.append(
                diagnosticLog,
                "${CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX} generation=$generation " +
                    "restart teardownWaitCompleted=$completed " +
                    "elapsedMs=${((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0)}",
            )
            oldSink?.let(::closeRetiringSink)
            runOnUiThread {
                if (!shuttingDown.get() && generation == restartGeneration) {
                    handshakeResetInProgress = false
                    // The display can rotate again while the old stack is closing. Use the
                    // latest accepted size, and wait for any pending resize to settle first.
                    if (wirelessEnabled || !showPendingWiredTeardown("restart")) maybeStartCarPlay()
                }
            }
        }
    }

    private fun showPendingWiredTeardown(operation: String): Boolean {
        val attempts = WiredTeardownGuard.pendingControllerAttempts()
        if (attempts.isEmpty()) return false
        AsyncDiagnosticLog.append(
            sessionLog,
            "${CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX} generation=$restartGeneration " +
                "$operation blocked wiredTeardown=PENDING controllerAttempts=${attempts.joinToString(",")}",
        )
        startupRetryStopped = true
        startupRetryButton?.visibility = View.VISIBLE
        setConnectionStage(wiredTeardownPendingMessage())
        return true
    }

    private fun wiredTeardownPendingMessage() =
        getString(R.string.wired_teardown_pending, getString(R.string.retry_carplay_connection))

    /** A wired close can block before its teardown thread starts. Keep that work inside the wait bound. */
    private fun closeRetiringController(owner: CarPlayController?) {
        if (owner == null) return
        if (owner.isWiredTransport) {
            Thread(owner::close, "diplay-retiring-controller").apply {
                isDaemon = true
                start()
            }
        } else {
            owner.close()
        }
    }

    private fun showDiPlayHome(page: String = "home") {
        releaseCarPlayTouches()
        OwnScreenStart.start(this, Intent(this, DiPlayActivity::class.java)
            .putExtra("page", page).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), ::appendLog)
    }

    /** Keep a timed-out sink visible to surface teardown until its codecs have actually been released. */
    private fun closeRetiringSink(owner: AndroidMediaSink) {
        owner.close()
        val owners = retiringSinks
        owner.whenVideoReleased { owners.remove(owner) }
        // Preserve bounded teardown sequencing without blocking the UI or forgetting a live worker.
        owner.awaitVideoReleased(sinkReleaseWaitMillis)
    }

    private fun openSettingsMenu() {
        cancelTemporarySystemBars()
        if (menuOpen) return
        releaseCarPlayTouches()
        loadPersistedSettings()
        settingsBaseline = captureSettingsBaseline()
        menuSettingsSignature = menuSettingsSignature()
        menuWirelessNetworkSignature = wirelessNetworkSignature()
        // Rebuild controls from saved values only when they may show something else, so a cancelled edit
        // cannot reappear. Building every control froze a Nexus 7 for most of a second on each opening.
        settingsMenu?.let { previous ->
            if (settingsMenuShows == settingsMenuState() && settingsMenuBuiltIn == settingsMenuSurroundings()) {
                refreshReusedSettingsMenu()
                return@let
            }
            val parent = previous.parent as ViewGroup
            val index = parent.indexOfChild(previous)
            parent.removeView(previous)
            settingsMenu = buildSettingsMenu()
            parent.addView(settingsMenu, index, FrameLayout.LayoutParams(-1, -1))
        }
        menuOpen = true
        updateCallPopupGuard()
        gestureOverlay?.visibility = View.GONE
        settingsMenu?.visibility = View.VISIBLE
        safeAreaEditor?.visibility = View.GONE
        updateSafeAreaSummary()
        updateResolutionMenu()
        updateDebugOverlays()
    }

    private fun openPicturePanel() {
        closePicturePanel()
        val generation = picturePanelGeneration
        val root = videoView?.parent as? FrameLayout ?: return
        releaseCarPlayTouches()
        root.post {
            if (generation != picturePanelGeneration || isFinishing || isDestroyed) return@post
            val panel = CarPlayPicturePanel(
                this,
                adjustmentsAvailable = fallbackVideoView == null,
                initialPalette = overlayPalette,
                close = ::closePicturePanel,
            )
            val availableWidth = (root.width - dp(24)).coerceAtLeast(1)
            val width = minOf(dp(420), if (root.width < dp(800)) availableWidth else (root.width * 0.42f).toInt())
            val height = minOf(dp(540), root.height - dp(24)).coerceAtLeast(1)
            root.addView(panel, FrameLayout.LayoutParams(width, height, Gravity.END or Gravity.TOP).apply {
                topMargin = dp(12); marginEnd = dp(12)
            })
            picturePanel = panel
        }
    }

    private fun closePicturePanel() {
        ++picturePanelGeneration
        picturePanel?.let { (it.parent as? ViewGroup)?.removeView(it) }
        picturePanel = null
        CarPlayPicture.showOriginal(false)
    }

    private fun saveSettingsAndReconnect() {
        if (!menuOpen) return
        if (!validateMfiSettings()) {
            showRejectedSetting(mfiErrorView, "MFi settings")
            return
        }
        // Wi-Fi details the menu left alone are saved as they are. A driver on USB who never set up the
        // car hotspot has an empty one, and checking it kept every other setting from saving (#848).
        if (wirelessNetworkSignature() != menuWirelessNetworkSignature && !validateManualHotspotSettings()) {
            showRejectedSetting(listOfNotNull(manualHotspotErrorView, existingWifiErrorView)
                .firstOrNull { it.visibility == View.VISIBLE }, "Wi-Fi details")
            return
        }
        persistMenuSettings()
        settingsMenuShows = settingsMenuState()
        settingsBaseline = null
        finishSettingsMenu("Settings saved", reconnect = true)
    }

    private fun cancelSettingsEdits() {
        if (!menuOpen) return
        // Each control writes its field, so these are what the controls show until the restore below.
        val shown = settingsMenuState()
        restoreSettingsBaseline()
        // A discarded edit is still on its control: the next opening builds the menu again.
        settingsMenuShows = shown.takeIf { it == settingsMenuState() }
        finishSettingsMenu("Settings changes discarded", reconnect = false)
    }

    /**
     * The exits that do not announce a discard: the Back gesture and the link to the full settings
     * screen. The close control's own description says it discards, and a USB attachment is not the
     * driver leaving, so both keep calling [cancelSettingsEdits] without a question.
     *
     * [onLeft] runs only once the menu has actually closed, so nothing navigates behind the dialog.
     */
    private fun leaveSettingsMenu(onLeft: () -> Unit = {}) {
        if (!menuOpen) return
        if (menuSettingsSignature?.let { it != menuSettingsSignature() } == true) {
            // Follow the menu's light or dark palette, like DiPlay's other dialogs.
            AlertDialog.Builder(this, if (appNight) R.style.Theme_Xcertplay_Dialog_Dark else R.style.Theme_Xcertplay_Dialog_Light)
                .setTitle(getString(R.string.settings_discard_pending_title))
                .setMessage(getString(R.string.settings_discard_pending_message))
                .setPositiveButton(getString(R.string.save_and_reconnect)) { _, _ ->
                    saveSettingsAndReconnect()
                    if (!menuOpen) onLeft()
                }
                .setNegativeButton(getString(R.string.settings_discard_pending_confirm)) { _, _ ->
                    cancelSettingsEdits()
                    onLeft()
                }
                .show()
            return
        }
        cancelSettingsEdits()
        onLeft()
    }

    private fun finishSettingsMenu(prefix: String, reconnect: Boolean) {
        if (!menuOpen) return
        menuOpen = false
        updateCallPopupGuard()
        menuSettingsSignature = null
        menuWirelessNetworkSignature = null
        settingsMenu?.visibility = View.GONE
        gestureOverlay?.visibility = View.VISIBLE
        settingsGestureHint?.text = settingsGestureHintText()
        updateDebugOverlays()
        logLines.clear()
        appendLog(
            "$prefix; resolution " +
                "${displayScalePercent}% with " +
                (if (hevcEnabled) "HEVC (H.265)" else "H.264") +
                ", MFI ${mfiTargetLabel(mfiTarget)}" +
                ", Wi-Fi session ${hotspotModeLabel(wirelessHotspotMode)}",
        )
        val failure = failurePendingAfterMenu
        failurePendingAfterMenu = null
        val recoveryPending = recoveryPendingAfterMenu || failure != null
        recoveryPendingAfterMenu = false
        if (reconnect) {
            startupRetryBudget.manualRetry()
            startupRetryStopped = false
        }
        if (failure?.startupFailure != null && !reconnect) {
            createStatusReporter(restartGeneration)(failure)
        } else if (failure?.wifiResetRequired == true && (!reconnect || wirelessEnabled)) {
            createStatusReporter(restartGeneration)(failure)
        } else if (handshakeResetInProgress) {
            startAfterHandshakeReset = true
        } else if ((reconnect || recoveryPending) && controller != null) {
            restartCarPlay(if (reconnect) "Settings saved; reconnecting" else "Connection lost while settings were open; reconnecting")
        } else {
            maybeStartCarPlay()
        }
    }

    private fun exitApplication() {
        if (shuttingDown.get()) return
        restoreSettingsBaseline()
        finishAndRemoveTask()
        shutdown(terminateProcess = true, reason = "settings exit application")
    }

    private fun shutdown(terminateProcess: Boolean, reason: String, completion: () -> Unit = {}) {
        if (!shuttingDown.compareAndSet(false, true)) { completion(); return }
        callPopupSessionReady = false
        updateCallPopupGuard()
        resetSidePanel()
        releaseSidePanelEffects()
        startupRetryBudget.disconnected()
        restartGeneration += 1
        clearDisplayTransition()
        mainHandler.removeCallbacks(applyDisplaySize)
        val oldController = controller
        val oldSink = sink
        if (oldController?.isWiredTransport == true) WiredTeardownGuard.hold(oldController)
        CarPlayMediaKeys.detach(oldController)
        CarPlayBackgroundSession.clear(oldController)
        controller = null
        oldSink?.let(retiringSinks::add)
        sink = null
        sessionDisplay = null
        discardLastPicture()
        Log.i(TAG, "shutdown reason=$reason terminateProcess=$terminateProcess")
        teardownExecutor.execute {
            closeRetiringController(oldController)
            val clean = oldController?.awaitClosed(CONTROLLER_CLOSE_TIMEOUT_MILLIS) ?: true
            oldSink?.let(::closeRetiringSink)
            airPlayCommandExecutor.shutdown()
            if (terminateProcess) {
                applicationContext.stopService(Intent(applicationContext, CarPlayVpnService::class.java))
            }
            Log.i(TAG, "shutdown complete clean=$clean")
            applicationContext.stopService(Intent(applicationContext, DiPlaySessionService::class.java))
            teardownExecutor.shutdown()
            mainHandler.post { completion() }
            if (terminateProcess) {
                // The car's Bluetooth music setting is given back 20 s after a session; this process ends now.
                com.shilapi.xcertplay.hud.CarMusicLinkDrop.restoreBeforeExit(applicationContext)
                // Let a discarded icon edit reach the disk before the process ends.
                iconExecutor.shutdown()
                runCatching { iconExecutor.awaitTermination(ICON_IO_EXIT_WAIT_MILLIS, TimeUnit.MILLISECONDS) }
                Process.killProcess(Process.myPid())
            }
        }
    }

    private fun observeVideoWindow(texture: TextureView) {
        val probe = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!texture.isAttachedToWindow) return true
                removeVideoSurfaceProbe()
                if (isDestroyed || videoView !== texture) return true
                val mode = carPlayVideoSurfaceMode(texture.isHardwareAccelerated, smoothVideo, directVideoOutput)
                appendLog("Video output mode=$mode windowHardwareAccelerated=${texture.isHardwareAccelerated} " +
                    "smoothVideo=$smoothVideo directVideoOutput=$directVideoOutput")
                if (mode == CarPlayVideoSurfaceMode.TEXTURE) return true
                useFallbackVideoSurface(texture)
                return false // Measure the replacement before drawing the software window.
            }
        }
        videoSurfaceProbe = probe
        texture.viewTreeObserver.addOnPreDrawListener(probe)
    }

    private fun removeVideoSurfaceProbe() {
        val probe = videoSurfaceProbe ?: return
        videoView?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(probe)
        videoSurfaceProbe = null
    }

    private fun useFallbackVideoSurface(texture: TextureView) {
        val root = texture.parent as? FrameLayout ?: return
        val index = root.indexOfChild(texture)
        val viewport = FrameLayout(this).apply { clipChildren = true }
        val surfaceView = SurfaceView(this)
        pictureBinding?.close()
        pictureBinding = null
        // Detach our wrapper before removing its TextureView; a late destruction callback
        // must not clear the framework-owned replacement surface.
        videoSurfaceOwner.clear()
        currentSurfaceTexture = null
        texture.surfaceTextureListener = null
        root.removeView(texture)
        videoView = viewport
        fallbackVideoView = surfaceView
        surfaceView.holder.addCallback(fallbackSurfaceCallback)
        viewport.addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
        viewport.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val width = right - left
            val height = bottom - top
            updateVideoLayout(width, height)
            if (width != oldRight - oldLeft || height != oldBottom - oldTop) {
                scheduleDisplaySize(width, height)
            }
        }
        root.addView(viewport, index, texture.layoutParams)
        appendLog(if (smoothVideo) {
            "Using SurfaceView video output: smooth video, frames shown at the iPhone's frame time + a delay " +
                "starting at ${smoothVideoDelayMillis(fps)} ms; picture adjustments unavailable"
        } else if (directVideoOutput) {
            "Using SurfaceView video output: direct video output, frames shown as soon as they are decoded; " +
                "picture adjustments unavailable"
        } else {
            "Using SurfaceView video output: window has no hardware acceleration; picture adjustments unavailable"
        })
    }

    /** A dimension of the platform's own resources in pixels, or 0 when this build has none by [name]. */
    private fun systemDimension(name: String): Int {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id != 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }

    // Copies the SurfaceView's current picture (at half size) before its surface goes, waiting briefly for it.
    private fun captureLastPicture() {
        val surfaceView = fallbackVideoView ?: return
        val bounds = fallbackVideoBounds ?: return
        if (!surfaceView.holder.surface.isValid) return
        val picture = Bitmap.createBitmap((bounds.width / 2).coerceAtLeast(1), (bounds.height / 2).coerceAtLeast(1),
            Bitmap.Config.ARGB_8888)
        val done = java.util.concurrent.CountDownLatch(1)
        val copied = java.util.concurrent.atomic.AtomicBoolean(false)
        val requested = runCatching {
            PixelCopy.request(surfaceView, picture, { result ->
                copied.set(result == PixelCopy.SUCCESS)
                done.countDown()
            }, Handler(pictureCopyThread.looper))
        }.isSuccess
        if (requested) done.await(PICTURE_COPY_WAIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS)
        // Not recycled by hand: the picture shown last may still be on screen when DiPlay leaves again.
        if (copied.get()) lastPicture = picture
        appendLog("Last picture kept=${copied.get()}")
    }

    private fun showLastPicture() {
        if (sink == null) return
        val picture = lastPicture ?: return
        val surfaceView = fallbackVideoView ?: return
        val viewport = surfaceView.parent as? FrameLayout ?: return
        val hold = pictureHold?.takeIf { it.parent === viewport } ?: ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            isClickable = false
            isFocusable = false
        }.also {
            pictureHold?.let { old -> (old.parent as? ViewGroup)?.removeView(old) }
            pictureHold = it
            viewport.addView(it)
        }
        (surfaceView.layoutParams as? FrameLayout.LayoutParams)?.let { hold.layoutParams = FrameLayout.LayoutParams(it) }
        hold.animate().cancel()
        hold.setImageBitmap(picture)
        hold.alpha = 1f
        hold.visibility = View.VISIBLE
        pictureHoldBaseline = sink?.liveVideoCounters()?.rendered ?: -1L
        pictureHoldStartMillis = SystemClock.uptimeMillis()
        mainHandler.removeCallbacks(pictureHoldTick)
        mainHandler.postDelayed(pictureHoldTick, 50L)
        appendLog("Last picture shown until a new frame")
    }

    // Forgets the last picture with its session, and stops showing or asking for one.
    private fun discardLastPicture() {
        mainHandler.removeCallbacks(pictureHoldTick)
        mainHandler.removeCallbacks(pictureRetry)
        pictureHold?.let { hold ->
            hold.animate().cancel()
            hold.visibility = View.GONE
            hold.setImageDrawable(null)
        }
        lastPicture = null
    }

    private fun attachSurface(surface: Surface) {
        sink?.setSurface(SCREEN_TYPE_MAIN, surface)
        if (AirPlayPersistence.loadClusterMapEnabled(this)) {
            if (clusterOutputReady() && !playerMode()) clusterSurface?.let { sink?.setSurface(SCREEN_TYPE_ALT, it) }
        } else {
            sink?.setSurface(SCREEN_TYPE_ALT, surface)
        }
    }

    private fun onHostTouch(view: View, event: MotionEvent): Boolean {
        if (menuOpen) return true
        if (event.actionMasked != MotionEvent.ACTION_UP) CarPlayVideo.onCarPlayTouch(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureSequenceActive = false
                gestureTracking = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (gestureFingerCount > 0 && event.pointerCount == gestureFingerCount && !gestureSequenceActive) {
                    gestureSequenceActive = true
                    gestureTracking = true
                    gestureStartX = pointerCentroid(event, horizontal = true)
                    gestureStartY = pointerCentroid(event, horizontal = false)
                    releaseCarPlayTouches()
                    appendLog("Settings swipe tracking started; fingers=$gestureFingerCount")
                    return true
                }
            }
        }

        if (gestureSequenceActive) {
            if (event.actionMasked == MotionEvent.ACTION_POINTER_UP || event.pointerCount != gestureFingerCount) {
                gestureTracking = false
            }
            if (!gestureTracking || event.pointerCount != gestureFingerCount) {
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    gestureSequenceActive = false
                    gestureTracking = false
                } else if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                    gestureTracking = false
                }
                return true
            }
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                val deltaX = Math.abs(pointerCentroid(event, horizontal = true) - gestureStartX)
                val deltaY = pointerCentroid(event, horizontal = false) - gestureStartY
                if (
                    Math.abs(deltaY) >= dp(SETTINGS_SWIPE_DISTANCE_DP) &&
                    Math.abs(deltaY) >= deltaX * SETTINGS_SWIPE_DIRECTION_RATIO
                ) {
                    gestureTracking = false
                    if (deltaY > 0) {
                        gestureSequenceActive = false
                        if (AirPlayPersistence.loadSwipeOpensFullSettings(this)) {
                            showDiPlayHome("settings")
                        } else {
                            openSettingsMenu()
                        }
                    } else {
                        // Keep swallowing remaining finger-up events. Forwarding a release
                        // without its matching press creates phantom taps inside CarPlay.
                        showTemporarySystemBars()
                    }
                    return true
                }
            }
            return true
        }

        // 快照期间暂停 CarPlay 触摸，设置入口保持可用。
        // Settings gestures above remain available. Resume CarPlay only with a fresh DOWN,
        // so a finger held across the cover cannot send a release without its matching press.
        val resizing = resizeBridge?.visibility == View.VISIBLE
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !resizing) resizeTouchSuppressed = false
        if (resizing) resizeTouchSuppressed = true
        if (resizeTouchSuppressed) return true

        val content = contentRect(view.width, view.height)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touchOutsideContent = !content.contains(event.x, event.y)
        }
        if (touchOutsideContent) {
            // Ignore the entire touch sequence when it starts in a letterbox bar.
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                touchOutsideContent = false
            }
            return true
        }
        if (gestureFingerCount > 0 && holdTouch(event, content)) return true
        flushHeldTouch()
        val contacts = CarPlayTouchMapper.contacts(event, content)
        val queued = controller?.sendTouch(contacts) ?: false
        if (event.actionMasked == MotionEvent.ACTION_UP) CarPlayVideo.onCarPlayTouch(event, queued)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            // The unmasked action keeps the pointer index: ACTION_POINTER_UP(1), not always (0).
            MotionEvent.ACTION_CANCEL -> Log.i(
                TAG,
                "touch action=${MotionEvent.actionToString(event.action)} " +
                    "pointer=${event.getPointerId(event.actionIndex)} pointers=${event.pointerCount} queued=$queued",
            )
        }
        return true
    }

    /** Releases every finger on the iPhone, and drops a touch that has not reached it yet. */
    private fun releaseCarPlayTouches() {
        dropHeldTouch()
        controller?.sendTouch(emptyList())
    }

    /** True while [event] is kept back from the iPhone (see [heldTouch]). */
    private fun holdTouch(event: MotionEvent, content: CarPlayVideoLayout): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dropHeldTouch()
                heldTouch = MotionEvent.obtain(event)
                heldTouchContent = content
                heldTouchX = event.x
                heldTouchY = event.y
                mainHandler.postDelayed(sendHeldTouch, SETTINGS_SWIPE_HOLD_MILLIS)
                return true
            }
            // Nothing reached the iPhone yet, so there is nothing to release.
            MotionEvent.ACTION_CANCEL -> if (heldTouch != null) {
                dropHeldTouch()
                return true
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> {
                val held = heldTouch ?: return false
                val moved = Math.hypot((event.getX(0) - heldTouchX).toDouble(), (event.getY(0) - heldTouchY).toDouble())
                if (moved > ViewConfiguration.get(this).scaledTouchSlop) return false
                held.recycle()
                heldTouch = MotionEvent.obtain(event)
                return true
            }
        }
        return false
    }

    /** Sends a held touch as it stands, every finger down. */
    private fun flushHeldTouch() {
        mainHandler.removeCallbacks(sendHeldTouch)
        val held = heldTouch ?: return
        val content = heldTouchContent
        heldTouch = null
        heldTouchContent = null
        val queued = content != null && controller?.sendTouch(CarPlayTouchMapper.contacts(held, content)) == true
        Log.i(TAG, "touch action=ACTION_DOWN pointers=${held.pointerCount} queued=$queued " +
            "heldMs=${SystemClock.uptimeMillis() - held.downTime}")
        held.recycle()
    }

    private fun dropHeldTouch() {
        mainHandler.removeCallbacks(sendHeldTouch)
        heldTouch?.recycle()
        heldTouch = null
        heldTouchContent = null
    }

    private fun pointerCentroid(event: MotionEvent, horizontal: Boolean): Float {
        var total = 0f
        for (index in 0 until event.pointerCount) {
            total += if (horizontal) event.getX(index) else event.getY(index)
        }
        return total / event.pointerCount
    }

    private fun onScreenStreamStateChanged(generation: Int, type: Int, active: Boolean) {
        runOnUiThread {
            if (shuttingDown.get() || generation != restartGeneration) return@runOnUiThread
            // 主视频启动与断开时管理有界等待。
            if (type == SCREEN_TYPE_MAIN) {
                // A snapshot belongs to the previous stream; never cover a new waiting page with it.
                resizeBridge?.clear()
                splitHistoryGeneration++
                if (active) {
                    if (displayTransitions) projectionWaiting?.waitForFrame()
                } else {
                    projectionWaiting?.presented()
                    clearIphoneCornerMask()
                }
            }
            if (active) {
                activeScreenStreamTypes.add(type)
            } else {
                activeScreenStreamTypes.remove(type)
            }
            if (type == SCREEN_TYPE_MAIN) {
                noPictureShown = false
                mainHandler.removeCallbacks(noPictureCheck)
                if (active) mainHandler.postDelayed(noPictureCheck, NO_PICTURE_MILLIS)
                // A deliberately stopped map may have no second teardown event when the phone leaves.
                if (playerMode()) {
                    mainHandler.removeCallbacks(releaseIdleCluster)
                    if (!active && SCREEN_TYPE_ALT !in activeScreenStreamTypes)
                        mainHandler.postDelayed(releaseIdleCluster, CLUSTER_IDLE_RELEASE_MILLIS)
                }
            }
            if (type == SCREEN_TYPE_ALT) {
                Log.i(ClusterMapPresentation.TAG, "cluster stream active=$active")
                appendLog("Cluster map: stream active=$active")
                clusterPresentation?.setStreamActive(active)
                ClusterActivityOutput.setStreamActive(active)
                MapMirrors.setStreamActive(active && !playerMode())
                if (active) {
                    mainHandler.removeCallbacks(hideIdleCenterMap)
                    mainHandler.removeCallbacks(releaseIdleCluster)
                    if (!CenterMapOverlay.shown) CenterMapOverlay.scheduleShow()
                    if (clusterReleasedWhileIdle) {
                        clusterReleasedWhileIdle = false
                        appendLog("Cluster map: CarPlay map is back; taking the cluster again")
                        ensureClusterPresentation()
                    }
                } else {
                    mainHandler.postDelayed(hideIdleCenterMap, CENTER_MAP_IDLE_MILLIS)
                    // A reconnect is quicker. When the iPhone has gone, the car may stop DiPlay soon after,
                    // and a cluster still held then stayed in BYD's simple mode until a restart (#883, #803).
                    mainHandler.removeCallbacks(releaseIdleCluster)
                    mainHandler.postDelayed(releaseIdleCluster, CLUSTER_IDLE_RELEASE_MILLIS)
                }
            }
            updateDebugOverlays()
        }
    }

    private fun shouldHideBydCallPopup(): Boolean =
        hostAppearanceResumed && callPopupSessionReady && !menuOpen && !shuttingDown.get() &&
            !handshakeResetInProgress && !reconnectScheduled && CarPlayBackgroundSession.active &&
            CarPlayBackgroundSession.isOwner(this) && AirPlayPersistence.loadHideBydCallPopup(this)

    private fun attachVideoInCar(next: CarPlayController) {
        val diagnosticLog = sessionLog
        CarPlayVideo.attach(this, next) { AsyncDiagnosticLog.append(diagnosticLog, it) }
    }

    private fun updateCallPopupGuard() {
        if (CarPlayBackgroundSession.isOwner(this)) CarPlayBackgroundSession.callPopupReady = callPopupSessionReady
        // The guard outlives this activity's turn as owner; it keeps the log file, not the activity.
        // Lines after onDestroy closes that log are dropped; the report header keeps the last status.
        val diagnosticLog = sessionLog
        com.shilapi.xcertplay.hud.BydCallPopupGuard.update(this, this, shouldHideBydCallPopup(),
            log = { AsyncDiagnosticLog.append(diagnosticLog, it) }) {
            CarPlayBackgroundSession.active && CarPlayBackgroundSession.callPopupReady && CarPlayBackgroundSession.isOwner(this)
        }
    }

    private fun setStatus(stringId: Int) {
        val message = getString(stringId)
        val englishMessage = englishResources.getString(stringId)
        runOnUiThread {
            setConnectionStage(message, englishMessage)
            appendLog(message)
        }
    }

    private fun setConnectionStage(stringId: Int) =
        setConnectionStage(getString(stringId), englishResources.getString(stringId))

    private fun connectionInstructions(status: CarPlayStatus?): String = getString(when {
        status is CarPlayStatus.IphoneNotListed ->
            if (status.nonHubDeviceListed) R.string.connection_help_usb_device_not_iphone else R.string.connection_help_no_usb_device
        wirelessEnabled -> R.string.keep_your_iphone_nearby_with_bluetooth_and_wi_fi_on_allow
        else -> R.string.use_a_usb_data_cable_and_unlock_your_iphone_allow_trust_an
    })

    private fun showConnectionHelp(failure: CarPlayStatus.Failed?) {
        connectionInstructionsView?.visibility = if (failure == null) View.VISIBLE else View.GONE
        connectionHelpView?.apply {
            visibility = if (failure == null) View.GONE else View.VISIBLE
            if (failure != null) text = getString(ConnectionFailureGuidance.message(failure, wirelessEnabled, wirelessHotspotMode))
        }
    }

    /** [englishMessage] is [message] in English, which [friendlyStage] reads for its keywords. */
    private fun setConnectionStage(message: String, englishMessage: String = message) {
        latestStage = message
        stageStatusView?.text = friendlyStage(message, englishMessage)
        stageHintView?.text = getString(R.string.connection_stage_diagnostic_hint)
        updateDebugOverlays()
    }

    private fun connectionStageHint(status: CarPlayStatus): String = getString(when (status) {
        CarPlayStatus.WaitingForPairedIphone, CarPlayStatus.ConnectingBluetooth ->
            R.string.connection_stage_bluetooth_hint
        CarPlayStatus.StartingHotspot, is CarPlayStatus.HotspotReady,
        CarPlayStatus.AttachingNetwork -> R.string.connection_stage_wifi_hint
        CarPlayStatus.RunningWireless, CarPlayStatus.WirelessActive,
        CarPlayStatus.WirelessActiveFallback, CarPlayStatus.ConnectingControl,
        CarPlayStatus.RunningControl -> R.string.connection_stage_session_hint
        CarPlayStatus.DiscoveringIphone, CarPlayStatus.WaitingForIphone,
        CarPlayStatus.RequestingIphonePermission, CarPlayStatus.WaitingForReenumeration ->
            R.string.connection_stage_usb_hint
        is CarPlayStatus.Failed, CarPlayStatus.ControlEnded -> R.string.connection_stage_failed_hint
        else -> R.string.connection_stage_diagnostic_hint
    })

    private fun updateDebugOverlays() {
        statusScrollView?.visibility = View.GONE
        // A session's end clears the streams and sets its own stage line before the next check clears the flag.
        val noPicture = noPictureShown && SCREEN_TYPE_MAIN in activeScreenStreamTypes
        if (noPicture) stageStatusView?.text = getString(R.string.iphone_sent_no_picture)
        connectionPanel?.visibility = if (activeScreenStreamTypes.isEmpty() || noPicture) View.VISIBLE else View.GONE
    }

    // The keywords are English; matching the English text keeps the result the same in every UI language.
    private fun friendlyStage(message: String, englishMessage: String = message): String = when {
        message == getString(R.string.vpn_authorization_unavailable) ||
            LocalAdb.Access.entries.any { message == getString(VpnPreConsent.stage(it)) } -> message
        // It says where to look itself; its word "permissions" would turn it into the generic permission line.
        message == getString(R.string.could_not_start_carplay_return_to_diplay_and_check_app_per) -> message
        message == getString(R.string.waiting_for_mfi_coprocessor) ||
            message == getString(R.string.requesting_mfi_usb_permission) -> message
        message == wiredTeardownPendingMessage() -> message
        // A startup failure that names its cause, and a line saying the retries stopped, are shown as they are.
        // "Getting CarPlay ready…" or "Retrying…" in their place said DiPlay was still connecting (#809).
        message == getString(R.string.hotspot_network_not_ready) || message == getString(R.string.first_tcp_timeout) ||
            message == getString(R.string.wifi_direct_refused_beside_hotspot) ||
            message.endsWith(getString(R.string.wireless_startup_retries_exhausted)) -> message
        ConnectionFailureCause.entries.any { message == getString(ConnectionFailureGuidance.stage(it)) } -> message
        message == getString(R.string.car_sees_no_usb_device) || message == getString(R.string.car_sees_usb_device_not_iphone) -> message
        message == getString(R.string.status_waiting_reenumeration) -> getString(R.string.getting_carplay_ready)
        englishMessage.contains("CarPlay configuration request", true) -> getString(R.string.iphone_usb_mode_rejected)
        englishMessage.contains("Turn on Wi-Fi", true) -> getString(R.string.turn_on_wi_fi_in_the_head_unit_s_settings_to_connect)
        englishMessage.contains(BluetoothRadioCheck.RADIO_OFF_MARK, true) -> getString(R.string.turn_on_bluetooth_in_the_head_unit_s_settings_to_connect)
        englishMessage.contains("Allow precise Location", true) -> getString(R.string.allow_precise_location_for_diplay_in_the_head_unit_s_app_p)
        englishMessage.contains("Allow Nearby devices", true) -> getString(R.string.allow_nearby_devices_for_diplay_in_the_head_unit_s_app_per)
        englishMessage.contains("createGroup failed", true) -> getString(R.string.the_head_unit_couldn_t_start_carplay_wi_fi_check_wi_fi_and)
        englishMessage.contains("needs a reset", true) -> getString(R.string.a_previous_wi_fi_direct_connection_is_still_running_reset)
        englishMessage.contains(BluetoothLinkCheck.UNREAL_MARK, true) -> getString(R.string.bluetooth_connections_not_real)
        englishMessage.contains("socket", true) || englishMessage.contains("RFCOMM", true) -> getString(R.string.your_iphone_isn_t_available_unlock_it_and_check_bluetooth)
        englishMessage.contains("unsupported", true) || englishMessage.contains("not supported", true) -> getString(R.string.this_head_unit_may_not_support_wireless_carplay_try_a_usb)
        englishMessage.contains("denied", true) || englishMessage.contains("permission", true) -> getString(R.string.allow_the_connection_permission_to_continue)
        englishMessage.contains("Failed", true) || englishMessage.contains("error", true) -> getString(R.string.connection_interrupted_retrying)
        englishMessage.contains("Waiting for iPhone", true) || englishMessage.contains("Discovering iPhone", true) -> getString(R.string.connect_your_iphone_with_a_usb_cable)
        englishMessage.contains("paired", true) -> getString(R.string.looking_for_your_paired_iphone)
        englishMessage.contains("Bluetooth", true) -> getString(R.string.connecting_to_your_iphone)
        englishMessage.contains("reconnect", true) || englishMessage.contains("ended", true) -> getString(R.string.reconnecting_to_your_iphone)
        englishMessage.contains("active", true) || englishMessage.contains("running", true) -> getString(R.string.opening_carplay)
        else -> getString(R.string.getting_carplay_ready)
    }

    private fun appendLog(message: String) = appendFileLog(message)

    private fun appendFileLog(message: String) {
        sessionLog?.append(formattedLogLine(message, System.currentTimeMillis()))
    }

    private fun formattedLogLine(message: String, nowMillis: Long): String =
        "${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(nowMillis))}  $message"

    private fun initializeSessionLog() {
        val logFile = File(File(filesDir, "logs"), "diplay.log")
        val activeLog = SessionLogFile(logFile)
        runCatching {
            activeLog.reset(
                "DiPlay log started " +
                    "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} " +
                    "pid=${Process.myPid()} path=${logFile.absolutePath}",
            )
        }
        sessionLog = activeLog
        // Telecom's phone audio lines belong next to the call's microphone lines in the report (#1214).
        val phoneAudio: (String) -> Unit = { message ->
            activeLog.append(formattedLogLine(message, System.currentTimeMillis()))
        }
        phoneAudioDiagnostics = phoneAudio
        com.shilapi.xcertplay.telecom.PhoneAudioRoute.diagnostics = phoneAudio
    }

    private fun refreshLogView(nowMillis: Long) {
        val cutoff = nowMillis - LOG_RETENTION_MILLIS
        while (logLines.firstOrNull()?.timestampMillis?.let { it <= cutoff } == true) {
            logLines.removeFirst()
        }
        statusView?.text = logLines.joinToString("\n") { it.text }
        scrollLogsToBottom()

        mainHandler.removeCallbacks(expireOldLogLines)
        logLines.firstOrNull()?.let { oldest ->
            val delay = (oldest.timestampMillis + LOG_RETENTION_MILLIS - nowMillis + 1L)
                .coerceAtLeast(1L)
            mainHandler.postDelayed(expireOldLogLines, delay)
        }
    }

    private fun scrollLogsToBottom() {
        statusScrollView?.post {
            statusScrollView?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun applyFullscreenMode() {
        val multiWindow = isMultiWindowActive()
        if (harmanFullscreenEnabled) {
            // Harman full screen keeps its own path: a window that filled the notch strip before it was
            // turned on goes back out, as the rule that put it there is no longer checked here.
            applyCutoutMode(fullScreen = false)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            // The OEM-specific bit must be written last: the standard insets controller does not preserve it.
            HarmanFullscreenCompat.apply(window)
            harmanFullscreenApplied = true
            return
        }
        if (harmanFullscreenApplied) {
            HarmanFullscreenCompat.clear(window)
            harmanFullscreenApplied = false
        }
        val hideTop = hideTopBar && !multiWindow
        val hideBottom = hideBottomBar && !multiWindow
        applyCutoutMode(hideTop && hideBottom)
        WindowCompat.setDecorFitsSystemWindows(window, !(hideTop && hideBottom))
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        val peek = temporarySystemBarsVisible && !multiWindow && !harmanFullscreenEnabled
        if (hideTop && !peek) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        if (hideBottom && !peek) {
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    /**
     * Android 9 to 14 keep a full-screen window out of the notch strip, which stays black (#1224). With the fit
     * on, the safe area already keeps CarPlay's controls clear of the notch, so the picture may fill the strip.
     * A screen that turns without reconnecting uses the square canvas, which drops the safe area (see
     * createAirPlayConfig), so the window stays out of the notch while that setting is on. The fitted safe
     * area itself does not depend on it: a decoder that rejects the square falls back to the plain canvas,
     * which still gets the fitted safe area.
     */
    private fun applyCutoutMode(fullScreen: Boolean) {
        if (Build.VERSION.SDK_INT < 28) return
        val mode = if (fullScreen && fitsScreenShape() && !CarPlayRotation.enabled(this)) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        if (window.attributes.layoutInDisplayCutoutMode != mode) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = mode }
        }
    }

    /** Temporary reveal without persisting bar visibility or changing AirPlay's negotiated size. */
    private fun showTemporarySystemBars(): Boolean {
        if (!temporarySystemBarsEnabled || gestureFingerCount == 0 || menuOpen ||
            harmanFullscreenEnabled || isMultiWindowActive() || (!hideTopBar && !hideBottomBar)) {
            return false
        }
        mainHandler.removeCallbacks(hideTemporarySystemBars)
        temporarySystemBarsVisible = true
        applyFullscreenMode()
        mainHandler.postDelayed(hideTemporarySystemBars, 5_000L)
        return true
    }

    private fun cancelTemporarySystemBars() {
        mainHandler.removeCallbacks(hideTemporarySystemBars)
        if (temporarySystemBarsVisible) {
            temporarySystemBarsVisible = false
            applyFullscreenMode()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun CarPlayStatus.describe(res: Resources = resources): String = when (this) {
        CarPlayStatus.DiscoveringMfi -> res.getString(R.string.preparing_mfi_authentication)
        CarPlayStatus.WaitingForMfi -> res.getString(R.string.waiting_for_mfi_coprocessor)
        CarPlayStatus.RequestingMfiPermission -> res.getString(R.string.requesting_mfi_usb_permission)
        CarPlayStatus.MfiReady -> res.getString(R.string.mfi_authentication_ready)
        CarPlayStatus.StartingHotspot -> res.getString(if (wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI)
            R.string.existing_wifi_attaching else R.string.starting_wireless_hotspot)
        is CarPlayStatus.HotspotReady ->
            if (wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI) {
                res.getString(R.string.existing_wifi_ready, ssid, band, channel, address)
            } else res.getString(R.string.status_hotspot_ready, backend, ssid, band, if (channel == 0) res.getString(R.string.auto_value) else channel.toString())
        CarPlayStatus.WaitingForPairedIphone -> res.getString(R.string.waiting_for_paired_iphone)
        CarPlayStatus.ConnectingBluetooth -> res.getString(R.string.connecting_bluetooth)
        CarPlayStatus.RunningWireless -> res.getString(R.string.wireless_carplay_control_running)
        CarPlayStatus.WirelessActive, CarPlayStatus.WirelessActiveFallback -> res.getString(R.string.wireless_carplay_active)
        CarPlayStatus.DiscoveringIphone -> res.getString(R.string.discovering_iphone)
        CarPlayStatus.WaitingForIphone -> res.getString(R.string.waiting_for_iphone_over_usb)
        is CarPlayStatus.IphoneNotListed ->
            res.getString(if (nonHubDeviceListed) R.string.car_sees_usb_device_not_iphone else R.string.car_sees_no_usb_device)
        CarPlayStatus.RequestingIphonePermission -> res.getString(R.string.requesting_iphone_usb_permission)
        CarPlayStatus.WaitingForReenumeration -> res.getString(R.string.status_waiting_reenumeration)
        CarPlayStatus.SelectingConfiguration -> res.getString(R.string.selecting_carplay_configuration)
        CarPlayStatus.OpeningDataPaths -> res.getString(R.string.opening_usb_data_paths)
        CarPlayStatus.Pairing -> res.getString(R.string.pairing_with_iphone)
        CarPlayStatus.ConnectingControl -> res.getString(R.string.connecting_iap2_control)
        CarPlayStatus.AttachingNetwork ->
            if (wirelessEnabled) res.getString(R.string.starting_airplay_service) else res.getString(R.string.status_attaching_ncm)
        CarPlayStatus.RunningControl -> res.getString(R.string.carplay_control_running)
        CarPlayStatus.ControlEnded -> res.getString(R.string.carplay_control_window_ended)
        is CarPlayStatus.Failed -> when (startupFailure) {
            WirelessStartupFailure.HOTSPOT_NOT_READY -> res.getString(R.string.hotspot_network_not_ready)
            WirelessStartupFailure.FIRST_TCP_TIMEOUT -> res.getString(R.string.first_tcp_timeout)
            WirelessStartupFailure.WIFI_DIRECT_BESIDE_HOTSPOT -> res.getString(R.string.wifi_direct_refused_beside_hotspot)
            else -> res.getString(R.string.status_failed, message)
        }
    }

    private companion object {
        const val CLUSTER_SMALL_WINDOW_ON = 1
        const val CLUSTER_SMALL_WINDOW_AUTO = 2
        const val SIDE_PANEL_REFRESH_MILLIS = 5_000L
        /** Retries of a refused view-area move on top of the first attempt, before giving up. */
        const val SIDE_PANEL_AREA_RETRIES = 3
        /** CarPlay's share past which letting go of the panel edge closes the panel: halfway from two thirds to all. */
        const val SIDE_PANEL_CLOSE_SHARE = 5f / 6f
        /** How long the last picture may stand in for the video after returning, and the wait to copy it. */
        const val PICTURE_HOLD_MAX_MILLIS = 30_000L
        const val PICTURE_COPY_WAIT_MILLIS = 150L
        /** How long the side panel tab's pill (and the panel's grip) shows when it appears or is tapped. */
        const val SIDE_PANEL_TAB_HINT_MILLIS = 10_000L
        const val TAG = "xcertplay-usb"
        const val ICON_PREVIEW_DP = 72
        const val ICON_IO_EXIT_WAIT_MILLIS = 2_000L
        const val SCREEN_TYPE_MAIN = 110
        const val SCREEN_TYPE_ALT = 111
        // On the teardown thread: bounded sequencing wait. Release notification retains ownership beyond
        // this budget when a codec is still busy.
        const val SINK_RELEASE_WAIT_MILLIS = 2_000L
        private const val CENTER_MAP_IDLE_MILLIS = 3_000L // a reconnect is quicker; a session end is not
        private const val CLUSTER_IDLE_RELEASE_MILLIS = 15_000L
        // The first frame normally comes within a second of the screen stream opening.
        private const val NO_PICTURE_MILLIS = 10_000L
        private const val NO_PICTURE_RECHECK_MILLIS = 250L
        const val LOG_RETENTION_MILLIS = 5 * 60_000L
        const val DISPLAY_CHANGE_DEBOUNCE_MILLIS = 500L
        /** After the video player closes, how long the bars it hid may take to come back (0.55 s in #1180). */
        const val VIDEO_PLAYER_SETTLE_MILLIS = 1_500L
        const val CONFIGURATION_POLL_INTERVAL_MILLIS = 2_000L
        const val RECONNECT_DELAY_MILLIS = 2_000L
        const val IAP_TUNNEL_RECONNECT_DELAY_MILLIS = 15_000L
        const val CONTROLLER_CLOSE_TIMEOUT_MILLIS = 4_000L
        const val WIRED_RESTART_CLOSE_TIMEOUT_MILLIS = 20_000L
        const val AUDIO_CAPTURE_MARKER = "audio-capture.enabled"
        const val AUDIO_CAPTURE_DIRECTORY = "audio-captures"
        const val PROTOCOL_TRACE_PREFIX = "TRACE "
        const val SETTINGS_SWIPE_DISTANCE_DP = 72
        const val SETTINGS_SWIPE_DIRECTION_RATIO = 1.15f
        /** A Galaxy Note20 reported the third finger of a swipe 42 ms after the first. */
        const val SETTINGS_SWIPE_HOLD_MILLIS = 80L
        const val MAX_SETTINGS_MENU_WIDTH_DP = 880
        private const val OVERLAY_SIDE_MARGIN_DP = 24
        private const val OVERLAY_BLOCK_GAP_DP = 16
        private const val OVERLAY_ACTION_GAP_DP = 8
        private const val OVERLAY_ACTION_HEIGHT_DP = 48
        private const val OVERLAY_PANEL_RADIUS_DP = 30
        private const val OVERLAY_GLASS_PILL_RADIUS_DP = OVERLAY_ACTION_HEIGHT_DP / 2
        private const val OVERLAY_RAIL_PILL_RADIUS_DP = 26
        private const val OVERLAY_CARD_RADIUS_DP = 22
        private const val OVERLAY_SEGMENT_RADIUS_DP = 19
        private const val OVERLAY_SEGMENT_ITEM_RADIUS_DP = 16
        private const val OVERLAY_RAIL_MIN_WIDTH_DP = 800
        private const val OVERLAY_RAIL_FONT_MIN_WIDTH_DP = 560
        val NO_VIDEO_BACKGROUND = Color.rgb(0x16, 0x16, 0x18)
    }

    private data class DisplaySize(val width: Int, val height: Int)

    /** Video decoders need even dimensions; an odd window side gives up its last pixel. */
    private fun evenDisplaySize(size: DisplaySize) =
        DisplaySize((size.width / 2 * 2).coerceAtLeast(2), (size.height / 2 * 2).coerceAtLeast(2))
    private data class LogEntry(val timestampMillis: Long, val text: String)
    private data class HotspotStatus(
        val state: String,
        val ssid: String? = null,
        val band: String? = null,
        val channel: Int? = null,
        val backend: String? = null,
    )
}

internal data class CarPlaySessionDisplay(
    val width: Int,
    val height: Int,
    val rotation: Int,
    val hideTopBar: Boolean,
    val hideBottomBar: Boolean,
    // Compare unscaled startup window dimensions, not the scaled video canvas.
    val windowWidth: Int,
    val windowHeight: Int,
    /** The view areas this session declared, or null for the whole screen as one area. */
    val viewAreas: CarPlayViewAreas? = null,
    /** Whether the status bar was on screen when the session started, or null when unknown. */
    val statusBarShown: Boolean? = null,
)

/** DiPlay's full-screen window on the main display as it was last in front, with the screen turn and bars then. */
internal data class CarPlayFrontWindow(
    val width: Int,
    val height: Int,
    val rotation: Int,
    val hideTopBar: Boolean,
    val hideBottomBar: Boolean,
) {
    /**
     * Whether a session that starts while DiPlay is not in front should use this window rather than the
     * [width]x[height] one it has now: the screen has not turned and the saved bars are the same, so the
     * smaller window is only the system bars shown for the app in front (#1219). A window that grew, or a
     * turned screen, keeps its own size.
     */
    fun replaces(width: Int, height: Int, rotation: Int, hideTopBar: Boolean, hideBottomBar: Boolean): Boolean =
        width > 0 && height > 0 && rotation == this.rotation &&
            hideTopBar == this.hideTopBar && hideBottomBar == this.hideBottomBar &&
            width <= this.width && height <= this.height && (width < this.width || height < this.height)
}

/**
 * The driver keeps the status bar, and another window (the head unit's reversing camera) hid it: the window
 * grew by the bar only for a while. A new session at that size stayed scaled down below the returning bar (#643).
 */
internal fun statusBarHiddenByAnotherWindow(display: CarPlaySessionDisplay, width: Int, height: Int,
    statusBarShown: Boolean?): Boolean =
    !display.hideTopBar && display.statusBarShown == true && statusBarShown == false &&
        width == display.windowWidth && height > display.windowHeight

/** Process-local hand-off for keeping the CarPlay session alive while no Activity is visible. */
internal object CarPlayBackgroundSession {
    @Volatile var active = false
    @Volatile var callPopupReady = false
    /** The running session's hotspot: a host that adopts the session never saw its HotspotReady. */
    @Volatile var hotspotReady: CarPlayStatus.HotspotReady? = null
    private var stopAction: (((() -> Unit)) -> Unit)? = null
    private var stopping = false
    private var owner: Any? = null
    @Synchronized fun isOwner(candidate: Any): Boolean = owner === candidate
    @Synchronized fun hasSession(): Boolean = stopAction != null || stopping
    private val stopWaiters = mutableListOf<() -> Unit>()

    fun stop(completion: () -> Unit = {}) {
        val action: (((() -> Unit)) -> Unit)?
        synchronized(this) {
            if (stopping) { stopWaiters.add(completion); return }
            action = stopAction
            if (action != null) { stopping = true; stopWaiters.add(completion) }
        }
        if (action == null) { completion(); return }
        action.invoke {
            val callbacks = synchronized(this) {
                stopping = false
                stopWaiters.toList().also { stopWaiters.clear() }
            }
            callbacks.forEach { it() }
        }
    }

    data class Snapshot(
        val controller: CarPlayController,
        val sink: AndroidMediaSink,
        val width: Int,
        val height: Int,
        val display: CarPlaySessionDisplay,
        val requestedSmallWindowForStream: Boolean?,
    )

    private var controller: CarPlayController? = null
    private var sink: AndroidMediaSink? = null
    private var width = 0
    private var height = 0
    private var display: CarPlaySessionDisplay? = null
    private var requestedSmallWindowForStream: Boolean? = null

    @Synchronized
    fun snapshot(): Snapshot? {
        val currentController = controller ?: return null
        val currentSink = sink ?: return null
        val currentDisplay = display ?: return null
        return Snapshot(currentController, currentSink, width, height, currentDisplay, requestedSmallWindowForStream)
    }

    @Synchronized
    fun store(controller: CarPlayController, sink: AndroidMediaSink, width: Int, height: Int,
        owner: Any, display: CarPlaySessionDisplay, stop: (() -> Unit) -> Unit) {
        StartupPhonePicker.coveredAutomaticQuestion = false
        if (this.controller !== controller) {
            callPopupReady = false
            hotspotReady = null
        }
        this.stopAction = stop
        this.owner = owner
        this.controller = controller
        this.sink = sink
        this.width = width
        this.height = height
        this.display = display
        this.requestedSmallWindowForStream = requestedSmallWindowForStream
    }

    @Synchronized
    fun clear(expected: CarPlayController? = null, keepOwner: Boolean = false) {
        if (expected != null && controller !== expected) return
        controller = null
        sink = null
        if (!keepOwner) { stopAction = null; owner = null }
        active = false
        callPopupReady = false
        hotspotReady = null
        width = 0
        height = 0
        display = null
        requestedSmallWindowForStream = null
    }
}
