package com.shilapi.xcertplay.network

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

internal fun wirelessHostAddress(addresses: List<InetAddress>, interfaceIndex: Int): InetAddress? {
    val selected = HotspotAddressPolicy.select(addresses) ?: return null
    if (selected is Inet6Address && interfaceIndex > 0) {
        return Inet6Address.getByAddress(null, selected.address, interfaceIndex)
    }
    return selected
}

/** Station LAN discovery must cover IPv4 multicast as well as scoped link-local IPv6. */
internal fun existingWifiHostAddresses(addresses: List<InetAddress>, interfaceIndex: Int): List<InetAddress> {
    val ipv4 = addresses.firstOrNull {
        it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress &&
            !it.isAnyLocalAddress && !it.isMulticastAddress
    }
    val ipv6 = if (interfaceIndex > 0) {
        addresses.filterIsInstance<Inet6Address>().firstOrNull { it.isLinkLocalAddress }?.let {
            Inet6Address.getByAddress(null, it.address, interfaceIndex)
        }
    } else {
        null
    }
    return listOfNotNull(ipv4, ipv6)
}

/**
 * The addresses wireless StartSession offers the iPhone. Without [offerAll] that is [published]
 * alone, one family per attempt. With it, [published] still comes first, so the family choice and
 * its flip decide the first entry; the other [served] addresses, which are the ones with a
 * listener, follow when an iPhone can reach them. The scope id never goes on the wire, so a
 * scoped and an unscoped copy of one address are one entry.
 */
internal fun startSessionHostAddresses(
    published: InetAddress,
    served: List<InetAddress>,
    offerAll: Boolean,
): List<InetAddress> {
    if (!offerAll) return listOf(published)
    val others = served.filter {
        (it !is Inet6Address || it.scopeId != 0) && HotspotAddressPolicy.select(listOf(it)) != null
    }
    return (listOf(published) + others).distinctBy { it.hostAddress?.substringBefore('%') ?: it }
}

/**
 * What the "wireless endpoint" line of a report says about [offered]: families in order, never an
 * address. [offerAll] is part of it because one family alone does not show whether the driver opted
 * in: Wi-Fi Direct starts with a single listener address, so there is nothing more to offer.
 */
internal fun startSessionAddressSummary(offered: List<InetAddress>, offerAll: Boolean): String {
    val families = offered.map { if (it is Inet6Address) HotspotAddressPolicy.FAMILY_IPV6 else HotspotAddressPolicy.FAMILY_IPV4 }
    return "addressCount=${offered.size} family=${families.firstOrNull() ?: "none"} " +
        "families=${families.joinToString(",")} offerAll=$offerAll"
}
