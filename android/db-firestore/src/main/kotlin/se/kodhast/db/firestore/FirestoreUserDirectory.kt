package se.kodhast.db.firestore

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import se.kodhast.db.data.DataError
import se.kodhast.db.data.UserDirectory
import se.kodhast.db.data.suspendRunCatching
import se.kodhast.db.schema.DbPaths
import se.kodhast.db.schema.Doc

/**
 * `users/{uid}` skapas i en transaktion: den läser från servern och skriver bara om dokumentet
 * saknas, så att ett befintligt dokument aldrig skrivs över – och den kräver nät, så att ett tomt
 * svar betyder att dokumentet verkligen saknas.
 */
class FirestoreUserDirectory(private val firestore: FirestoreInstance, private val paths: DbPaths) : UserDirectory {

    override suspend fun createIfMissing(uid: String, initial: Doc): Result<Doc> = suspendRunCatching(::firestoreError) {
        val db = firestore.db
        val ref = db.document(paths.user(uid))
        val data = toFirestore(initial)
        // Utan svar i tid räknas det som offline; nästa försök gör samma sak, så det blir aldrig två.
        withTimeoutOrNull(CREATE_TIMEOUT) {
            db.runTransaction { transaction ->
                val snapshot = transaction.get(ref)
                if (snapshot.exists()) {
                    fromFirestore(snapshot.data.orEmpty())
                } else {
                    transaction.set(ref, data)
                    initial
                }
            }.await()
        } ?: throw DataError.Offline
    }

    private companion object {
        val CREATE_TIMEOUT = 15.seconds
    }
}
