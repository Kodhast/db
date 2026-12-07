package se.kodhast.db.schema

import kotlin.random.Random

/**
 * Numeriska id:n som skapas i appen, också offline (ingen autoökning): ett slumpat positivt `Long` under 2^53, så att
 * JavaScript (`tools/db`, webbapparna) läser det exakt. För appar vars modeller har `Long`-id (Fonder, från Room);
 * appar med text-id använder `EntityCollection.newId()`. Med några tusen dokument är krockrisken försumbar, men
 * [newLongId] prövar ändå att id:t är ledigt.
 */
object SafeIds {
    /** Största heltal som ett JavaScript-tal bär exakt (`Number.MAX_SAFE_INTEGER`). */
    const val MAX_SAFE: Long = (1L shl 53) - 1

    /** Ett nytt id i 1..[MAX_SAFE] som [taken] inte känner till; ger upp efter [attempts] försök. */
    fun newLongId(taken: (Long) -> Boolean = { false }, random: Random = Random.Default, attempts: Int = 16): Long {
        repeat(attempts) {
            val id = random.nextLong(1, MAX_SAFE + 1)
            if (!taken(id)) return id
        }
        error("Hittade inget ledigt id efter $attempts försök")
    }

    /** Om [id] går att lagra och läsa exakt i alla klienter. */
    fun isSafe(id: Long): Boolean = id in 1..MAX_SAFE
}
