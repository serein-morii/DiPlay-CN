package com.shilapi.xcertplay.network

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

internal object HotspotAddressPolicy {
    const val FAMILY_IPV4 = "IPv4"
    const val FAMILY_IPV6 = "IPv6"

    /** Failed attempts in a row that end a proven family's turn; one alone never does. */
    const val PROVEN_FAMILY_FAILURES = 2

    fun parseFamily(raw: String?): String? = when (raw) {
        FAMILY_IPV4 -> FAMILY_IPV4
        FAMILY_IPV6 -> FAMILY_IPV6
        else -> null
    }

    fun flipFamily(family: String): String = if (family == FAMILY_IPV6) FAMILY_IPV4 else FAMILY_IPV6

    fun familyOf(address: InetAddress): String = if (address is Inet6Address) FAMILY_IPV6 else FAMILY_IPV4

    fun select(addresses: List<InetAddress>): InetAddress? {
        var linkLocal: InetAddress? = null
        for (address in addresses) {
            if (address is Inet4Address && usable(address)) {
                return address
            }
            if (address is Inet6Address && address.isLinkLocalAddress && linkLocal == null) {
                linkLocal = address
            }
        }
        return linkLocal
    }

    fun select(addresses: List<InetAddress>, preferredFamily: String?): InetAddress? {
        if (preferredFamily != FAMILY_IPV6) {
            return select(addresses)
        }
        for (address in addresses) {
            if (address is Inet6Address && address.isLinkLocalAddress) {
                return address
            }
        }
        return select(addresses)
    }

    fun alternateFamilyCandidate(addresses: List<InetAddress>, published: InetAddress): InetAddress? {
        val publishedIsIpv6 = published is Inet6Address
        var linkLocal: InetAddress? = null
        for (address in addresses) {
            if (address is Inet4Address && usable(address) && publishedIsIpv6) {
                return address
            }
            if (address is Inet6Address && address.isLinkLocalAddress && !publishedIsIpv6 && linkLocal == null) {
                linkLocal = address
            }
        }
        return if (publishedIsIpv6) null else linkLocal
    }

    /**
     * The address to publish once the listener is up: [selected] while it has a listener,
     * otherwise the best served address an iPhone can reach (#1356). Null when none is left.
     */
    fun publishedAfterBind(selected: InetAddress, served: List<InetAddress>): InetAddress? {
        if (served.any { it == selected }) return selected
        return select(served.filter { it !is Inet6Address || it.scopeId != 0 })
    }

    /**
     * The family to publish next, after the attempt that published [published] failed in one of two ways:
     * the iPhone opened no connection ([connectedOver] is null), or it reached the session SETUP over
     * [connectedOver] and its event connection never arrived, as behind a firewall that drops high ports
     * of one family (#1408).
     *
     * [alternate] is the other family, or null while the interface has no address of it. With nothing
     * [proven] on this hotspot, each failure moves to it. A proven family is left only after
     * [PROVEN_FAMILY_FAILURES] failures in a row, and then for one attempt: a single failure is often an
     * iPhone that was not on the hotspot yet, and a turn of a family that cannot work costs 30 s (#1392).
     *
     * Null when the failure gives nothing to choose; what is saved then stays as it is.
     */
    fun afterFailedAttempt(
        published: String,
        alternate: String?,
        connectedOver: String?,
        proven: ProvenAddressFamily?,
    ): NextAddressFamily? {
        if (alternate == null) return null
        // The listener serves both families, so the iPhone can come over the one that is not published.
        // Its missing event connection then says nothing against the published one.
        if (connectedOver != null && connectedOver != published) return null
        if (proven == null || proven.family != published) return NextAddressFamily(alternate, proven)
        val failures = proven.failures + 1
        return if (failures < PROVEN_FAMILY_FAILURES) {
            NextAddressFamily(published, proven.copy(failures = failures))
        } else {
            NextAddressFamily(alternate, proven.copy(failures = 0))
        }
    }

    private fun usable(address: InetAddress): Boolean =
        !address.isLoopbackAddress && !address.isAnyLocalAddress && !address.isLinkLocalAddress &&
            !address.isMulticastAddress
}

/** What [HotspotAddressPolicy.afterFailedAttempt] decided: the family to publish and the proof to keep. */
internal data class NextAddressFamily(val family: String, val proven: ProvenAddressFamily?)

/**
 * The address family that last carried a CarPlay session on [interfaceName], and how many attempts in a
 * row have failed on it since. Saved, because each automatic retry is a new controller and a head unit can
 * end DiPlay between two attempts.
 */
internal data class ProvenAddressFamily(val interfaceName: String, val family: String, val failures: Int = 0) {
    fun save(): String = "$family $failures ${withoutGroupNumber(interfaceName)}"

    companion object {
        private val WIFI_DIRECT_GROUP = Regex("^(p2p(?:-.+)?)-\\d+$")

        /**
         * Some head units number each new Wi-Fi Direct group (p2p-wlan0-3). It is the same hotspot, so the proof
         * holds for the next number.
         */
        private fun withoutGroupNumber(interfaceName: String): String = interfaceName.replace(WIFI_DIRECT_GROUP, "$1")

        /** Null when nothing readable is [saved], or when it was proven on another interface. */
        fun restore(saved: String?, interfaceName: String?): ProvenAddressFamily? {
            val parts = saved?.split(' ', limit = 3)?.takeIf { it.size == 3 } ?: return null
            val family = HotspotAddressPolicy.parseFamily(parts[0]) ?: return null
            val failures = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            if (interfaceName == null || parts[2] != withoutGroupNumber(interfaceName)) return null
            return ProvenAddressFamily(interfaceName, family, failures)
        }
    }
}
