package se.kodhast.db.firestore

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FirestoreRawDocuments] mot emulatorn, vars rules nekar en listfråga utan gräns: exporten läser hela samlingen i
 * sidor, också när antalet är en jämn multipel av sidstorleken, och id-läsningen bär en gräns.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreRawDocumentsTest {

    @get:Rule
    val emulator = FirebaseEmulator()

    @Test
    fun collection_laser_alla_dokument_i_sidor() = runBlocking {
        val user = emulator.newUser()
        val path = FirebaseEmulator.PATHS.collection(user.uid, "items")
        val ids = List(7) { "i$it" }
        ids.forEach { user.db.collection(path).document(it).set(mapOf("name" to it)).await() }

        assertEquals(ids, FirestoreRawDocuments(user.firestore, pageSize = 3).collection(path).keys.toList(), "7 över sidor om 3")
        assertEquals(ids.toSet(), FirestoreRawDocuments(user.firestore, pageSize = 7).collection(path).keys, "jämn multipel: en tom sista sida")
        assertEquals(ids.toSet(), FirestoreRawDocuments(user.firestore).collection(path).keys, "standardgränsen")
    }

    @Test
    fun documents_laser_pa_id_med_grans() = runBlocking {
        val user = emulator.newUser()
        val path = FirebaseEmulator.PATHS.collection(user.uid, "items")
        listOf("a", "b").forEach { user.db.collection(path).document(it).set(mapOf("name" to it)).await() }

        val found = FirestoreRawDocuments(user.firestore).documents(listOf("$path/a", "$path/b", "$path/saknas"))
        assertEquals(setOf("$path/a", "$path/b"), found.keys)
    }
}
