package dev.timurt.simplerecord.macsync.net

import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

object LocalAddress {
    /** Home network only: private IPv4, link-local, IPv6 unique local. The Mac client refuses anything else. */
    fun isLocal(address: InetAddress): Boolean {
        if (address.isSiteLocalAddress || address.isLinkLocalAddress) return true
        if (address is Inet6Address) return (address.address[0].toInt() and 0xFE) == 0xFC
        return false
    }

    /** The phone's own addresses in its Wi-Fi networks, with their prefix lengths; a VPN on top does not hide them. */
    fun wifi(cm: ConnectivityManager): List<LinkAddress> {
        @Suppress("DEPRECATION")
        return cm.allNetworks.filter { n ->
            val caps = cm.getNetworkCapabilities(n)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }.flatMap { n -> cm.getLinkProperties(n)?.linkAddresses.orEmpty() }
    }

    fun inSubnet(address: InetAddress, subnet: LinkAddress): Boolean {
        val a = address.address
        val b = subnet.address.address
        if (a.size != b.size) return false
        var bits = subnet.prefixLength
        for (i in a.indices) {
            if (bits <= 0) break
            val mask = if (bits >= 8) 0xFF else (0xFF shl (8 - bits)) and 0xFF
            if ((a[i].toInt() and mask) != (b[i].toInt() and mask)) return false
            bits -= 8
        }
        return true
    }

    /** "192.168.3.0/24" for an IPv4 address of the phone. */
    fun subnet(own: LinkAddress): String {
        val bits = own.prefixLength.coerceIn(0, 32)
        val net = ipv4(own.address) and mask(bits)
        return "${net ushr 24 and 0xFF}.${net ushr 16 and 0xFF}.${net ushr 8 and 0xFF}.${net and 0xFF}/$bits"
    }

    /** The other hosts of the network of an IPv4 address of the phone, at most the 254 of its /24. */
    fun neighbours(own: LinkAddress): List<InetAddress> {
        val ip = ipv4(own.address)
        val bits = own.prefixLength.coerceIn(24, 32)
        val net = ip and mask(bits)
        return (1 until (1 shl (32 - bits)) - 1).map { net + it }.filter { it != ip }.map { n ->
            InetAddress.getByAddress(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()))
        }
    }

    private fun ipv4(address: InetAddress): Int {
        require(address is Inet4Address) { "not IPv4" }
        return address.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
    }

    private fun mask(bits: Int): Int = if (bits == 0) 0 else -1 shl (32 - bits)
}
