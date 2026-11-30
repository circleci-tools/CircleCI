package com.github.unhappychoice.circleci

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import java.net.InetAddress
import java.net.UnknownHostException

object PublicArtifactDnsSpec : Spek({
    test("rejects private and special-use address ranges") {
        listOf(
            "0.0.0.0", "10.0.0.1", "100.64.0.1", "127.1.2.3", "169.254.169.254",
            "172.16.0.1", "192.168.0.1", "198.18.0.1", "224.0.0.1", "::", "::1",
            "::ffff:192.168.0.1", "fc00::1", "fd00::1", "fe80::1", "ff02::1",
        ).forEach { ip ->
            val dns = PublicArtifactDns { listOf(InetAddress.getByName(ip)) }
            assertThrows(UnknownHostException::class.java, { dns.lookup("storage.example") }, ip)
            assertThrows(UnknownHostException::class.java, { checkPublicArtifactLiteral(ip) }, ip)
        }
    }

    test("preserves public IPv4 and IPv6 DNS answers") {
        val addresses = listOf(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("2606:4700::1111"))
        assertEquals(addresses, PublicArtifactDns { addresses }.lookup("storage.example"))
    }
})
