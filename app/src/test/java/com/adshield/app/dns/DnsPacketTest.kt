package com.adshield.app.dns

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DnsPacketTest {

    /** Builds an IPv4/UDP DNS query packet like the ones an app sends into the tunnel. */
    private fun queryPacket(name: String, qtype: Int = 1, id: Int = 0x1234, protocol: Int = 17): ByteArray {
        val qname = name.split('.').flatMap { label -> listOf(label.length.toByte()) + label.toByteArray().toList() } + 0.toByte()
        val dns = ByteArray(12 + qname.size + 4)
        DnsPacket.put16(dns, 0, id)
        DnsPacket.put16(dns, 2, 0x0100) // RD
        DnsPacket.put16(dns, 4, 1)
        qname.forEachIndexed { i, b -> dns[12 + i] = b }
        DnsPacket.put16(dns, 12 + qname.size, qtype)
        DnsPacket.put16(dns, 14 + qname.size, 1)

        val p = ByteArray(28 + dns.size)
        p[0] = 0x45
        DnsPacket.put16(p, 2, p.size)
        p[8] = 64
        p[9] = protocol.toByte()
        byteArrayOf(10, 111, 222.toByte(), 2).copyInto(p, 12)
        byteArrayOf(10, 111, 222.toByte(), 1).copyInto(p, 16)
        DnsPacket.put16(p, 10, DnsPacket.ipChecksum(p, 0, 20))
        DnsPacket.put16(p, 20, 40000)
        DnsPacket.put16(p, 22, 53)
        DnsPacket.put16(p, 24, 8 + dns.size)
        dns.copyInto(p, 28)
        return p
    }

    @Test
    fun parsesQueryNameTypeAndPorts() {
        val q = DnsPacket.parseQuery(queryPacket("Ads.Example.COM", qtype = 28))
        assertNotNull(q)
        q!!
        assertEquals("ads.example.com", q.name)
        assertEquals(28, q.qtype)
        assertEquals(40000, q.srcPort)
        assertEquals(53, q.dstPort)
    }

    @Test
    fun ignoresNonUdpAndGarbage() {
        assertNull(DnsPacket.parseQuery(queryPacket("a.com", protocol = 6)))
        assertNull(DnsPacket.parseQuery(ByteArray(10)))
        assertNull(DnsPacket.parseQuery(ByteArray(60).also { it[0] = 0x60 })) // IPv6
    }

    @Test
    fun ignoresResponses() {
        val p = queryPacket("a.com")
        p[28 + 2] = (p[28 + 2].toInt() or 0x80).toByte() // QR bit
        assertNull(DnsPacket.parseQuery(p))
    }

    @Test
    fun blockedResponseIsNxdomainWithSameIdAndQuestion() {
        val q = DnsPacket.parseQuery(queryPacket("ads.example.com", id = 0xBEEF))!!
        val resp = DnsPacket.buildBlockedResponse(q)
        assertEquals(0xBEEF, DnsPacket.u16(resp, 0))
        val flags = DnsPacket.u16(resp, 2)
        assertEquals(0x8000, flags and 0x8000) // is a response
        assertEquals(0x0100, flags and 0x0100) // recursion desired copied
        assertEquals(DnsPacket.RCODE_NXDOMAIN, flags and 0xF)
        assertEquals(1, DnsPacket.u16(resp, 4))
        assertEquals(0, DnsPacket.u16(resp, 6))
        assertEquals("ads.example.com", DnsPacket.readName(resp, 12)!!.first)
    }

    @Test
    fun responsePacketSwapsAddressesAndPortsWithValidChecksum() {
        val q = DnsPacket.parseQuery(queryPacket("x.com"))!!
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val p = DnsPacket.buildResponsePacket(q, payload)
        assertEquals(28 + payload.size, p.size)
        assertEquals(p.size, DnsPacket.u16(p, 2))
        assertArrayEquals(q.dstIp, p.copyOfRange(12, 16))
        assertArrayEquals(q.srcIp, p.copyOfRange(16, 20))
        assertEquals(53, DnsPacket.u16(p, 20))
        assertEquals(40000, DnsPacket.u16(p, 22))
        assertEquals(8 + payload.size, DnsPacket.u16(p, 24))
        assertEquals(0, DnsPacket.ipChecksum(p, 0, 20)) // checksum over a valid header is 0
        assertArrayEquals(payload, p.copyOfRange(28, p.size))
    }
}
