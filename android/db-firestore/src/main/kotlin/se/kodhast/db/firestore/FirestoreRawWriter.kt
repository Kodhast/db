package se.kodhast.db.firestore

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.SetOptions
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import se.kodhast.db.data.CallBrake
import se.kodhast.db.data.DataError
import se.kodhast.db.data.RawDocumentWriter
import se.kodhast.db.data.RawDocumentWriter.Companion.MAX_BATCH
import se.kodhast.db.data.suspendRunCatching
import se.kodhast.db.schema.RawDocument

/**
 * Råa dokument med merge, som `tools/db import` fast genom rules. Väntar på serverns kvitto: importen och flytten är
 * inte offline först – det som verifieras ska vara det som faktiskt finns i molnet. Skrivningarna räknas i [brake]
 * (flyttens och importens egen spärr, `CallBrake.Limits.BULK`).
 */
class FirestoreRawWriter(private val firestore: FirestoreInstance, private val brake: CallBrake? = null) : RawDocumentWriter {
    override suspend fun writeBatch(documents: List<RawDocument>): Result<Unit> = suspendRunCatching(::firestoreError) {
        require(documents.size <= MAX_BATCH) { "högst $MAX_BATCH skrivningar per batch" }
        brake?.countWrites(documents.size)
        val db = firestore.db
        val batch = db.batch()
        for (document in documents) batch.set(db.document(document.path), toFirestore(document.data), SetOptions.merge())
        awaitServer(batch.commit())
    }

    override suspend fun deleteBatch(paths: List<String>): Result<Unit> = suspendRunCatching(::firestoreError) {
        require(paths.size <= MAX_BATCH) { "högst $MAX_BATCH raderingar per batch" }
        brake?.countWrites(paths.size)
        val db = firestore.db
        val batch = db.batch()
        for (path in paths) batch.delete(db.document(path))
        awaitServer(batch.commit())
    }

    /** Serverns kvitto, eller `Offline` när det inte kommer i tid. `await()` ger null även när det lyckas (Task<Void>). */
    private suspend fun awaitServer(task: Task<Void>) {
        val committed = withTimeoutOrNull(COMMIT_TIMEOUT) {
            task.await()
            true
        }
        if (committed != true) throw DataError.Offline
    }

    private companion object {
        /** En batch om 500 dokument tar normalt sekunder; utan nät står den i kö för alltid. */
        val COMMIT_TIMEOUT = 60.seconds
    }
}
