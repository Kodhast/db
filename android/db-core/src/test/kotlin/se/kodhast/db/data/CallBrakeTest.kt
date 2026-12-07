package se.kodhast.db.data

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import se.kodhast.db.data.CallBrake.Limits
import se.kodhast.db.data.CallBrake.Trip
import se.kodhast.db.data.CallBrake.Window

class CallBrakeTest {

    private class MovableClock(var instant: Instant = Instant.parse("2026-12-07T10:00:00Z")) : Clock {
        override fun now() = instant
    }

    private val clock = MovableClock()
    private val brake = CallBrake(Limits(perMinute = 10, perDay = 25), clock)

    @Test
    fun `under gränsen räknas det utan att något händer`() {
        brake.countReads(6)
        brake.countWrites(4)
        assertNull(brake.tripped.value)
        brake.ensureOpen()
    }

    @Test
    fun `fler anrop än minutgränsen löser ut spärren, och den står kvar`() {
        brake.countReads(10)
        assertFailsWith<DataError.TooManyCalls> { brake.countWrites(1) }
        assertEquals(Trip(Window.MINUTE, 11, 10), brake.tripped.value)
        clock.instant += 2.hours
        assertFailsWith<DataError.TooManyCalls> { brake.countReads(0) }
        assertFailsWith<DataError.TooManyCalls> { brake.ensureOpen() }
    }

    @Test
    fun `minuten börjar om, men dygnet summeras`() {
        repeat(2) {
            brake.countReads(10)
            clock.instant += 1.minutes
        }
        brake.countReads(5)
        assertNull(brake.tripped.value)
        assertFailsWith<DataError.TooManyCalls> { brake.countReads(1) }
        assertEquals(Trip(Window.DAY, 26, 25), brake.tripped.value)
    }

    @Test
    fun `anrop äldre än ett dygn räknas inte längre`() {
        brake.countReads(10)
        clock.instant += 1.minutes
        brake.countReads(10)
        clock.instant += 24.hours
        brake.countReads(10)
        clock.instant += 1.minutes
        brake.countReads(10)
        assertNull(brake.tripped.value, "de två första minuterna har fallit ur dygnet")
    }

    @Test
    fun `reset öppnar spärren och nollställer räkningen`() {
        assertFailsWith<DataError.TooManyCalls> { brake.countReads(11) }
        brake.reset()
        assertNull(brake.tripped.value)
        brake.countReads(10)
        assertNull(brake.tripped.value)
    }

    @Test
    fun `guard stänger en lyssnare när någon annan löser ut spärren`() = runTest {
        val upstream = MutableSharedFlow<Int>()
        val seen = mutableListOf<Int>()
        var error: Throwable? = null
        backgroundScope.launch {
            runCatching { brake.guard(upstream).collect { seen += it } }.onFailure { error = it }
        }
        runCurrent()
        upstream.emit(1)
        runCurrent()
        runCatching { brake.countWrites(11) }
        runCurrent()
        upstream.emit(2)
        runCurrent()
        assertEquals(listOf(1), seen)
        assertEquals(DataError.TooManyCalls, error)
    }

    @Test
    fun `guard startar aldrig ett flöde när spärren redan löst ut`() = runTest {
        runCatching { brake.countReads(11) }
        var started = false
        val result = runCatching { brake.guard(flowOf(1).also { started = true }).toList() }
        assertEquals(DataError.TooManyCalls, result.exceptionOrNull())
        assertEquals(listOf(1), CallBrake().guard(flowOf(1)).toList(), "en öppen spärr släpper igenom")
        assertEquals(true, started, "flödet skapades men samlades aldrig")
    }

    @Test
    fun `awaitTrip svarar när spärren löser ut`() = runTest {
        var trip: Trip? = null
        backgroundScope.launch { trip = brake.awaitTrip() }
        runCurrent()
        assertNull(trip)
        runCatching { brake.countReads(11) }
        runCurrent()
        assertEquals(Window.MINUTE, trip?.window)
    }

    @Test
    fun `gränserna kräver perMinute i 1 till perDay`() {
        assertFailsWith<IllegalArgumentException> { Limits(perMinute = 0) }
        assertFailsWith<IllegalArgumentException> { Limits(perMinute = 10, perDay = 5) }
        assertFailsWith<IllegalArgumentException> { brake.countReads(-1) }
    }
}
