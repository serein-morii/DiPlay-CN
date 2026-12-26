package com.shilapi.xcertplay.orchestration

import android.bluetooth.BluetoothDevice

/**
 * Connection report lines that [CarPlayController] writes, built here so that DiagnosticRedactorTest
 * checks the exact text a saved report receives. They carry counts, states and Android's numeric USB
 * device id only: never a device name, a Bluetooth address or a URL.
 *
 * No field may end in `name`: the redactor drops a whole line with `name=` or `name:` in it, which is
 * how the Bluetooth snapshot went missing from reports (#1151).
 */
object ConnectionDiagnosticLines {
    /** The cached Bluetooth state of the iPhone DiPlay connects to; read-only, no discovery. */
    fun bluetoothSnapshot(
        point: String,
        adapterEnabled: Boolean?,
        bondState: Int,
        cachedServicesReadable: Boolean,
        cachedServiceCount: Int?,
        cachedIap2Service: Boolean?,
    ): String =
        "Bluetooth snapshot point=$point enabled=$adapterEnabled " +
            "bondState=$bondState bond=${bond(bondState)} cachedServicesReadable=$cachedServicesReadable " +
            "cachedServiceCount=${cachedServiceCount ?: "unknown"} " +
            "cachedIap2Service=${cachedIap2Service ?: "unknown"}"

    /** The iPhone DiPlay chose in Settings: whether it is still paired. */
    fun savedBluetoothIphone(bonded: Int, stillPaired: Boolean): String =
        "wireless Bluetooth iPhone choice=saved bonded=$bonded savedStillPaired=$stillPaired"

    /**
     * How many paired iPhones DiPlay saw and how many were connected when it picked one. [connected]
     * counts the ones a Bluetooth profile reports when none answered directly.
     */
    fun automaticBluetoothIphone(bonded: Int, bondedIphones: Int, directlyConnected: Int, connected: Int): String =
        "wireless Bluetooth iPhone choice=automatic bonded=$bonded bondedIPhones=$bondedIphones " +
            "directlyConnected=$directlyConnected connected=$connected"

    /**
     * The address family the next wireless attempt publishes after a failed one: the iPhone opened no
     * connection, or its event connection never arrived (#1392, #1408). [earlierFailures] counts the failed
     * attempts in a row on the [proven] family before this one.
     */
    fun wirelessFamilyAfterFailure(
        published: String,
        next: String,
        eventConnectionMissing: Boolean,
        proven: String?,
        earlierFailures: Int,
    ): String =
        "wireless address family ${if (next == published) "kept" else "flip"} published=$published next=$next " +
            "cause=${if (eventConnectionMissing) "no_event_connection" else "no_tcp"} " +
            "proven=${proven ?: "none"} earlierFailures=$earlierFailures"

    /** A CarPlay session started over [family] while [published] was published on this hotspot. */
    fun wirelessFamilyProven(family: String, published: String?): String =
        "wireless address family proven=$family published=${published ?: "none"}"

    /**
     * A USB attach or detach of an iPhone. Android gives each enumeration a new [deviceId], so a cable
     * that keeps dropping shows as a run of attaches with rising ids (#1216).
     */
    fun usbIphone(attached: Boolean, deviceId: Int, attaches: Int, detaches: Int, permissionRequested: Boolean? = null): String =
        "USB iPhone ${if (attached) "attached" else "detached"} deviceId=$deviceId " +
            "attaches=$attaches detaches=$detaches" +
            (permissionRequested?.let { " permissionRequested=$it" } ?: "")

