package se.kodhast.db.firestore

import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.rules.ExternalResource
import se.kodhast.db.data.CallBrake
import se.kodhast.db.data.EntityCollection
import se.kodhast.db.data.ListLimit
import se.kodhast.db.schema.DbPaths
import se.kodhast.db.schema.DocCodec
import se.kodhast.db.schema.Identified
import se.kodhast.db.schema.SchemaPolicy
import se.kodhast.db.testing.FixedClock
import se.kodhast.db.testing.MemoryDayMarks
import se.kodhast.db.testing.TEST_SCHEMA
import se.kodhast.db.testing.TestUserScope
import se.kodhast.db.testing.testCoverage

/**
 * Firebase-emulatorerna på värddatorn (10.0.2.2 från Android-emulatorn), projekt `demo-db`, den namngivna databasen
 * [DATABASE] (som apparnas egna databaser i det delade projektet), som JUnit-regel. Rör aldrig en riktig databas –
 * `demo-`-projekt finns bara i emulatorn. Startas med `firebase emulators:start` i `emulator/` (README).
 *
 * **Varje testanvändare har en egen [FirebaseApp]** – egen `FirebaseAuth`, egen Firestore-instans och egen lokal cache
 * – och är inloggad innan dess Firestore-instans skapas, så att ett användarbyte aldrig sker under en levande instans
 * (en skrivning direkt efter `signOut` + `signInAnonymously` på samma app kunde hamna i förra användarens kö och aldrig
 * kvitteras). [after] avslutar testets Firestore-instanser och loggar ut användarna; apparna raderas inte (Firebase
 * Auths interna register pekar på den första appen, och `FirebaseApp.delete()` fäller då `useEmulator` för senare appar).
 *
 * Varje steg mot emulatorerna har en tidsgräns ([STEP_TIMEOUT]) med ett felmeddelande som säger vilket steg som inte
 * svarade.
 */
class FirebaseEmulator : ExternalResource() {
    private val instances = CopyOnWriteArrayList<Pair<FirebaseApp, FirestoreInstance>>()

    @Volatile
    private var active = false

    override fun before() {
        active = true
    }

    override fun after() {
        active = false
        val closed = instances.map { (app, firestore) ->
            runCatching {
                Tasks.await(firestore.db.terminate(), 10, TimeUnit.SECONDS)
                FirebaseAuth.getInstance(app).signOut()
            }
        }
        instances.clear()
        closed.firstOrNull { it.isFailure }?.getOrThrow()
    }

    /** En ny anonym användare, inloggad i auth-emulatorn, utan användardokument. */
    suspend fun newSignedInUser(): EmulatorUser {
        check(active) { "FirebaseEmulator används som @get:Rule – annars stängs apparna aldrig" }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = FirebaseApp.initializeApp(context, OPTIONS, "emulator-$RUN-${counter.incrementAndGet()}")
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator(HOST, AUTH_PORT) }
        val uid = step("Anonym inloggning i auth-emulatorn (:$AUTH_PORT)") {
            checkNotNull(auth.signInAnonymously().await().user) { "Auth-emulatorn gav ingen användare" }.uid
        }
        val firestore = FirestoreInstance.forDatabase(Dispatchers.IO, DATABASE, app = { app }) {
            useEmulator(HOST, FIRESTORE_PORT)
            check(firestoreSettings.host == "$HOST:$FIRESTORE_PORT") { "Testerna får bara köras mot emulatorn" }
        }
        instances += app to firestore
        return EmulatorUser(uid, firestore)
    }

    /** En ny inloggad användare med användardokumentet i första formatet, skrivet med SDK:t som appen. */
    suspend fun newUser(): EmulatorUser {
        val user = newSignedInUser()
        return step("Skrivningen av ${PATHS.user(user.uid)} till firestore-emulatorn (:$FIRESTORE_PORT, databas $DATABASE)") {
            user.db.document(PATHS.user(user.uid)).set(mapOf(SchemaPolicy.FIELD to TEST_SCHEMA.firstVersion.toLong())).await()
            user
        }
    }

    companion object {
        private const val HOST = "10.0.2.2"
        private const val PROJECT = "demo-db"

        /** Den namngivna databasen i emulatorn – som `fonder` i det riktiga projektet. */
        const val DATABASE = "testdb"
        private const val FIRESTORE_PORT = 8080
        private const val AUTH_PORT = 9099

        val PATHS = DbPaths()

        /** Ett steg mot emulatorn tar normalt under en sekund. */
        val STEP_TIMEOUT = 20.seconds

        /** Appnamnen är unika per körning, så att ingen inloggning eller cache från en tidigare körning återanvänds. */
        private val RUN = UUID.randomUUID().toString().take(8)
        private val counter = AtomicInteger()

        private val OPTIONS: FirebaseOptions = FirebaseOptions.Builder()
            .setProjectId(PROJECT)
            .setApplicationId("1:1:android:1")
            .setApiKey("demo-nyckel")
            .build()

        private suspend fun <T : Any> step(what: String, block: suspend () -> T): T = withTimeoutOrNull(STEP_TIMEOUT) { block() }
            ?: throw AssertionError("$what svarade inte inom $STEP_TIMEOUT – körs Firebase-emulatorerna (firestore, auth) med projektet $PROJECT?")

        fun sync() = FirestoreSyncStatus(CoroutineScope(Dispatchers.Default))
    }
}

/** En inloggad testanvändare med sin egen Firestore-instans ([FirebaseEmulator]). */
class EmulatorUser(val uid: String, val firestore: FirestoreInstance) {
    val db get() = firestore.db

    fun <T : Identified> collection(scope: TestUserScope, codec: DocCodec<T>, name: String, path: (uid: String?) -> String, clock: FixedClock, brake: CallBrake?, listLimit: ListLimit = ListLimit()): EntityCollection<T> = FirestoreCollection(firestore, scope, FirebaseEmulator.sync(), clock, codec, name, path, TEST_SCHEMA, testCoverage(MemoryDayMarks(), clock), brake, listLimit = listLimit)
}
