package se.kodhast.db.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Gränsen för listfrågor: varje fråga på en samling får `limit(max)`, så att en bugg inte kan läsa obegränsat – apparnas
 * `firestore.rules` nekar en listfråga utan gräns eller med en gräns över [MAX]. Appen läser hela samlingar, så ett svar
 * som når gränsen kan sakna dokument; det syns då i [reached] (appen visar en varning) i stället för att appen tyst
 * visar för lite. Samma regler som `ListLimit` i webbpaketet.
 *
 * En instans per app, delad av alla samlingar som [CallBrake]. Varningen står kvar tills appen startas om: data som
 * saknats i ett svar kan ha använts i en beräkning.
 */
class ListLimit(val max: Int = MAX) {
    init {
        require(max in 1..MAX) { "max ska vara 1..$MAX" }
    }

    /** Ett svar från samlingen [collection] nådde gränsen: [count] dokument, gränsen [limit]. Aldrig något värde. */
    data class Reached(val collection: String, val count: Int, val limit: Int)

    private val state = MutableStateFlow<Reached?>(null)

    /** `null` så länge inget svar nått gränsen; annars det senaste som gjorde det. */
    val reached: StateFlow<Reached?> = state.asStateFlow()

    /** Noterar ett svar med [count] dokument ur [collection]; når det gränsen sätts [reached]. */
    fun record(collection: String, count: Int) {
        require(count >= 0) { "count ska vara >= 0" }
        if (count >= max) state.value = Reached(collection, count, max)
    }

    companion object {
        /** Den högsta gräns apparnas rules godtar (`request.query.limit <= 10000`). */
        const val MAX = 10_000
    }
}
