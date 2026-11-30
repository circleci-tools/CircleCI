package com.github.unhappychoice.circleci

import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException

internal class PublicArtifactDns(private val delegate: Dns) : Dns {
  override fun lookup(hostname: String): List<InetAddress> {
    val addresses = delegate.lookup(hostname)
    checkPublicArtifactAddresses(hostname, addresses)
    return addresses
  }
}

// OkHttp routes IP literals directly without invoking its DNS implementation.
internal fun checkPublicArtifactLiteral(host: String) {
  val address = when {
    ':' in host -> InetAddress.getByName(host)
    host.all { it in '0'..'9' || it == '.' } -> parseArtifactIpv4(host)
    else -> return
  }
  checkPublicArtifactAddresses(host, listOf(address))
}

private fun parseArtifactIpv4(host: String): InetAddress {
  val parts = host.split('.')
  val octets = parts.mapNotNull { part -> part.toUByteOrNull()?.takeIf { it.toString() == part } }
  if (parts.size != 4 || octets.size != 4) {
    throw UnknownHostException("Invalid artifact IP address: $host")
  }
  return InetAddress.getByAddress(octets.map(UByte::toByte).toByteArray())
}

private fun checkPublicArtifactAddresses(host: String, addresses: List<InetAddress>) {
  if (addresses.any { !it.isPublicArtifactAddress() }) {
    throw UnknownHostException("Artifact host resolves to a non-public address: $host")
  }
}

private fun InetAddress.isPublicArtifactAddress(): Boolean {
  val bytes = address.map { it.toInt() and 0xff }
  // InetAddress exposes four bytes for IPv4 and sixteen for IPv6.
  return if (bytes.size == 4) {
    isPublicIpv4(bytes[0], bytes[1], bytes[2])
  } else {
    isPublicIpv6(bytes[0], bytes[1], bytes[2], bytes[3])
  }
}

private fun isPublicIpv4(first: Int, second: Int, third: Int): Boolean = when {
  first == 0 || first == 10 || first == 127 || first >= 224 -> false
  first == 100 && second in 64..127 -> false
  first == 169 && second == 254 -> false
  first == 172 && second in 16..31 -> false
  first == 192 && second == 168 -> false
  first == 192 && second == 0 && third in listOf(0, 2) -> false
  first == 192 && second == 88 && third == 99 -> false
  first == 198 && second in 18..19 -> false
  first == 198 && second == 51 && third == 100 -> false
  first == 203 && second == 0 && third == 113 -> false
  else -> true
}

private fun isPublicIpv6(first: Int, second: Int, third: Int, fourth: Int): Boolean = when {
  first !in 0x20..0x3f -> false
  first == 0x20 && second == 0x01 && (third < 2 || (third == 0x0d && fourth == 0xb8)) -> false
  first == 0x20 && second == 0x02 -> false
  first == 0x3f && second == 0xff && third < 16 -> false
  else -> true
}
