package se.kodhast.db.firestore

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath as FirestoreFieldPath
import com.google.firebase.firestore.Source
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import se.kodhast.db.data.CallBrake
import se.kodhast.db.data.DataError
import se.kodhast.db.data.ListLimit
import se.kodhast.db.data.RawDocuments
import se.kodhast.db.schema.Doc

/**
 * Läser alltid från servern: cachen innehåller bara
 * det som visats på enheten, och en export ur den skulle se hel ut men sakna dokument – som
 * `tools/db import --replace` då skulle radera. Utan nät blir det `DataError.Offline`. Används av
 * exporten i appen och importens och flyttens läge och verifiering. Läsningarna räknas i [brake] (flyttens och
 * importens egen spärr, `CallBrake.Limits.BULK`).
 *
 * Rules kräver en gräns på varje listfråga ([ListLimit]). En export får aldrig kapas – den läses därför i sidor om
 * [pageSize] dokument tills en sida inte är full.
 */
class FirestoreRawDocuments(
    private val firestore: FirestoreInstance,
    private val brake: CallBrake? = null,
    private val pageSize: Int = ListLimit.MAX
) : RawDocuments {
    init {
        require(pageSize in 1..ListLimit.MAX) { "pageSize ska vara 1..${ListLimit.MAX}" }
    }

    override suspend fun awaitPendingWrites() {
        if (!firestore.awaitPendingWrites(PENDING_TIMEOUT)) throw DataError.Offline
    }

    override suspend fun document(path: String): Doc? {
        brake?.ensureOpen()
        return firestore.db.document(path).get(Source.SERVER).await().also { brake?.countReads(1) }.data?.let(::fromFirestore)
    }

    /** Hela samlingen i id-ordning, sida för sida; en full sida följs alltid av en till (som kan vara tom). */
    override suspend fun collection(path: String): Map<String, Doc> {
        val pages = firestore.db.collection(path).orderBy(FirestoreFieldPath.documentId()).limit(pageSize.toLong())
        val result = LinkedHashMap<String, Doc>()
        var last: DocumentSnapshot? = null
        do {
            brake?.ensureOpen()
            val page = (last?.let(pages::startAfter) ?: pages).get(Source.SERVER).await()
            brake?.countReads(maxOf(1, page.size()))
            page.documents.forEach { result[it.id] = fromFirestore(it.data.orEmpty()) }
            last = page.documents.lastOrNull()
        } while (page.size() == pageSize)
        return result
    }

    /**
     * Grupper om 30 id:n per förälder, högst [PARALLEL] frågor i taget. Ett dokument med köade lokala skrivningar
     * (`metadata.hasPendingWrites`) utelämnas – serverns läge är inte känt för det, så importen räknar det som
     * overifierat i stället för att vänta in hela kön (`waitForPendingWrites` kan ta en minut utan nät).
     */
    override suspend fun documents(paths: Collection<String>): Map<String, Doc> = coroutineScope {
        val gate = Semaphore(PARALLEL)
        val groups = paths.groupBy({ it.substringBeforeLast('/') }, { it.substringAfterLast('/') })
            .flatMap { (parent, ids) -> ids.chunked(RawDocuments.ID_GROUP).map { group -> parent to group } }
            .map { (parent, ids) ->
                async {
                    gate.withPermit {
                        brake?.ensureOpen()
                        firestore.db.collection(parent).whereIn(FirestoreFieldPath.documentId(), ids).limit(ids.size.toLong()).get(Source.SERVER).await().also { brake?.countReads(maxOf(1, it.size())) }
                            .documents.filterNot { it.metadata.hasPendingWrites() }.associate { "$parent/${it.id}" to fromFirestore(it.data.orEmpty()) }
                    }
                }
            }
            .awaitAll()
        buildMap(paths.size) { groups.forEach(::putAll) }
    }

    private companion object {
        /** Når skrivningarna inte servern på den tiden räknas det som offline. */
        val PENDING_TIMEOUT = 60.seconds

        /** Samtidiga id-frågor – tillräckligt för tusentals dokument på sekunder utan att svälta nätet. */
        const val PARALLEL = 8
    }
}