    /**
     * One window of wired USB network traffic (NcmLinkStats), about every five seconds while frames move (#1177).
     * `out` is DiPlay to the iPhone: frames the link took and their bytes, frames it did not take (`outDropped`
     * counts every such write, one that timed out or one that failed, not only the 2 s timeouts), the longest
     * bulk OUT write and the time spent in all of them. `in` is the iPhone to DiPlay: bulk IN completions and
     * their bytes, frames handed on, and the longest wait between completions. The times are wall time on the
     * pump threads, so a pump that waits for the CPU reads the same as a slow link.
     */
    fun ncmLinkStats(
        outFrames: Int,
        outBytes: Long,
        outDropped: Int,
        outWriteMaxMs: Long,
        outWriteTotalMs: Long,
        inReads: Int,
        inBytes: Long,
        inFrames: Int,
        inGapMaxMs: Long,
        windowMs: Long,
    ): String =
        "$NCM_LINK_STATS outFrames=$outFrames outBytes=$outBytes outDropped=$outDropped " +
            "outWriteMaxMs=$outWriteMaxMs outWriteTotalMs=$outWriteTotalMs inReads=$inReads inBytes=$inBytes " +
            "inFrames=$inFrames inGapMaxMs=$inGapMaxMs windowMs=$windowMs"

    /**
     * True for a report line that carries [ncmLinkStats]. A running link repeats that line, so it is written
     * only while the CarPlay screen's log is open: the few lines a log still takes after it closed are for
     * teardown evidence (SessionLogFile.appendAfterClose).
     */
    fun isNcmLinkStats(line: String): Boolean = " $NCM_LINK_STATS " in line

    /**
     * One line from each wired USB network pump thread ([pump] is `in` or `out`) when it starts (#1177): the
     * scheduling priority the thread really has after it asked for audio priority, read back on that thread
     * (-16 is audio priority, 0 the default; `unknown` when the read failed), and the class of the exception
     * when Android refused the raise.
     */
    fun ncmPumpPriority(pump: String, nice: Int?, refused: String? = null): String =
        "NCM pump priority pump=$pump nice=${nice ?: "unknown"}" + (refused?.let { " refused=$it" } ?: "")

    /**
     * One of the first notifications of the iPhone's wired USB network function, as DiPlay read it (#889): its
     * number on this connection, its size, the CDC notification [code] and [value] (code 0x0 with value 1 says the
     * network is connected, 0x2a gives its speed; `unknown` when it is too short to have them), and the time since
     * DiPlay opened the USB network bridge.
     */
    fun ncmStatusNotification(number: Int, bytes: Int, code: Int?, value: Int?, sinceBridgeMs: Long): String =
        "NCM status notification number=$number bytes=$bytes " +
            "code=${code?.let { "0x" + it.toString(16) } ?: "unknown"} value=${value ?: "unknown"} " +
            "sinceBridgeMs=$sinceBridgeMs"

    /**
     * When the iPhone took DiPlay's first frame on the wired USB network, or that it had taken none when DiPlay
     * closed the bridge (#889). [droppedFrames] counts the frames it did not take before that: 0 on a link that never
     * opened means DiPlay had nothing to send yet, and 0 on an opened one that it may have been open earlier.
     * [statusReads] and [statusNotifications] count the reads of the status endpoint and the notifications they
     * brought until then, so a report shows whether the link waited for them. [statusInterval] is the endpoint's raw
     * bInterval: at high speed 11 means a poll every 128 ms.
     */
    fun ncmLinkOpening(
        opened: Boolean,
        sinceBridgeMs: Long,
        droppedFrames: Int,
        statusReads: Int,
        statusNotifications: Int,
        statusInterval: Int,
    ): String =
        "NCM bulk-out opened=$opened sinceBridgeMs=$sinceBridgeMs droppedFrames=$droppedFrames " +
            "statusReads=$statusReads statusNotifications=$statusNotifications statusInterval=$statusInterval"

    fun bond(bondState: Int): String = when (bondState) {
        BluetoothDevice.BOND_NONE -> "NONE"
        BluetoothDevice.BOND_BONDING -> "BONDING"
        BluetoothDevice.BOND_BONDED -> "BONDED"
        else -> "UNKNOWN"
    }

    private const val NCM_LINK_STATS = "NCM link stats"
}
