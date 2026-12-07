package se.kodhast.db.firestore

import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import se.kodhast.db.data.DataError
import se.kodhast.db.data.FALLBACK_FIRST_RETRY
import se.kodhast.db.data.FALLBACK_MAX_RETRY
import se.kodhast.db.data.UserVersionSource
import se.kodhast.db.data.retryWithBackoff
import se.kodhast.db.schema.DbPaths
import se.kodhast.db.schema.SchemaPolicy

/**
 * Läser `schemaVersion` direkt ur `users/{uid}` (utan codec – används av appens session). Ett dokument
 * som inte finns ger `null`; ett utan fältet, eller med ett värde under det första formatet, får
 * [SchemaPolicy.firstVersion] ([SchemaPolicy.versionOf]).
 * Nekar servern läsningen avslutas flödet med [DataError.PermissionDenied]. Bara
 * `PERMISSION_DENIED` räknas: ett tillfälligt `UNAUTHENTICATED` (token som förnyas) och alla andra
 * fel försöker igen, så att versionen aldrig blir okänd för gott.
 */
class FirestoreUserVersions(
    private val firestore: FirestoreInstance,
    private val paths: DbPaths,
    private val schema: SchemaPolicy
) : UserVersionSource {
    override fun schemaVersion(uid: String): Flow<Int?> = firestore.db.document(paths.user(uid)).snapshots()
        .map { doc -> if (doc.exists()) schema.versionOf(doc.get(SchemaPolicy.FIELD)) else null }
        .catch { error ->
            throw if (error.firestoreCode() == Code.PERMISSION_DENIED) DataError.PermissionDenied else error
        }
        .retryWithBackoff(first = FALLBACK_FIRST_RETRY, max = FALLBACK_MAX_RETRY, retryOn = { it != DataError.PermissionDenied })

    /** `update`, inte `set`: bara versionen ändras, och ett dokument som inte finns skapas inte. */
    override fun stamp(uid: String, version: Int) {
        firestore.db.document(paths.user(uid)).update(SchemaPolicy.FIELD, version)
    }
}
