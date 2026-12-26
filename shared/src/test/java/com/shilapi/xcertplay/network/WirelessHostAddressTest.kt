package com.shilapi.xcertplay.network

import java.net.Inet6Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class WirelessHostAddressTest {
    @Test fun manualApPrefersIpv4WhenTheAccessPointHasOne() {
        val ipv4 = ip("192.168.43.1")
        assertEquals(ipv4, wirelessHostAddress(listOf(ipv4, ip("fe80::1234")), 7))
        assertEquals(ipv4, wirelessHostAddress(listOf(ip("fe80::1234"), ipv4), 7))
    }

    @Test fun scopedLinkLocalIsUsedWhenTheAccessPointHasNoIpv4() {
        val result = wirelessHostAddress(listOf(ip("fe80::1234")), 7) as Inet6Address
        assertTrue(result.isLinkLocalAddress)
        assertEquals(7, result.scopeId)
    }

    @Test fun replacesScopeFromAnotherInterface() {
        val wrongScope = Inet6Address.getByAddress(null, ip("fe80::1234").address, 3)
        assertEquals(8, (wirelessHostAddress(listOf(wrongScope), 8) as Inet6Address).scopeId)
    }

    @Test fun unusableAddressesAreIgnored() {
        val ipv4 = ip("192.168.43.1")
        assertEquals(ipv4, wirelessHostAddress(listOf(ip("::1"), ip("2001:db8::1"), ipv4), 7))
        assertNull(wirelessHostAddress(listOf(ip("0.0.0.0"), ip("127.0.0.1"), ip("224.0.0.251")), 7))
        assertNull(wirelessHostAddress(listOf(ip("::1"), ip("2001:db8::1")), 7))
    }

    @Test fun stationDiscoveryCoversBothFamiliesWhileTheEndpointIsIpv4() {
        val addresses = listOf(ip("fe80::1234"), ip("192.168.128.10"), ip("2001:db8::1"))
        val hosts = existingWifiHostAddresses(addresses, 7)
        assertEquals(ip("192.168.128.10"), hosts.first())
        assertEquals(7, (hosts.last() as Inet6Address).scopeId)
        assertEquals(ip("192.168.128.10"), wirelessHostAddress(addresses, 7))
    }

    @Test fun stationDiscoveryRejectsUnusableAddressesAndUnscopedIpv6() {
        assertEquals(emptyList<InetAddress>(), existingWifiHostAddresses(
            listOf(ip("0.0.0.0"), ip("127.0.0.1"), ip("169.254.1.2"), ip("224.0.0.251"), ip("2001:db8::1")), 7))
        assertEquals(listOf(ip("192.0.2.10")), existingWifiHostAddresses(
            listOf(ip("fe80::1"), ip("192.0.2.10")), 0))
        assertEquals(7, (existingWifiHostAddresses(listOf(ip("fe80::1")), 7).single() as Inet6Address).scopeId)
    }

    @Test fun startSessionOffersOnlyThePublishedAddressUnlessTheDriverOptedIn() {
        // The default: one family per attempt, so the IPv4/IPv6 flip decides what the iPhone sees.
        val ipv4 = ip("192.168.43.1")
        val linkLocal = scoped("fe80::1234", 7)
        assertEquals(listOf(ipv4), startSessionHostAddresses(ipv4, listOf(ipv4, linkLocal), offerAll = false))
        assertEquals(listOf(linkLocal), startSessionHostAddresses(linkLocal, listOf(ipv4, linkLocal), offerAll = false))
        assertEquals(listOf(ipv4), startSessionHostAddresses(ipv4, emptyList(), offerAll = false))
    }

    @Test fun optedInStartSessionOffersThePublishedAddressFirstThenTheOtherServedOnes() {
        val ipv4 = ip("192.168.43.1")
        val linkLocal = scoped("fe80::1234", 7)
        assertEquals(listOf(ipv4, linkLocal), startSessionHostAddresses(ipv4, listOf(ipv4, linkLocal), offerAll = true))
        // After a family flip the IPv6 address is published, so it leads whatever the served order is.
        assertEquals(listOf(linkLocal, ipv4), startSessionHostAddresses(linkLocal, listOf(ipv4, linkLocal), offerAll = true))
        assertEquals(listOf(linkLocal, ipv4), startSessionHostAddresses(linkLocal, listOf(linkLocal, ipv4), offerAll = true))
        assertEquals(listOf(ipv4), startSessionHostAddresses(ipv4, listOf(ipv4), offerAll = true))
    }

    @Test fun optedInStartSessionNeverOffersAnAddressWithoutAListener() {
        // The kernel refused the link-local address (#1356): it is not served, so it is not offered.
        val ipv4 = ip("192.168.43.1")
        assertEquals(listOf(ipv4), startSessionHostAddresses(ipv4, listOf(ipv4), offerAll = true))
        assertEquals(listOf(ipv4), startSessionHostAddresses(ipv4, emptyList(), offerAll = true))
    }

    @Test fun optedInStartSessionCollapsesScopedAndUnscopedCopiesOfOneAddress() {
        val ipv4 = ip("192.168.43.1")
        val linkLocal = scoped("fe80::1234", 7)
        val offered = startSessionHostAddresses(
            linkLocal, listOf(ip("fe80::1234"), scoped("fe80::1234", 9), ipv4), offerAll = true)
        assertEquals(listOf(linkLocal, ipv4), offered)
        assertEquals(7, (offered.first() as Inet6Address).scopeId)
    }

    @Test fun optedInStartSessionLeavesOutServedAddressesAnIphoneCannotReach() {
        val ipv4 = ip("192.168.43.1")
        assertEquals(listOf(ipv4), startSessionHostAddresses(ipv4, listOf(
            ipv4, ip("127.0.0.1"), ip("169.254.1.2"), ip("fe80::1234"), ip("2001:db8::1"), ip("::1")), offerAll = true))
    }

    @Test fun theReportLineNamesTheOfferedFamiliesInOrderAndWhetherTheDriverOptedIn() {
        val ipv4 = ip("192.168.43.1")
        val linkLocal = scoped("fe80::1234", 7)
        assertEquals("addressCount=1 family=IPv4 families=IPv4 offerAll=false",
            startSessionAddressSummary(listOf(ipv4), offerAll = false))
        assertEquals("addressCount=2 family=IPv6 families=IPv6,IPv4 offerAll=true",
            startSessionAddressSummary(listOf(linkLocal, ipv4), offerAll = true))
        // Wi-Fi Direct listens on one address at first, so an opted-in attempt still offers one.
        assertEquals("addressCount=1 family=IPv4 families=IPv4 offerAll=true",
            startSessionAddressSummary(startSessionHostAddresses(ipv4, listOf(ipv4), offerAll = true), offerAll = true))
    }

    private fun ip(value: String) = InetAddress.getByName(value)
    private fun scoped(value: String, scope: Int) = Inet6Address.getByAddress(null, ip(value).address, scope)
}
