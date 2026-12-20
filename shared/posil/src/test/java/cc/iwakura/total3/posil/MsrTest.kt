package cc.iwakura.total3.posil

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Made-up tracks around the public test number 4111 1111 1111 1111. */
private const val TRACK1 = "%B4111111111111111^PRUEBA/TARJETA^30121010000000000000?"
private const val TRACK2 = ";4111111111111111=30121010000000000?"

private fun tlv(tag: Int, text: String) = byteArrayOf(tag.toByte(), text.length.toByte()) + text.toByteArray()
private fun swipe(vararg tracks: Pair<Int, String>) = tracks.fold(ByteArray(0)) { all, (tag, text) -> all + tlv(tag, text) }
private val EMPTY = byteArrayOf(1, 0, 2, 0, 3, 0)

class MsrTest {
    @Test
    fun aSwipeIsSummarizedWithoutNameOrExpiryAndItsBytesAreZeroed() {
        val data = swipe(1 to TRACK1, 2 to TRACK2)
        assertTrue(Msr.hasTrackData(data))
        val summary = Msr.summarize(data)
        assertEquals("4111 11•• •••• 1111", summary.maskedNumber)
        assertEquals(16, summary.digitCount)
        assertEquals(4, summary.leadingDigits)
        assertTrue(summary.luhnValid)
        assertArrayEquals(intArrayOf(TRACK1.length, TRACK2.length, 0), summary.trackLengths)
        assertTrue(summary.nameHidden && summary.expiryHidden)
        assertEquals("T1=${TRACK1.length} T2=${TRACK2.length} T3=0", summary.lengthsOnly())
        assertTrue(data.all { it == 0.toByte() })
    }

    @Test
    fun tracksWithoutSentinelsAndSingleTracksParse() {
        assertEquals("4111 11•• •••• 1111", Msr.summarize(swipe(2 to "4111111111111111=3012101")).maskedNumber)
        val onlyFirst = Msr.summarize(swipe(1 to "B4111111111111111^X^3012101"))
        assertEquals("4111 11•• •••• 1111", onlyFirst.maskedNumber)
        assertTrue(onlyFirst.nameHidden)
        // A short number shows its last four digits only; a wrong check digit is flagged.
        val short = Msr.summarize(swipe(2 to ";123456789012=3012?"))
        assertEquals("•••• •••• 9012", short.maskedNumber)
        assertFalse(Msr.summarize(swipe(2 to ";4111111111111112=3012?")).luhnValid)
    }

    @Test
    fun whatIsNotASwipeIsRejectedAndGarbageDoesNotThrow() {
        assertFalse(Msr.hasTrackData(EMPTY))
        assertFalse(Msr.hasTrackData(ByteArray(0)))
        assertFalse(Msr.hasTrackData(ByteArray(40) { (it * 7).toByte() })) // the echo after opening
        assertFalse(Msr.hasTrackData(byteArrayOf(2, 5, 0x31, 0x32)))      // cut short
        assertFalse(Msr.hasTrackData(byteArrayOf(2, 3, 0x31, 0x00, 0x7F))) // not printable
        val unreadable = Msr.summarize(swipe(2 to "no separator here"))
        assertNull(unreadable.maskedNumber)
        assertEquals(17, unreadable.trackLengths[1])
        assertNull(Msr.summarize(byteArrayOf(9, 9, 9)).maskedNumber)
    }

    private fun started(daemon: FakeDaemon) = daemon.client().also { it.start() }

    @Test
    fun readPollsUntilASwipeAndClosesTheReader() {
        val daemon = FakeDaemon(
            swipes = listOf(Msr.CODE_NO_SWIPE to null, 0 to EMPTY, 0 to swipe(1 to TRACK1, 2 to TRACK2)),
            swipeEcho = ByteArray(40) { 0x11 },
        )
        started(daemon).use { client ->
            assertEquals("4111 11•• •••• 1111", Msr.read(client, pollMs = 10).maskedNumber)
            assertFalse(client.collectSwipes)
            assertTrue(client.swipes.isEmpty())
        }
        assertEquals(listOf(Posil.MAGCARD_OPEN, Posil.MAGCARD_GET_DATA, Posil.MAGCARD_GET_DATA, Posil.MAGCARD_GET_DATA, Posil.MAGCARD_CLOSE),
            daemon.commands().filter { it != Posil.SCREEN_STATE })
    }

    @Test
    fun aSwipeThatArrivesAsAnEventIsTaken() {
        val daemon = FakeDaemon(swipeEvent = swipe(2 to TRACK2))
        started(daemon).use { client ->
            assertEquals(16, Msr.read(client, pollMs = 5_000).digitCount)
        }
        assertEquals(Posil.MAGCARD_CLOSE, daemon.commands().last())
    }

    private fun problemOf(daemon: FakeDaemon, cancelled: () -> Boolean = { false }): ReaderException.Problem {
        started(daemon).use { client ->
            try {
                Msr.read(client, waitMs = 60, pollMs = 10, cancelled = cancelled)
                fail("expected a ReaderException")
            } catch (e: ReaderException) {
                return e.problem
            }
        }
        throw AssertionError()
    }

    @Test
    fun noSwipeCancellationAndAReaderThatDoesNotOpen() {
        val idle = FakeDaemon(swipes = listOf(0 to EMPTY))
        assertEquals(ReaderException.Problem.NO_CARD, problemOf(idle))
        assertEquals(Posil.MAGCARD_CLOSE, idle.commands().last())
        val cancelling = FakeDaemon()
        assertEquals(ReaderException.Problem.CANCELLED, problemOf(cancelling) { true })
        assertEquals(Posil.MAGCARD_CLOSE, cancelling.commands().last())
        val shut = FakeDaemon(magcardOpenError = Posil.ERROR_GENERIC)
        assertEquals(ReaderException.Problem.OPEN_FAILED, problemOf(shut))
        assertTrue(Posil.MAGCARD_GET_DATA !in shut.commands() && Posil.MAGCARD_CLOSE !in shut.commands())
    }

    @Test
    fun swipeEventsOutsideASessionAreNotKept() {
        val daemon = FakeDaemon(swipeEcho = swipe(2 to TRACK2))
        started(daemon).use { client ->
            client.request(Posil.MAGCARD_OPEN) // collectSwipes is off: the event must be dropped
            client.request(Posil.MAGCARD_CLOSE)
            assertTrue(client.swipes.isEmpty())
        }
    }
}
