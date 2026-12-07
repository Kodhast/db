package se.kodhast.db.data

import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Spärren mot en app som buggar ur: räknar läsningar och skrivningar mot databasen och löser ut när någon av gränserna
 * ([Limits]) passeras – på en minut eller ett dygn. Utlöst stänger den lyssnarna ([guard]), vägrar nya läsningar och
 * skrivningar ([DataError.TooManyCalls]) och syns i [tripped], som appen visar som en banderoll. Den står kvar tills
 * appen startas om eller [reset] anropas: en loop som fortsätter skulle annars lösa ut den igen direkt.
 *
 * Gränserna ska ligga långt över normal användning (en app med några tusen dokument läser dem en gång per start) men
 * långt under det som kostar pengar. Flytten och importen skriver tusentals dokument på en gång och har därför en egen
 * instans med högre gränser, så att de aldrig löser ut appens spärr.
 *
 * Räkningen är en uppskattning av det Firestore debiterar: dokument som lästs från servern (inte ur cachen) och
 * skrivningar. Den är till för att upptäcka en loop, inte för att stämma av fakturan.
 */
class CallBrake(
    val limits: Limits = Limits(),
    private val clock: Clock = Clock.System
) {
    /** Högst så många anrop (läsningar plus skrivningar) per minut och per dygn. */
    data class Limits(val perMinute: Int = 2_000, val perDay: Int = 50_000) {
        init {
            require(perMinute in 1..perDay) { "perMinute ska vara 1..perDay" }
        }

        companion object {
            /** Flytten och importen: en hel databas på en gång, flera gånger om något gick fel. */
            val BULK = Limits(perMinute = 20_000, perDay = 200_000)
        }
    }

    /** Varför spärren löst ut: vilken gräns och hur många anrop som räknats i den perioden. */
    data class Trip(val window: Window, val count: Int, val limit: Int)

    enum class Window { MINUTE, DAY }

    private val lock = Any()

    /** Anrop per minut (epokminut → antal), de senaste 24 timmarna. */
    private val minutes = ArrayDeque<Pair<Long, Int>>()
    private var dayTotal = 0
    private val state = MutableStateFlow<Trip?>(null)

    /** `null` så länge spärren är öppen. */
    val tripped: StateFlow<Trip?> = state.asStateFlow()

    /** Räknar [count] lästa dokument; kastar [DataError.TooManyCalls] om spärren redan löst ut eller löser ut nu. */
    fun countReads(count: Int) = count(count)

    /** Räknar [count] skrivningar, som [countReads]. */
    fun countWrites(count: Int) = count(count)

    /** Kastar [DataError.TooManyCalls] om spärren löst ut – före ett anrop som inte ska göras alls. */
    fun ensureOpen() {
        if (state.value != null) throw DataError.TooManyCalls
    }

    /** Öppnar spärren igen och nollställer räkningen. Bara på uttrycklig begäran (t.ex. en knapp i banderollen). */
    fun reset() {
        synchronized(lock) {
            minutes.clear()
            dayTotal = 0
            state.value = null
        }
    }

    private fun count(count: Int) {
        require(count >= 0) { "count ska vara >= 0" }
        val trip = synchronized(lock) {
            state.value?.let { return@synchronized it }
            val minute = clock.now().epochSeconds / SECONDS_PER_MINUTE
            while (minutes.isNotEmpty() && minutes.first().first <= minute - MINUTES_PER_DAY) dayTotal -= minutes.removeFirst().second
            val current = if (minutes.lastOrNull()?.first == minute) minutes.removeLast().second else 0
            minutes.addLast(minute to current + count)
            dayTotal += count
            when {
                current + count > limits.perMinute -> Trip(Window.MINUTE, current + count, limits.perMinute)
                dayTotal > limits.perDay -> Trip(Window.DAY, dayTotal, limits.perDay)
                else -> null
            }?.also { state.value = it }
        }
        if (trip != null) throw DataError.TooManyCalls
    }

    /**
     * [upstream] som avslutas med [DataError.TooManyCalls] när spärren löser ut – också när det är någon annan som
     * räknat över gränsen – så att varje lyssnare stängs. Är spärren redan utlöst startar [upstream] aldrig.
     */
    fun <T> guard(upstream: Flow<T>): Flow<T> = channelFlow {
        ensureOpen()
        // Ett fel i ett barn avbryter hela flödet med just det felet, så att lyssnaren ser TooManyCalls.
        val watcher = launch {
            state.filterNotNull().first()
            throw DataError.TooManyCalls
        }
        upstream.collect { send(it) }
        watcher.cancel()
    }

    /** Väntar tills spärren löser ut (för appens banderoll och tester). */
    suspend fun awaitTrip(): Trip = state.filterNotNull().first()

    private companion object {
        const val SECONDS_PER_MINUTE = 60L
        const val MINUTES_PER_DAY = 24 * 60L
    }
}
