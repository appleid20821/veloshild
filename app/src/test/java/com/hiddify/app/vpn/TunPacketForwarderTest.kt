package com.hiddify.app.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TunPacketForwarderTest {

    @Test
    fun ipv4TcpPacketHasValidIpAndTcpChecksums() {
        val srcIp = byteArrayOf(149.toByte(), 154.toByte(), 167.toByte(), 50.toByte())
        val dstIp = byteArrayOf(172.toByte(), 19.toByte(), 0.toByte(), 1.toByte())
        val payload = "hello-telegram-whatsapp".toByteArray(Charsets.UTF_8)

        val pkt = TunPacketForwarder.buildIpv4TcpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 443,
            dstPort = 51234,
            seq = 1000,
            ack = 2001,
            flags = TunPacketForwarder.FLAG_PSH or TunPacketForwarder.FLAG_ACK,
            window = 65535,
            payload = payload,
            payloadLen = payload.size,
            mssOption = null,
        )

        // Recomputing checksum over header including its checksum field must yield 0
        assertEquals(0, TunPacketForwarder.ipv4HeaderChecksum(pkt, 20))
        assertEquals(0, TunPacketForwarder.tcpSegmentChecksum(srcIp, dstIp, pkt, 20, 20 + payload.size))
    }

    @Test
    fun synAckWithMssOptionHasValidChecksumsAndHeaderLength() {
        val srcIp = byteArrayOf(157.toByte(), 240.toByte(), 22.toByte(), 60.toByte())
        val dstIp = byteArrayOf(172.toByte(), 19.toByte(), 0.toByte(), 1.toByte())

        val pkt = TunPacketForwarder.buildIpv4TcpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 5222,
            dstPort = 43210,
            seq = 50000,
            ack = 12346,
            flags = TunPacketForwarder.FLAG_SYN or TunPacketForwarder.FLAG_ACK,
            window = 65535,
            payload = ByteArray(0),
            payloadLen = 0,
            mssOption = 1380,
        )

        assertEquals(44, pkt.size)
        assertEquals(0x60, pkt[32].toInt() and 0xFF) // 6 * 4 = 24 bytes TCP header
        assertEquals(0, TunPacketForwarder.ipv4HeaderChecksum(pkt, 20))
        assertEquals(0, TunPacketForwarder.tcpSegmentChecksum(srcIp, dstIp, pkt, 20, 24))
    }

    @Test
    fun dnsSnoopingExtractsDomainToIpv4Mapping() {
        // Minimal valid DNS response for "g.whatsapp.net" -> 157.240.22.60
        val dns = byteArrayOf(
            0x12, 0x34,             // ID
            0x81.toByte(), 0x80.toByte(), // Flags: standard response
            0x00, 0x01,             // QDCOUNT = 1
            0x00, 0x01,             // ANCOUNT = 1
            0x00, 0x00,             // NSCOUNT = 0
            0x00, 0x00,             // ARCOUNT = 0
            // Question: g.whatsapp.net
            1, 'g'.code.toByte(),
            8, 'w'.code.toByte(), 'h'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(),
            's'.code.toByte(), 'a'.code.toByte(), 'p'.code.toByte(), 'p'.code.toByte(),
            3, 'n'.code.toByte(), 'e'.code.toByte(), 't'.code.toByte(),
            0,
            0x00, 0x01,             // QTYPE A
            0x00, 0x01,             // QCLASS IN
            // Answer: pointer to offset 12 (0xC00C)
            0xC0.toByte(), 0x0C,
            0x00, 0x01,             // TYPE A
            0x00, 0x01,             // CLASS IN
            0x00, 0x00, 0x00, 0x3C, // TTL 60
            0x00, 0x04,             // RDLENGTH 4
            157.toByte(), 240.toByte(), 22, 60,
        )

        val records = TunPacketForwarder.extractDnsARecords(dns, dns.size)
        assertEquals(1, records.size)
        assertEquals("157.240.22.60" to "g.whatsapp.net", records.first())
        assertTrue(TunPacketForwarder.seqDiff(0, -1) == 1)
    }

    @Test
    fun shadowsocksAeadUdpRoundTripWorks() {
        val masterKey = ProxyOutboundDialer.deriveShadowsocksMasterKey("super-secret-game-pass", 32)
        val gamePayload = byteArrayOf(0x01, 0x02, 0x03, 0x7F, 0x42, 0x55)

        val encrypted = ProxyOutboundDialer.encodeShadowsocksAeadUdpPacket(
            method = "aes-256-gcm",
            masterKey = masterKey,
            keySize = 32,
            targetHost = "49.51.140.12",
            targetPort = 10012,
            payload = gamePayload,
        )
        val decrypted = ProxyOutboundDialer.decodeShadowsocksAeadUdpPacketWithSource(
            method = "aes-256-gcm",
            masterKey = masterKey,
            keySize = 32,
            packet = encrypted,
            length = encrypted.size,
        )

        assertTrue(decrypted != null && decrypted.payload.contentEquals(gamePayload))
        assertEquals("49.51.140.12", decrypted!!.remoteHost)
        assertEquals(10012, decrypted.remotePort)
    }

    @Test
    fun socks5AndTrojanAndVlessUdpCodecsPreserveRemoteSender() {
        val payload = "pubg-udp-ping".toByteArray(Charsets.UTF_8)

        val socksWrapped = ProxyOutboundDialer.encodeSocks5UdpDatagram("49.51.140.12", 17500, payload)
        val socksUnwrapped = ProxyOutboundDialer.decodeSocks5UdpDatagramWithSource(socksWrapped, socksWrapped.size)
        assertTrue(socksUnwrapped != null && socksUnwrapped.payload.contentEquals(payload))
        assertEquals("49.51.140.12", socksUnwrapped!!.remoteHost)
        assertEquals(17500, socksUnwrapped.remotePort)

        val trojanWrapped = ProxyOutboundDialer.encodeTrojanUdpPacket("203.0.113.45", 10012, payload)
        val trojanUnwrapped = ProxyOutboundDialer.decodeTrojanUdpPacketWithSource(
            java.io.DataInputStream(java.io.ByteArrayInputStream(trojanWrapped))
        )
        assertTrue(trojanUnwrapped.payload.contentEquals(payload))
        assertEquals("203.0.113.45", trojanUnwrapped.remoteHost)
        assertEquals(10012, trojanUnwrapped.remotePort)

        val vlessFrame = ProxyOutboundDialer.encodeVlessUdpFrame(payload)
        assertEquals(payload.size + 2, vlessFrame.size)
        assertEquals(payload.size, ((vlessFrame[0].toInt() and 0xFF) shl 8) or (vlessFrame[1].toInt() and 0xFF))
    }

    @Test
    fun ipv4UdpPacketHasValidRfc768ChecksumForEvenAndOddPayloads() {
        val srcIp = byteArrayOf(49, 51, 140.toByte(), 12)
        val dstIp = byteArrayOf(172.toByte(), 19, 0, 1)

        for (payloadStr in listOf("pubg-match-pkt!", "even-bytes-1234")) {
            val payload = payloadStr.toByteArray(Charsets.UTF_8)
            val pkt = TunPacketForwarder.buildIpv4UdpPacket(
                srcIp = srcIp,
                dstIp = dstIp,
                srcPort = 17500,
                dstPort = 54321,
                payload = payload,
                payloadLen = payload.size,
            )

            // Stored UDP checksum must be non-zero per RFC 768
            val storedChecksum = TunPacketForwarder.readUint16(pkt, 26)
            assertTrue(storedChecksum != 0)
            // Recomputing IPv4 header checksum and UDP pseudo-header checksum over packet must yield 0
            assertEquals(0, TunPacketForwarder.ipv4HeaderChecksum(pkt, 20))
            assertEquals(0, TunPacketForwarder.udpSegmentChecksum(srcIp, dstIp, pkt, 20, 8 + payload.size))
        }
    }

    @Test
    fun dnsQuestionKeyAndIpv4LiteralParsingWork() {
        val dns = byteArrayOf(
            0xAB.toByte(), 0xCD.toByte(),
            0x01, 0x00,
            0x00, 0x01,
            0x00, 0x00,
            0x00, 0x00,
            0x00, 0x00,
            5, 'm'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 'c'.code.toByte(), 'h'.code.toByte(),
            4, 'p'.code.toByte(), 'u'.code.toByte(), 'b'.code.toByte(), 'g'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0,
            0x00, 0x01,
            0x00, 0x01,
        )
        assertEquals("match.pubg.com:1", TunPacketForwarder.extractDnsQuestionKey(dns, dns.size))

        val parsed = TunPacketForwarder.parseIpv4Literal("49.51.140.12")
        assertTrue(parsed != null && parsed.contentEquals(byteArrayOf(49, 51, 140.toByte(), 12)))
        assertEquals(null, TunPacketForwarder.parseIpv4Literal("match.pubg.com"))
    }

    @Test
    fun aaaaQuerySynthesizesEmptyNoErrorAndLeavesAQueriesUntouched() {
        val aQuery = ProxyOutboundDialer.buildSimpleDnsQuery("match.pubg.com")
        assertEquals(null, TunPacketForwarder.buildEmptyNoErrorForAaaa(aQuery, aQuery.size))

        // Change QTYPE from 1 (A) to 28 (AAAA)
        val aaaaQuery = aQuery.copyOf()
        aaaaQuery[aaaaQuery.size - 3] = 28
        val resp = TunPacketForwarder.buildEmptyNoErrorForAaaa(aaaaQuery, aaaaQuery.size)
        assertTrue(resp != null)
        assertEquals(aaaaQuery[0], resp!![0]) // Same Transaction ID
        assertEquals(aaaaQuery[1], resp[1])
        assertEquals(0x81, resp[2].toInt() and 0xFF) // QR=1, RD=1
        assertEquals(0x80, resp[3].toInt() and 0xFF) // RA=1, RCODE=0 (NOERROR)
        assertEquals(0, TunPacketForwarder.readUint16(resp, 6)) // ANCOUNT=0
    }

    @Test
    fun stunBindingRequestAndResponseValidationWork() {
        val (req, txnId) = ProxyOutboundDialer.buildStunBindingRequest()
        assertEquals(20, req.size)
        assertEquals(12, txnId.size)
        assertEquals(0x00, req[0].toInt() and 0xFF)
        assertEquals(0x01, req[1].toInt() and 0xFF)

        val validResp = req.copyOf()
        validResp[0] = 0x01
        validResp[1] = 0x01
        assertTrue(ProxyOutboundDialer.isValidStunBindingResponse(validResp, txnId))

        val wrongTxn = validResp.copyOf()
        wrongTxn[19] = (wrongTxn[19].toInt() xor 0xFF).toByte()
        assertTrue(!ProxyOutboundDialer.isValidStunBindingResponse(wrongTxn, txnId))
    }

    @Test
    fun headerCoalescingOutputStreamCombinesHeaderWithFirstWrite() {
        val frames = mutableListOf<ByteArray>()
        val recorder = object : java.io.OutputStream() {
            override fun write(b: Int) {
                frames.add(byteArrayOf(b.toByte()))
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                frames.add(b.copyOfRange(off, off + len))
            }
        }

        val stream = HeaderCoalescingOutputStream(recorder, "HDR:".toByteArray(Charsets.UTF_8))
        stream.write("hello".toByteArray(Charsets.UTF_8))
        stream.write("world".toByteArray(Charsets.UTF_8))
        stream.flush()

        assertEquals(2, frames.size)
        assertEquals("HDR:hello", String(frames[0], Charsets.UTF_8))
        assertEquals("world", String(frames[1], Charsets.UTF_8))
    }
}
