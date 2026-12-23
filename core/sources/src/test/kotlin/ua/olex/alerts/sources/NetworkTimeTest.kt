package ua.olex.alerts.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import kotlin.concurrent.thread

class NetworkTimeTest {
    /** A time server on this machine whose clock is [ahead] ms ahead and that holds each question for [holds] ms. */
    private fun ask(ahead: Long, holds: Long = 0, change: (ByteBuffer) -> Unit = {}): NetworkTime.Reading {
        val loopback = InetAddress.getLoopbackAddress()
        DatagramSocket(0, loopback).use { server ->
            thread(isDaemon = true) {
                val question = DatagramPacket(ByteArray(48), 48)
                server.receive(question)
                val answer = ByteBuffer.allocate(48).put(0, 0x24).put(1, 1).putLong(24, ByteBuffer.wrap(question.data).getLong(40))
                fun stamp(at: Int) {
                    val now = System.currentTimeMillis() + ahead
                    answer.putInt(at, (now / 1000 + 2_208_988_800L).toInt()).putInt(at + 4, ((now % 1000 shl 32) / 1000).toInt())
                }
                stamp(32)
                Thread.sleep(holds)
                stamp(40)
                change(answer)
                server.send(DatagramPacket(answer.array(), 48, question.socketAddress))
            }
            return NetworkTime.read(loopback.hostAddress, server.localPort, 1_000)
        }
    }

    @Test fun findsTheDifferenceOfTheClocksWithinHalfTheRoundTrip() {
        for (ahead in listOf(0L, 5_250L, -90_000L, 400L * 86_400_000 * 10)) {
            val reading = ask(ahead)
            assertEquals(ahead.toDouble(), reading.aheadMillis.toDouble(), reading.roundTripMillis / 2.0 + 3)
        }
    }

    @Test fun theServersOwnPauseIsNoPartOfTheWay() {
        val reading = ask(1_000, holds = 200)
        assertTrue("round trip " + reading.roundTripMillis, reading.roundTripMillis < 100)
        assertEquals(1_000.0, reading.aheadMillis.toDouble(), reading.roundTripMillis / 2.0 + 3)
    }

    @Test fun anAnswerToAnotherQuestionOrFromAnUnsetClockIsRefused() {
        assertThrows(IOException::class.java) { ask(0) { it.putLong(24, 1) } }
        assertThrows(IOException::class.java) { ask(0) { it.put(1, 0) } }
        assertThrows(IOException::class.java) { ask(0) { it.put(0, 0xE4.toByte()) } }
    }
}
