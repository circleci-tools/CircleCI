package com.github.unhappychoice.circleci

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import java.net.InetAddress
import java.net.UnknownHostException

object PublicArtifactDnsSpec : Spek({
    test("rejects private and special-use address ranges") {
        listOf(
            "0.0.0.0", "10.0.0.1", "100.64.0.1", "127.1.2.3", "169.254.169.254",
            "100.127.255.255", "172.16.0.1", "172.31.255.255", "192.168.0.1",
            "192.0.0.1", "192.0.2.1", "192.88.99.1", "198.18.0.1", "198.19.255.255",
            "198.51.100.1", "203.0.113.1", "224.0.0.1", "::", "::1",
            "::ffff:192.168.0.1", "fc00::1", "fd00::1", "fe80::1", "ff02::1",
            "1fff:ffff::1", "4000::1", "2001:1ff::1", "2001:db8::1", "2002::1", "3fff:fff::1",
        ).forEach { ip ->
            val dns = PublicArtifactDns { listOf(InetAddress.getByName(ip)) }
            assertThrows(UnknownHostException::class.java, { dns.lookup("storage.example") }, ip)
            assertThrows(UnknownHostException::class.java, { checkPublicArtifactLiteral(ip) }, ip)
        }
    }

    test("accepts addresses adjacent to blocked ranges and preserves DNS answer order") {
        val publicAddresses = listOf(
            "100.63.255.255", "100.128.0.0", "169.253.255.255", "172.15.255.255", "172.32.0.0",
            "192.0.3.0", "192.88.100.0", "192.167.255.255", "198.17.255.255", "198.20.0.0",
            "198.51.101.0", "203.0.114.0", "203.1.113.1", "223.255.255.255",
            "2000::1", "2001:200::1", "2001:db7::1", "2001:db9::1", "2003::1", "3ffe:fff::1", "3fff:1000::1",
        )
        val addresses = publicAddresses.map(InetAddress::getByName)
        assertEquals(addresses, PublicArtifactDns { addresses }.lookup("storage.example"))
        publicAddresses.forEach { ip -> assertDoesNotThrow { checkPublicArtifactLiteral(ip) } }
    }

    test("rejects malformed numeric IPv4 literals before address resolution") {
        listOf("127.1", "127.0.0.01", "127.0.0.256", "127.0.0.2147483648", "127..0.1", "127.0.0.1.0").forEach { host ->
            val error = assertThrows(UnknownHostException::class.java) { checkPublicArtifactLiteral(host) }
            assertEquals("Invalid artifact IP address: $host", error.message)
        }
    }
})
