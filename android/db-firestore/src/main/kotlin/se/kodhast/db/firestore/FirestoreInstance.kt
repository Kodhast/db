package se.kodhast.db.firestore

import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import se.kodhast.db.data.LocalCacheCleaner
import se.kodhast.db.data.suspendRunCatching

/**
 * Appens Firestore-instans – för appens egen, namngivna databas ([forDatabase]). En avslutad instans (`terminate`)
 * går inte att använda igen, så klasserna i db-firestore hämtar [db] här vid varje anrop i stället för att hålla en egen
 * referens – efter [clear] får de den nya instansen. [create] bygger och konfigurerar en instans
 * (cache, emulator i tester) och anropas igen efter varje [clear].
 */
class FirestoreInstance(
    private val io: CoroutineDispatcher,
    private val create: () -> FirebaseFirestore
) : LocalCacheCleaner {
    private val lock = Any()
    private var current: FirebaseFirestore? = null

    val db: FirebaseFirestore
        get() = synchronized(lock) { current ?: create().also { current = it } }

    override suspend fun awaitPendingWrites(timeout: Duration): Boolean = // await() ger null även när det lyckas (Task<Void>) – därför ett eget kvitto.
        withTimeoutOrNull(timeout) {
            db.waitForPendingWrites().await()
            true
        } ?: false

    /**
     * `clearPersistence` kräver en avslutad (eller oanvänd) instans, och filerna får inte vara
     * öppnade av en ny instans medan de raderas – annars skriver den nya instansen till filer som
     * strax försvinner, och osynkade skrivningar kan gå förlorade (regel 1). Låset hålls därför
     * hela vägen, och [db] väntar under tiden. Varje steg har en tidsgräns ([TASK_TIMEOUT_SECONDS]):
     * en Firestore som aldrig svarar ger ett fel (utloggningen rapporterar det) i stället för att
     * låsa [db] – och allt som hämtar instansen – för alltid.
     */
    override suspend fun clear(): Result<Unit> = suspendRunCatching(::firestoreError) {
        withContext(io) {
            synchronized(lock) {
                val old = current ?: create()
                current = null
                Tasks.await(old.terminate(), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                Tasks.await(old.clearPersistence(), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
        }
    }

    companion object {
        /** Båda stegen tar normalt millisekunder; tiotals sekunder betyder att något hänger. */
        private const val TASK_TIMEOUT_SECONDS = 10L

        /** Offline först: persistent lokal cache, 100 MB – långt över en apps några tusen dokument. */
        const val DEFAULT_CACHE_BYTES = 100L * 1024 * 1024

        /** Standarddatabasen i ett Firebase-projekt. Varje app har i stället en egen namngiven databas. */
        const val DEFAULT_DATABASE = "(default)"

        /**
         * Instansen för databasen [databaseId] (t.ex. `fonder`) i projektet som [app] pekar på, med persistent cache på
         * [cacheBytes]. En namngiven databas per app i ett delat projekt: appens rules och data rör aldrig någon annan
         * apps. [configure] körs på varje ny instans (efter [clear] också) – t.ex. `useEmulator` i tester.
         */
        fun forDatabase(
            io: CoroutineDispatcher,
            databaseId: String,
            cacheBytes: Long = DEFAULT_CACHE_BYTES,
            app: () -> FirebaseApp = { FirebaseApp.getInstance() },
            configure: FirebaseFirestore.() -> Unit = {}
        ): FirestoreInstance {
            require(databaseId.isNotBlank()) { "databaseId saknas" }
            return FirestoreInstance(io) {
                FirebaseFirestore.getInstance(app(), databaseId).apply {
                    firestoreSettings = firestoreSettings {
                        setLocalCacheSettings(persistentCacheSettings { setSizeBytes(cacheBytes) })
                    }
                    configure()
                }
            }
        }
    }
}
