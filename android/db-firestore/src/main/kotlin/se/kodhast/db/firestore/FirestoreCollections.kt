package se.kodhast.db.firestore

import kotlin.time.Clock
import se.kodhast.db.data.CallBrake
import se.kodhast.db.data.CollectionSource
import se.kodhast.db.data.EntityCollection
import se.kodhast.db.data.HistoryCoverage
import se.kodhast.db.data.ListLimit
import se.kodhast.db.data.UserScope
import se.kodhast.db.schema.DocCodec
import se.kodhast.db.schema.Identified
import se.kodhast.db.schema.SchemaPolicy

/**
 * Riktiga [FirestoreCollection] för appens tabell över samlingar ([CollectionSource]). En instans per app (Hilt:
 * `@Provides @Singleton`), så att alla samlingar delar instans, synkläge, spärr, historikläge och listgräns.
 */
class FirestoreCollections(
    private val firestore: FirestoreInstance,
    private val scope: UserScope,
    private val sync: FirestoreSyncStatus,
    private val clock: Clock,
    private val schema: SchemaPolicy,
    private val brake: CallBrake? = null,
    private val coverage: HistoryCoverage? = null,
    /** Appens listgräns (en instans, som spärren); [ListLimit.reached] visas som en varning. */
    private val listLimit: ListLimit = ListLimit()
) : CollectionSource {
    override fun <T : Identified> collection(codec: DocCodec<T>, name: String, path: (uid: String?) -> String): EntityCollection<T> = FirestoreCollection(
        firestore = firestore,
        scope = scope,
        sync = sync,
        clock = clock,
        codec = codec,
        name = name,
        path = path,
        schema = schema,
        coverage = coverage,
        brake = brake,
        listLimit = listLimit
    )
}
