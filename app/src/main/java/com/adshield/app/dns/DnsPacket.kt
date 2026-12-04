package com.adshield.app.dns

/**
 * Minimal, allocation-light parsing and building of IPv4/UDP/DNS packets as they
 * appear on the VPN tun interface. Only what the DNS filter needs is implemented.
 */
data class DnsQuery(
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    /** Raw DNS message (UDP payload). */
    val dns: ByteArray,
    /** Lower-case query name without trailing dot, e.g. "ads.example.com". */
    val name: String,
    val qtype: Int,
    /** Offset in [dns] just past the first question (header + qname + qtype + qclass). */
    val questionEnd: Int,
)

object DnsPacket {
    private const val IPV4_HEADER = 20
    private const val UDP_HEADER = 8
    private const val DNS_HEADER = 12
    private const val PROTO_UDP = 17

    const val RCODE_NXDOMAIN = 3

    /** Parses an IPv4 UDP packet carrying a standard DNS query. Returns null for anything else. */
    fun parseQuery(packet: ByteArray, length: Int = packet.size): DnsQuery? {
        if (length < IPV4_HEADER + UDP_HEADER + DNS_HEADER) return null
        val b0 = packet[0].toInt() and 0xFF
        if (b0 shr 4 != 4) return null
        val ihl = (b0 and 0x0F) * 4
        if (ihl < IPV4_HEADER || length < ihl + UDP_HEADER + DNS_HEADER) return null
        if ((packet[9].toInt() and 0xFF) != PROTO_UDP) return null
        // Ignore fragments.
        val fragField = u16(packet, 6)
        if (fragField and 0x1FFF != 0 || fragField and 0x2000 != 0) return null

        val totalLen = minOf(u16(packet, 2), length)
        val srcPort = u16(packet, ihl)
        val dstPort = u16(packet, ihl + 2)
        val udpLen = u16(packet, ihl + 4)
        val payloadStart = ihl + UDP_HEADER
        val payloadEnd = minOf(ihl + udpLen, totalLen)
        if (payloadEnd - payloadStart < DNS_HEADER) return null

        val dns = packet.copyOfRange(payloadStart, payloadEnd)
        val flags = u16(dns, 2)
        if (flags and 0x8000 != 0) return null          // a response, not a query
        if ((flags shr 11) and 0xF != 0) return null    // only standard QUERY opcode
        if (u16(dns, 4) < 1) return null                // need at least one question

        val (name, nameEnd) = readName(dns, DNS_HEADER) ?: return null
        if (nameEnd + 4 > dns.size) return null
        val qtype = u16(dns, nameEnd)

        return DnsQuery(
            srcIp = packet.copyOfRange(12, 16),
            dstIp = packet.copyOfRange(16, 20),
            srcPort = srcPort,
            dstPort = dstPort,
            dns = dns,
            name = name,
            qtype = qtype,
            questionEnd = nameEnd + 4,
        )
    }

    /** Reads an uncompressed QNAME. Returns the dotted lower-case name and the offset after it. */
    fun readName(dns: ByteArray, start: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var pos = start
        while (true) {
            if (pos >= dns.size) return null
            val len = dns[pos].toInt() and 0xFF
            pos++
            if (len == 0) break
            if (len and 0xC0 != 0) return null // compression pointers are not valid in a query QNAME
            if (pos + len > dns.size || sb.length + len > 253) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 0 until len) sb.append((dns[pos + i].toInt() and 0xFF).toChar().lowercaseChar())
            pos += len
        }
        return sb.toString() to pos
    }

    /** Builds a DNS answer that says the domain does not exist (NXDOMAIN), echoing the question. */
    fun buildBlockedResponse(query: DnsQuery): ByteArray {
        val resp = query.dns.copyOfRange(0, query.questionEnd)
        val reqFlags = u16(query.dns, 2)
        val rd = reqFlags and 0x0100
        val flags = 0x8000 or rd or 0x0080 or RCODE_NXDOMAIN // QR | RD(copied) | RA | NXDOMAIN
        put16(resp, 2, flags)
        put16(resp, 4, 1) // QDCOUNT
        put16(resp, 6, 0) // ANCOUNT
        put16(resp, 8, 0) // NSCOUNT
        put16(resp, 10, 0) // ARCOUNT
        return resp
    }

    /** Wraps a DNS payload in an IPv4/UDP packet addressed back to the original sender. */
    fun buildResponsePacket(query: DnsQuery, dnsPayload: ByteArray, payloadLen: Int = dnsPayload.size): ByteArray {
        val total = IPV4_HEADER + UDP_HEADER + payloadLen
        val p = ByteArray(total)
        p[0] = 0x45
        put16(p, 2, total)
        put16(p, 6, 0x4000) // Don't Fragment
        p[8] = 64           // TTL
        p[9] = PROTO_UDP.toByte()
        System.arraycopy(query.dstIp, 0, p, 12, 4) // swap addresses
        System.arraycopy(query.srcIp, 0, p, 16, 4)
        put16(p, 10, ipChecksum(p, 0, IPV4_HEADER))

        put16(p, IPV4_HEADER, query.dstPort) // swap ports
        put16(p, IPV4_HEADER + 2, query.srcPort)
        put16(p, IPV4_HEADER + 4, UDP_HEADER + payloadLen)
        // UDP checksum 0 = "not computed", which is valid for IPv4.
        System.arraycopy(dnsPayload, 0, p, IPV4_HEADER + UDP_HEADER, payloadLen)
        return p
    }

    fun ipChecksum(buf: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i < off + len - 1) {
            sum += u16(buf, i)
            i += 2
        }
        if (len % 2 == 1) sum += (buf[off + len - 1].toInt() and 0xFF) shl 8
        while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return sum.inv().toInt() and 0xFFFF
    }

    fun u16(b: ByteArray, off: Int): Int = ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    fun put16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v shr 8).toByte()
        b[off + 1] = v.toByte()
    }
}
