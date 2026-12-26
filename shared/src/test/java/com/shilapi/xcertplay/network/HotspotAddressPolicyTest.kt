package com.shilapi.xcertplay.network

import java.net.Inet6Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class HotspotAddressPolicyTest {
    private fun address(text: String): InetAddress = InetAddress.getByName(text)

    @Test
    fun theReachableIpv4AddressWinsOverTheLinkLocalOneTheFrameworkListsFirst() {
        val linkLocal = address("fe80::e0dc:ffff:fe5b:c6d1")
        val ipv4 = address("192.168.49.1")

        assertEquals(ipv4, HotspotAddressPolicy.select(listOf(linkLocal, ipv4)))
    }

    @Test
    fun addressesAnIphoneCannotReachAreIgnored() {
        val ipv4 = address("192.168.49.1")

        assertEquals(
            ipv4,
            HotspotAddressPolicy.select(
                listOf(address("127.0.0.1"), address("0.0.0.0"), address("169.254.11.4"), ipv4),
            ),
        )
    }

    @Test
    fun linkLocalIpv6IsStillBetterThanNothingOnAFrameworkWithoutIpv4() {
        val linkLocal = address("fe80::e0dc:ffff:fe5b:c6d1")

        assertEquals(linkLocal, HotspotAddressPolicy.select(listOf(linkLocal)))
    }

    @Test
    fun theFirstIpv4AddressIsKeptWhenTheInterfaceHasSeveral() {
        val first = address("192.168.49.1")
        val second = address("192.168.49.2")

        assertEquals(first, HotspotAddressPolicy.select(listOf(first, second)))
    }

    @Test
    fun anEmptyInterfaceHasNoAddress() {
        assertNull(HotspotAddressPolicy.select(emptyList()))
    }

    @Test
    fun preferredIpv6PromotesTheLinkLocalAddressOverUsableIpv4() {
        val ipv4 = address("192.168.49.1")
        val linkLocal = address("fe80::e0dc:ffff:fe5b:c6d1")

        assertEquals(
            linkLocal,
            HotspotAddressPolicy.select(listOf(ipv4, linkLocal), HotspotAddressPolicy.FAMILY_IPV6),
        )
    }

    @Test
    fun preferredIpv6FallsBackToTheBaseOrderWhenTheInterfaceHasNoLinkLocal() {
        val ipv4 = address("192.168.49.1")

        assertEquals(
            ipv4,
            HotspotAddressPolicy.select(listOf(ipv4), HotspotAddressPolicy.FAMILY_IPV6),
        )
    }

    @Test
    fun preferredIpv4AndUnknownPreferencesKeepTheBaseOrder() {
        val linkLocal = address("fe80::e0dc:ffff:fe5b:c6d1")
        val ipv4 = address("192.168.49.1")

        assertEquals(
            ipv4,
            HotspotAddressPolicy.select(listOf(linkLocal, ipv4), HotspotAddressPolicy.FAMILY_IPV4),
        )
        assertEquals(ipv4, HotspotAddressPolicy.select(listOf(linkLocal, ipv4), "IPv9"))
        assertEquals(ipv4, HotspotAddressPolicy.select(listOf(linkLocal, ipv4), null))
    }

    @Test
    fun familyParsingAcceptsOnlyTheTwoPublishedFamilies() {
        assertEquals(HotspotAddressPolicy.FAMILY_IPV6, HotspotAddressPolicy.parseFamily("IPv6"))
        assertEquals(HotspotAddressPolicy.FAMILY_IPV4, HotspotAddressPolicy.parseFamily("IPv4"))
        assertNull(HotspotAddressPolicy.parseFamily("ipv6"))
        assertNull(HotspotAddressPolicy.parseFamily(null))
        assertEquals(
            HotspotAddressPolicy.FAMILY_IPV4,
            HotspotAddressPolicy.flipFamily(HotspotAddressPolicy.FAMILY_IPV6),
        )
        assertEquals(
            HotspotAddressPolicy.FAMILY_IPV6,
            HotspotAddressPolicy.flipFamily(HotspotAddressPolicy.FAMILY_IPV4),
        )
    }

    @Test
    fun theAlternateCandidateIsTheFirstUsableAddressOfTheOtherFamily() {
        val ipv4 = address("192.168.49.1")
        val secondIpv4 = address("192.168.49.9")
        val linkLocal = address("fe80::e0dc:ffff:fe5b:c6d1")

        assertEquals(
            linkLocal,
            HotspotAddressPolicy.alternateFamilyCandidate(listOf(ipv4, secondIpv4, linkLocal), ipv4),
        )
        assertEquals(
            ipv4,
            HotspotAddressPolicy.alternateFamilyCandidate(listOf(linkLocal, ipv4), linkLocal),
        )
    }

    @Test
    fun noAlternateCandidateWhenTheInterfaceHasOneFamilyOnly() {
        val ipv4 = address("192.168.49.1")

        assertNull(HotspotAddressPolicy.alternateFamilyCandidate(listOf(ipv4), ipv4))
        val linkLocal = address("fe80::e0dc:ffff:fe5b:c6d1")

        assertNull(HotspotAddressPolicy.alternateFamilyCandidate(listOf(linkLocal), linkLocal))
    }

    private fun scoped(text: String, scope: Int): InetAddress = Inet6Address.getByAddress(null, address(text).address, scope)

    @Test
    fun theSelectedHostStaysPublishedWhileItHasAListener() {
        val linkLocal = scoped("fe80::e0dc:ffff:fe5b:c6d1", 7)
        val ipv4 = address("192.168.1.20")

        assertSame(linkLocal, HotspotAddressPolicy.publishedAfterBind(linkLocal, listOf(linkLocal, ipv4)))
        // The scan and the network snapshot can carry the same address with another scope object.
        assertSame(linkLocal, HotspotAddressPolicy.publishedAfterBind(linkLocal, listOf(scoped("fe80::e0dc:ffff:fe5b:c6d1", 7), ipv4)))
    }

    @Test
    fun aRefusedIpv6HostIsReplacedByTheServedIpv4Address() {
        val ipv4 = address("192.168.1.20")

        assertSame(ipv4, HotspotAddressPolicy.publishedAfterBind(scoped("fe80::e0dc:ffff:fe5b:c6d1", 7), listOf(ipv4)))
    }

    @Test
    fun aRefusedIpv4HostIsReplacedOnlyByAnAddressAnIphoneCanReach() {
        val ipv4 = address("192.168.1.20")
        val linkLocal = scoped("fe80::e0dc:ffff:fe5b:c6d1", 7)

        assertSame(linkLocal, HotspotAddressPolicy.publishedAfterBind(ipv4, listOf(linkLocal)))
        assertNull(HotspotAddressPolicy.publishedAfterBind(ipv4, listOf(address("fe80::e0dc:ffff:fe5b:c6d1"))))
        assertNull(HotspotAddressPolicy.publishedAfterBind(ipv4, listOf(address("127.0.0.1"))))
        assertNull(HotspotAddressPolicy.publishedAfterBind(ipv4, emptyList()))
    }

    private val v4 = HotspotAddressPolicy.FAMILY_IPV4
    private val v6 = HotspotAddressPolicy.FAMILY_IPV6

    @Test
    fun theFamilyAfterAFailedAttempt() {
        fun proven(family: String, failures: Int = 0) = ProvenAddressFamily("wlan0", family, failures)
        fun next(family: String, proven: ProvenAddressFamily? = null) = NextAddressFamily(family, proven)
        val lastFailure = HotspotAddressPolicy.PROVEN_FAMILY_FAILURES - 1

        class Case(
            val name: String,
            val published: String,
            val alternate: String?,
            val connectedOver: String?,
            val proven: ProvenAddressFamily?,
            val expected: NextAddressFamily?,
        )
        for (case in listOf(
            // Nothing proven: every failure moves to the other family, as before #1392.
            Case("no TCP, nothing proven, IPv4", v4, v6, null, null, next(v6)),
            Case("no TCP, nothing proven, IPv6", v6, v4, null, null, next(v4)),
            Case("no event connection, nothing proven", v4, v6, v4, null, next(v6)),
            // #1392: a proven family survives one failure of either kind and is left at the limit.
            Case("no TCP, proven, first failure", v4, v6, null, proven(v4), next(v4, proven(v4, 1))),
            Case("no TCP, proven, at the limit", v4, v6, null, proven(v4, lastFailure), next(v6, proven(v4))),
            Case("no event connection, proven, first failure", v4, v6, v4, proven(v4), next(v4, proven(v4, 1))),
            Case("no event connection, proven, at the limit", v4, v6, v4, proven(v4, lastFailure), next(v6, proven(v4))),
            // The other family's turn is one attempt.
            Case("no TCP on the family that is not proven", v6, v4, null, proven(v4), next(v4, proven(v4))),
            Case("no event connection on the family that is not proven", v4, v6, v4, proven(v6), next(v6, proven(v6))),
            // Nothing to choose: what is saved stays.
            Case("one family only, nothing proven", v4, null, null, null, null),
            Case("one family only, proven", v4, null, null, proven(v4, lastFailure), null),
            Case("one family only, no event connection", v4, null, v4, null, null),
            Case("no event connection over the family that is not published", v4, v6, v6, null, null),
            Case("no event connection over the family that is not published, proven", v4, v6, v6, proven(v4, lastFailure), null),
        )) {
            assertEquals(
                case.name,
                case.expected,
                HotspotAddressPolicy.afterFailedAttempt(case.published, case.alternate, case.connectedOver, case.proven),
            )
        }
    }

    @Test
    fun aProvenFamilyThatStopsWorkingLeavesTheOtherEveryThirdAttempt() {
        var published = v4
        var saved = ProvenAddressFamily("eth0.11", v4).save()
        val turns = mutableListOf<String>()
        repeat(7) {
            turns += published
            // Every automatic retry, and every restart of DiPlay, knows only what was saved.
            val next = HotspotAddressPolicy.afterFailedAttempt(
                published, HotspotAddressPolicy.flipFamily(published), null, ProvenAddressFamily.restore(saved, "eth0.11"),
            )!!
            published = next.family
            saved = next.proven!!.save()
        }
        assertEquals(listOf(v4, v4, v6, v4, v4, v6, v4), turns)
    }

    @Test
    fun aProvenFamilyIsRestoredOnlyForTheInterfaceItWasProvenOn() {
        val proven = ProvenAddressFamily("eth0.11", v4, 1)
        assertEquals(proven, ProvenAddressFamily.restore(proven.save(), "eth0.11"))
        assertNull(ProvenAddressFamily.restore(proven.save(), "eth0.3"))
        assertNull(ProvenAddressFamily.restore(proven.save(), null))
        for (unreadable in listOf(null, "", "IPv4", "IPv4 0", "IPv4 x eth0.11", "IPv4 -1 eth0.11", "IPv9 0 eth0.11")) {
            assertNull(unreadable, ProvenAddressFamily.restore(unreadable, "eth0.11"))
        }
    }

    // Some head units give every new Wi-Fi Direct group the next number. Without this they would never have a proof.
    @Test
    fun aProvenFamilyHoldsForEveryNumberOfAWifiDirectGroup() {
        val saved = ProvenAddressFamily("p2p-wlan0-3", v4, 1).save()
        assertEquals(ProvenAddressFamily("p2p-wlan0-12", v4, 1), ProvenAddressFamily.restore(saved, "p2p-wlan0-12"))
        assertNull(ProvenAddressFamily.restore(saved, "p2p-wlan1-3"))
        assertNull(ProvenAddressFamily.restore(saved, "wlan0"))
        // The name Android falls back to when the longer one does not fit.
        assertEquals(ProvenAddressFamily("p2p-4", v6), ProvenAddressFamily.restore(ProvenAddressFamily("p2p-3", v6).save(), "p2p-4"))
        for (other in listOf("p2p0" to "p2p1", "wlan-0" to "wlan-1", "eth0.3" to "eth0.11")) {
            assertNull(other.toString(), ProvenAddressFamily.restore(ProvenAddressFamily(other.first, v4).save(), other.second))
        }
    }
}
