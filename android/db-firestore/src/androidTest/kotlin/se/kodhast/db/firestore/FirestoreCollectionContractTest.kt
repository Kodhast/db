package se.kodhast.db.firestore

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Rule
import org.junit.runner.RunWith
import se.kodhast.db.data.CallBrake
import se.kodhast.db.data.ListLimit
import se.kodhast.db.schema.Doc
import se.kodhast.db.schema.DocCodec
import se.kodhast.db.schema.Identified
import se.kodhast.db.testing.CollectionContract
import se.kodhast.db.testing.FixedClock
import se.kodhast.db.testing.TEST_SCHEMA
import se.kodhast.db.testing.TestUserScope

/**
 * `CollectionContract` mot riktig [FirestoreCollection] och Firebase-emulatorn, i en namngiven databas med rules och
 * anonym inloggning – en ny användare med egen Firestore-instans per test. Körs bara när db-firestore eller kontraktet
 * ändrats (CI).
 */
@RunWith(AndroidJUnit4::class)
class FirestoreCollectionContractTest : CollectionContract() {

    @get:Rule
    val emulator = FirebaseEmulator()

    override fun createEnvironment(): Environment = runBlocking {
        val user = emulator.newUser()
        val scope = TestUserScope(user.uid)
        val clock = FixedClock()
        object : Environment {
            override val uid = user.uid
            override val now = clock.instant

            override fun <T : Identified> collection(codec: DocCodec<T>, name: String, path: (uid: String?) -> String, brake: CallBrake?, listLimit: ListLimit?) = user.collection(scope, codec, name, path, clock, brake, listLimit ?: ListLimit())

            override suspend fun writeRaw(path: String, id: String, doc: Doc) {
                user.db.collection(path).document(id).set(toFirestore(doc)).await()
            }

            // Serverns version, efter att appens köade skrivningar har kvitterats: `observe` kan redan ha visat
            // den lokala skrivningen medan en vanlig `get()` hinner svara med serverns äldre dokument.
            override suspend fun readRaw(path: String, id: String): Doc? {
                user.db.waitForPendingWrites().await()
                return user.db.collection(path).document(id).get(Source.SERVER).await().data?.let(::fromFirestore)
            }

            override fun makeUserNewerThanApp() = scope.setVersion(TEST_SCHEMA.currentVersion + 1)

            override fun signOut() {
                scope.uid.value = null
            }

            override fun signInAgain() {
                scope.uid.value = user.uid
            }
        }
    }
}
