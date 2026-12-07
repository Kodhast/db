package se.kodhast.db.testing

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import se.kodhast.db.data.DataError
import se.kodhast.db.data.KeyedList
import se.kodhast.db.data.currentVersion
import se.kodhast.db.data.dataError
import se.kodhast.db.data.prepareForWrite
import se.kodhast.db.data.readDocument
import se.kodhast.db.data.sortForList
import se.kodhast.db.data.suspendRunCatching
import se.kodhast.db.data.withChangedRows
import se.kodhast.db.data.writeBlocker
import se.kodhast.db.schema.Migrate
import se.kodhast.db.schema.SchemaPolicy

class DocumentWritesTest {

    private val now = Instant.fromEpochSeconds(100)

    @Test
    fun `updatedAt sätts alltid och createdAt utan värde skrivs inte`() {
        val prepared = prepareForWrite(mapOf("name" to "x", "createdAt" to null, "updatedAt" to null), now)
        assertEquals(mapOf("name" to "x", "updatedAt" to now), prepared)
        assertFalse("createdAt" in prepared)
        val kept = prepareForWrite(mapOf("createdAt" to Instant.fromEpochSeconds(1)), now)
        assertEquals(Instant.fromEpochSeconds(1), kept["createdAt"])
    }

    @Test
    fun `äldre format går genom migreringen före decode, nuvarande och nyare läses som de är`() {
        val calls = mutableListOf<Int>()
        val renameNamn: Migrate = { from, collection, doc ->
            calls += from
            assertEquals("tags", collection)
            doc - "namn" + ("name" to doc["namn"])
        }
        val schema = SchemaPolicy(currentVersion = 2, migrate = renameNamn)
        val old = mapOf("namn" to "Promenad")
        assertEquals(Tag("p", "Promenad"), readDocument(TagCodec, "tags", 1, "p", old, schema))
        assertEquals(listOf(1), calls)
        val current = mapOf("name" to "Promenad")
        assertEquals(Tag("p", "Promenad"), readDocument(TagCodec, "tags", 2, "p", current, schema))
        assertEquals(Tag("p", "Promenad"), readDocument(TagCodec, "tags", 3, "p", current, schema))
        assertEquals(Tag("p", "Promenad"), readDocument(TagCodec, "tags", null, "p", current, schema))
        assertEquals(listOf(1), calls, "migreringen körs bara för äldre format")
    }

    @Test
    fun `listor sorteras på id och sedan sortOrder`() {
        val sorted = sortForList(listOf(Tag("c"), Tag("b", sortOrder = 1), Tag("a")))
        assertEquals(listOf("a", "c", "b"), sorted.map { it.id })
    }

    @Test
    fun `skrivskydd när användarens data är nyare än appen`() = runTest {
        assertNull(TestUserScope(version = TEST_SCHEMA.currentVersion).writeBlocker(TEST_SCHEMA))
        assertEquals(DataError.UpdateRequired, TestUserScope(version = TEST_SCHEMA.currentVersion + 1).writeBlocker(TEST_SCHEMA))
        assertNull(TestUserScope(uid = null, version = null).writeBlocker(TEST_SCHEMA))
    }

    @Test
    fun `okänd version spärrar skrivning - väntar först, sedan vägras den`() = runTest {
        val scope = TestUserScope(version = null)
        var result: DataError? = DataError.Unknown
        val job = launch { result = scope.writeBlocker(TEST_SCHEMA) }
        advanceTimeBy(1_000)
        scope.setVersion(TEST_SCHEMA.currentVersion)
        job.join()
        assertNull(result, "versionen kom inom väntetiden")
        assertEquals(DataError.Offline, TestUserScope(version = null).writeBlocker(TEST_SCHEMA), "versionen kom aldrig")
    }

    @Test
    fun `ett användardokument som inte går att läsa nekar skrivning i stället för att vänta ut den`() = runTest {
        val scope = TestUserScope(version = null)
        var result: DataError? = null
        val job = launch { result = scope.writeBlocker(TEST_SCHEMA) }
        advanceTimeBy(1_000)
        scope.unreadable.value = "uid-test"
        job.join()
        assertEquals(DataError.PermissionDenied, result)
        assertEquals(1_000L, testScheduler.currentTime, "nekandet väntar inte ut tidsgränsen")
    }

    @Test
    fun `en version från förra användaren gäller inte den nya`() = runTest {
        val scope = TestUserScope(uid = "gammal", version = TEST_SCHEMA.currentVersion)
        scope.uid.value = "ny"
        assertNull(scope.currentVersion())
        assertEquals(DataError.Offline, scope.writeBlocker(TEST_SCHEMA))
    }

    @Test
    fun `suspendRunCatching mappar fel och släpper igenom DataError`() = runTest {
        assertEquals(DataError.Offline, suspendRunCatching({ DataError.Offline }) { error("x") }.dataError())
        assertEquals(DataError.NotSignedIn, suspendRunCatching({ DataError.Unknown }) { throw DataError.NotSignedIn }.dataError())
        assertEquals(1, suspendRunCatching({ DataError.Unknown }) { 1 }.getOrThrow())
        assertNull(Result.success(1).dataError())
    }

    @Test
    fun `nycklade listor – bara ändrade rader läggs på det lagrade, matchade på nyckeln`() {
        val rows = KeyedList(listOf("reminders", "slots"), key = "slot")
        fun doc(vararg slots: Pair<String, String>, extra: Any = "x") = mapOf("reminders" to mapOf("slots" to slots.map { (slot, time) -> mapOf("slot" to slot, "time" to time) }, "on" to extra))
        val before = doc("morning" to "07:00", "evening" to "19:00")
        val after = doc("morning" to "06:15", "evening" to "19:00", extra = "y")
        val stored = doc("evening" to "20:30", "morning" to "07:00")

        val rebased = withChangedRows(before, after, stored, setOf(rows))

        assertEquals(doc("evening" to "20:30", "morning" to "06:15", extra = "y"), rebased, "lagrad ordning och rad, ändringen ovanpå, övrigt från after")
        assertEquals(after, withChangedRows(before, after, stored, emptySet()))
        val newRow = withChangedRows(doc("night" to "22:00"), doc("night" to "23:00"), stored, setOf(rows))
        assertEquals(stored, newRow, "en rad vars nyckel inte är lagrad läggs inte till (fast uppsättning)")
    }
}
