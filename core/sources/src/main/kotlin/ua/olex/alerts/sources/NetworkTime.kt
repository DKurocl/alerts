package ua.olex.alerts.sources

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer

/**
 * One SNTP question (RFC 4330), one small packet each way: how far network time is ahead of this phone's clock. The answer can be wrong by
 * at most half of the round trip, so the round trip is given with it. Only Google's servers are asked: FCM stamps its messages by the same clock.
 */
object NetworkTime {
    data class Reading(val aheadMillis: Long, val roundTripMillis: Long)

    private const val SECONDS_1900_TO_1970 = 2_208_988_800L

    fun read(host: String = "time.google.com", port: Int = 123, timeoutMillis: Int = 1_500): Reading {
        val packet = ByteArray(48)
        packet[0] = 0x23 // version 4, client
        // The server repeats this number; a random one tells its answer from a late or a made-up one. It is not a time.
        val question = java.util.concurrent.ThreadLocalRandom.current().nextLong()
        ByteBuffer.wrap(packet).putLong(40, question)
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMillis
            socket.connect(InetAddress.getByName(host), port)
            val began = System.nanoTime()
            val wall = System.currentTimeMillis()
            socket.send(DatagramPacket(packet, packet.size))
            val answer = DatagramPacket(ByteArray(48), 48)
            socket.receive(answer)
            val whole = (System.nanoTime() - began) / 1_000_000
            val data = ByteBuffer.wrap(answer.data)
            val mode = data.get(0).toInt() and 7
            val leap = data.get(0).toInt() shr 6 and 3
            val stratum = data.get(1).toInt() and 255
            if (answer.length < 48 || mode != 4 || leap == 3 || stratum !in 1..15 || data.getLong(24) != question) throw IOException("Not a time server's answer")
            val arrived = millis(data, 32)
            val left = millis(data, 40)
            // The server's own time between the two is no part of the way.
            val way = (whole - (left - arrived)).coerceAtLeast(0)
            return Reading((arrived + left) / 2 - (wall + whole / 2), way)
        }
    }

    private fun millis(data: ByteBuffer, at: Int): Long {
        val seconds = data.getInt(at).toLong() and 0xffffffffL
        val fraction = data.getInt(at + 4).toLong() and 0xffffffffL
        // The 32-bit seconds begin again in February 2036.
        val since1900 = if (seconds < SECONDS_1900_TO_1970) seconds + (1L shl 32) else seconds
        return (since1900 - SECONDS_1900_TO_1970) * 1000 + (fraction * 1000 shr 32)
    }
}
