package se.kodhast.db.data

import se.kodhast.db.schema.DbPaths
import se.kodhast.db.schema.DocCodec
import se.kodhast.db.schema.Identified

/**
 * Skapar samlingar – den riktiga (`FirestoreCollections` i db-firestore) och testernas (`FakeCollections` i
 * db-testing) har samma gränssnitt, så att appens tabell över samlingar ([userCollection]) är densamma i båda.
 */
interface CollectionSource {
    /**
     * Samlingen [name] med [codec]; [path] ger sökvägen för ett uid och kastar [DataError.NotSignedIn] när ingen är
     * inloggad (`null`).
     */
    fun <T : Identified> collection(codec: DocCodec<T>, name: String, path: (uid: String?) -> String): EntityCollection<T>
}

/** Samlingen [name] direkt under användaren (`users/{uid}/<name>`). */
fun <T : Identified> CollectionSource.userCollection(paths: DbPaths, codec: DocCodec<T>, name: String): EntityCollection<T> = collection(codec, name) { uid -> paths.collection(signedIn(uid), name) }

/** Sökvägens uid, eller [DataError.NotSignedIn] när ingen är inloggad. */
fun signedIn(uid: String?): String = uid ?: throw DataError.NotSignedIn
