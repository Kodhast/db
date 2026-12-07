package se.kodhast.db.testing

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import se.kodhast.db.data.CallBrake
import se.kodhast.db.data.DataError
import se.kodhast.db.data.EntityCollection
import se.kodhast.db.data.FieldMerge
import se.kodhast.db.data.ListLimit
import se.kodhast.db.data.TargetExists
import se.kodhast.db.data.dataError
import se.kodhast.db.data.signedIn
import se.kodhast.db.schema.Doc
import se.kodhast.db.schema.DocCodec
import se.kodhast.db.schema.Identified
import se.kodhast.db.testing.ContractPaths.ENTRIES
import se.kodhast.db.testing.ContractPaths.GROUPS
import se.kodhast.db.testing.ContractPaths.ITEMS
import se.kodhast.db.testing.ContractPaths.MEMBERS
import se.kodhast.db.testing.ContractPaths.PLANS
import se.kodhast.db.testing.ContractPaths.TAGS
import se.kodhast.db.testing.ContractPaths.paths

/**
 * Kontraktet för `EntityCollection` (skill firestore-data-layer). Körs mot `FakeCollection` i JVM och mot riktig
 * `FirestoreCollection` + Firebase-emulatorn som instrumenttest – så att fejk och verklighet bevisligen beter sig lika.
 * Apparna kör det inte själva: det bevisas här, en gång. Modellerna står i `ContractModels.kt`.
 *
 * `updatedAt` bevisas mot testmodellen [StampedItem] – och för modeller utan fältet att det **inte** skrivs.
 */
abstract class CollectionContract {

    /** En ny, tom och skrivbar användare per test, med rå åtkomst förbi codecen. */
    interface Environment {
        val uid: String

        /** Tiden samlingarnas klocka anger. */
        val now: Instant

        /**
         * En samling med samlingarnas regler, som `CollectionSource` skapar dem i appen; [brake] = spärren mot för många
         * anrop, [listLimit] = listgränsen (`null` = standardgränsen).
         */
        fun <T : Identified> collection(codec: DocCodec<T>, name: String, path: (uid: String?) -> String, brake: CallBrake? = null, listLimit: ListLimit? = null): EntityCollection<T>

        /** Skriver ett dokument som det är, som en annan appversion skulle göra. */
        suspend fun writeRaw(path: String, id: String, doc: Doc)

        /** Läser ett dokument som det är lagrat (tidpunkter som [Instant]). */
        suspend fun readRaw(path: String, id: String): Doc?

        /** Användarens data får ett nyare format än appen. */
        fun makeUserNewerThanApp()

        /** Ingen användare är inloggad. */
        fun signOut()

        /** Samma användare är inloggad igen efter [signOut]. */
        fun signInAgain()
    }

    /**
     * Uppställningen i [createEnvironment] blockerar (mot emulatorn: inloggning och första
     * skrivningen); regeln fäller ett test som fastnar där eller i `@After`, i JVM och på enhet.
     */
    @get:Rule(order = StuckTestTimeout.OUTERMOST)
    val stuckTestTimeout = StuckTestTimeout.rule()

    protected abstract fun createEnvironment(): Environment

    private lateinit var env: Environment
    private lateinit var recipes: EntityCollection<Plan>
    private lateinit var medicines: EntityCollection<Item>
    private lateinit var options: EntityCollection<Tag>
    private lateinit var doses: EntityCollection<Entry>
    private lateinit var stamped: EntityCollection<StampedItem>
    private val recipesPath get() = paths.collection(env.uid, PLANS)
    private val medicinesPath get() = paths.collection(env.uid, ITEMS)
    private val optionsPath get() = paths.collection(env.uid, TAGS)
    private val dosesPath get() = paths.collection(env.uid, ENTRIES)

    @Before
    fun setUpEnvironment() {
        env = createEnvironment()
        recipes = userCollection(PlanCodec, PLANS)
        medicines = userCollection(ItemCodec, ITEMS)
        options = userCollection(TagCodec, TAGS)
        doses = userCollection(EntryCodec, ENTRIES)
        stamped = userCollection(StampedItemCodec, TAGS)
    }

    private fun contract(block: suspend () -> Unit) = runBlocking { withTimeout(TIMEOUT_MS) { block() } }

    private suspend fun <T> Flow<T>.awaitMatching(predicate: (T) -> Boolean): T = first(predicate)

    private fun dose(id: String, date: LocalDate, status: EntryStatus = EntryStatus.PLANNED) = Entry(id, date, name = "Alfa", status = status)

    private fun option(id: String, name: String = "", sortOrder: Int = 0) = Tag(id, name, sortOrder = sortOrder)

    private fun <T : Identified> userCollection(codec: DocCodec<T>, name: String, brake: CallBrake? = null, listLimit: ListLimit? = null) = env.collection(codec, name, { uid -> paths.collection(signedIn(uid), name) }, brake, listLimit)

    @Test
    fun upsert_syns_i_observe_sorterat_pa_sortOrder() = contract {
        options.upsert(option("b", "Två", sortOrder = 2)).getOrThrow()
        options.upsert(option("a", "Ett", sortOrder = 1)).getOrThrow()
        val list = options.observe().awaitMatching { it.size == 2 }
        assertEquals(listOf("a", "b"), list.map { it.id })
    }

    @Test
    fun observe_och_get_pa_id_ger_dokumentet_eller_null_for_okant_id() = contract {
        recipes.upsert(Plan("a", "Alfa")).getOrThrow()
        assertEquals("Alfa", recipes.observe("a").awaitMatching { it != null }?.name)
        assertEquals("Alfa", recipes.get("a").getOrThrow()?.name)
        assertNull(recipes.get("finns-inte").getOrThrow())
        assertNull(recipes.observe("finns-inte").first())
    }

    @Test
    fun upsert_pa_samma_id_ersatter_kanda_falt() = contract {
        recipes.upsert(Plan("a", "Alfa", active = true)).getOrThrow()
        recipes.upsert(Plan("a", "Beta", active = false)).getOrThrow()
        val stored = recipes.observe("a").awaitMatching { it?.name == "Beta" }
        assertEquals(false, stored?.active)
    }

    @Test
    fun delete_tar_bort_dokumentet() = contract {
        recipes.upsert(Plan("a", "Alfa")).getOrThrow()
        recipes.observe().awaitMatching { it.size == 1 }
        recipes.delete("a").getOrThrow()
        recipes.observe().awaitMatching { it.isEmpty() }
        assertNull(env.readRaw(recipesPath, "a"))
    }

    @Test
    fun update_skriver_bara_de_valda_falten_och_skapar_inget() = contract {
        medicines.upsert(Item("a", "Gamma")).getOrThrow()
        // En annan enhet har bytt namn; den här skriver bara stjärnan ur sin äldre kopia.
        medicines.upsert(Item("a", "Delta")).getOrThrow()
        medicines.update(Item("a", "Gamma", favorite = true), setOf(ItemCodec.FAVORITE)).getOrThrow()
        val updated = medicines.observe("a").awaitMatching { it?.favorite == true }
        assertEquals("Delta", updated?.name)
        medicines.update(Item("borta", "Borta"), setOf(ItemCodec.FAVORITE))
        assertNull(env.readRaw(medicinesPath, "borta"))
        assertTrue(medicines.update(Item("a", "Gamma"), setOf("finnsInte")).isFailure, "ett okänt fält är ett fel, inte en tyst no-op")
    }

    @Test
    fun update_tar_bort_falten_i_remove_och_inget_annat() = contract {
        env.writeRaw(medicinesPath, "a", mapOf("name" to "Gamma", "gammaltFält" to "bort", "framtidaFält" to "kvar"))
        medicines.update(Item("a", "Delta"), setOf("name"), remove = setOf("gammaltFält")).getOrThrow()
        medicines.observe("a").awaitMatching { it?.name == "Delta" }
        assertEquals(mapOf("name" to "Delta", "framtidaFält" to "kvar"), env.readRaw(medicinesPath, "a"))
    }

    @Test
    fun confirmed_ger_hela_samlingen() = contract {
        // Skrivet så att servern har dem (en egen skrivning kan ännu ligga i kö – den läses inte här).
        env.writeRaw(medicinesPath, "a", mapOf("name" to "Gamma"))
        env.writeRaw(medicinesPath, "b", mapOf("name" to "Epsilon"))
        assertEquals(listOf("a", "b"), medicines.confirmed().getOrThrow().map { it.id })
    }

    @Test
    fun updateAll_skriver_bara_faltet_i_alla() = contract {
        recipes.upsert(Plan("a", "Alfa")).getOrThrow()
        recipes.upsert(Plan("b", "Beta")).getOrThrow()
        recipes.updateAll(listOf(Plan("a", "Annat", active = false), Plan("b", "Annat", active = false)), setOf(PlanCodec.ACTIVE)).getOrThrow()
        val updated = recipes.observe().awaitMatching { list -> list.size == 2 && list.none { it.active } }
        assertEquals(listOf("Alfa", "Beta"), updated.map { it.name })
    }

    @Test
    fun update_ersatter_en_map_helt_och_skriver_inget_utanfor_falten() = contract {
        env.writeRaw(recipesPath, "a", mapOf("name" to "Alfa", SCHEDULE to mapOf("repeat" to "daily", "days" to emptyList<Long>(), "intervalDays" to 2L, "framtidaNyckel" to "grön")))
        recipes.update(Plan("a", "Annat namn", schedule = Schedule.Repeating(Repeat.INTERVAL, intervalDays = 3)), setOf(SCHEDULE)).getOrThrow()
        val updated = recipes.observe("a").awaitMatching { (it?.schedule as? Schedule.Repeating)?.repeat == Repeat.INTERVAL }!!
        assertEquals("Alfa", updated.name)
        val raw = env.readRaw(recipesPath, "a")!!
        assertEquals(
            (PlanCodec.encode(updated)[SCHEDULE] as Map<*, *>).keys,
            (raw[SCHEDULE] as Map<*, *>).keys,
            "inga kvarblivna nycklar från det gamla schemat"
        )
        assertEquals(setOf("name", SCHEDULE), raw.keys, "bara fältet skrivs – och updatedAt bara för en modell som har det")

        env.writeRaw(recipesPath, "b", mapOf("name" to "Beta"))
        recipes.update(Plan("b", "Annat namn", active = false), setOf(PlanCodec.ACTIVE)).getOrThrow()
        val written = recipes.observe("b").awaitMatching { it?.active == false }!!
        assertEquals("Beta", written.name)
    }

    @Test
    fun merge_skriver_bara_valda_falt_pa_djupet_och_bevarar_resten() = contract {
        val newer = mapOf("repeat" to "interval", "days" to emptyList<Long>(), "intervalDays" to 2L, "framtidaNyckel" to "grön")
        env.writeRaw(recipesPath, "a", mapOf("name" to "Alfa", "active" to true, SCHEDULE to newer, "framtidaFält" to "kvar"))
        // En äldre kopia med annat namn och upprepning: bara schemats intervall och aktiv skrivs.
        recipes.merge(
            Plan("a", "Gammalt namn", schedule = Schedule.Repeating(Repeat.DAILY, intervalDays = 3), active = false),
            setOf(listOf(SCHEDULE, "intervalDays"), listOf(PlanCodec.ACTIVE))
        ).getOrThrow()
        recipes.observe("a").awaitMatching { it?.active == false }
        val raw = env.readRaw(recipesPath, "a")!!
        assertEquals("Alfa", raw["name"])
        assertEquals("kvar", raw["framtidaFält"], "okänt toppfält")
        assertEquals(mapOf("repeat" to "interval", "days" to emptyList<Long>(), "intervalDays" to 3L, "framtidaNyckel" to "grön"), raw[SCHEDULE], "okänd nyckel i samma map")
        assertFalse("updatedAt" in raw, "updatedAt skrivs bara för en modell som har fältet")
    }

    @Test
    fun merge_skapar_dokumentet_med_bara_de_valda_falten() = contract {
        recipes.merge(Plan("ny", "Alfa", schedule = Schedule.Repeating(Repeat.INTERVAL, intervalDays = 4)), setOf(listOf(SCHEDULE, "intervalDays"))).getOrThrow()
        recipes.observe("ny").awaitMatching { it != null }
        assertEquals(mapOf(SCHEDULE to mapOf("intervalDays" to 4L)), env.readRaw(recipesPath, "ny"))
    }

    @Test
    fun merge_med_okant_falt_ar_ett_fel_och_vagras_nar_datan_ar_nyare() = contract {
        val item = Plan("a", "Alfa")
        assertTrue(recipes.merge(item, setOf(listOf("finnsInte"))).isFailure)
        assertTrue(recipes.merge(item, setOf(listOf("name", "inuti"))).isFailure, "name är ingen map")
        assertTrue(recipes.merge(item, setOf(listOf("$SCHEDULE.intervalDays"))).isFailure, "en punkt är ingen väg")
        assertNull(env.readRaw(recipesPath, "a"))
        env.makeUserNewerThanApp()
        assertEquals(DataError.UpdateRequired, recipes.merge(item, setOf(listOf(PlanCodec.ACTIVE))).dataError())
        assertNull(env.readRaw(recipesPath, "a"))
    }

    @Test
    fun cached_ger_listan_och_dokumentet_ur_cachen_och_null_for_okant_id() = contract {
        options.upsert(option("b", "Två", sortOrder = 2)).getOrThrow()
        options.upsert(option("a", "Ett", sortOrder = 1)).getOrThrow()
        assertEquals(listOf("a", "b"), options.cached().getOrThrow().map { it.id })
        assertEquals("Två", options.cached("b").getOrThrow()?.name)
        assertNull(options.cached("finns-inte").getOrThrow())
    }

    @Test
    fun confirmedFrom_ger_bara_dokument_fran_och_med_vardet() = contract {
        // Skrivet så att servern har dem – läsningen godtar bara serverns svar.
        for ((id, date) in listOf("igar" to "2026-09-20", "idag" to "2026-09-21", "imorgon" to "2026-09-22")) {
            env.writeRaw(dosesPath, id, mapOf("name" to "Alfa", EntryCodec.DATE to date))
        }
        env.writeRaw(dosesPath, "utan-datum", mapOf("name" to "Okänd dag"))
        val fromToday = doses.confirmedFrom(EntryCodec.DATE, "2026-09-21").getOrThrow()
        assertEquals(listOf("idag", "imorgon"), fromToday.map { it.id }.sorted(), "ett dokument utan fältet kommer inte med")
    }

    /** Doser 20–23 september och en utan datum, skrivna förbi codecen – underlaget för intervallens kontrakt. */
    private suspend fun writeDoseDays() {
        for ((id, date) in listOf("igar" to "2026-09-20", "idag" to "2026-09-21", "imorgon" to "2026-09-22", "sedan" to "2026-09-23")) {
            env.writeRaw(dosesPath, id, mapOf("name" to "Alfa", EntryCodec.DATE to date))
        }
        env.writeRaw(dosesPath, "utan-datum", mapOf("name" to "Okänd dag"))
    }

    /** [days] är 21–22 september ur [writeDoseDays]: båda gränserna inräknade, och en ny dos i intervallet syns, en utanför inte. */
    private suspend fun assertFollowsTwoDays(days: Flow<List<Entry>>) {
        assertEquals(listOf("idag", "imorgon"), days.awaitMatching { it.size == 2 }.map { it.id }, "båda gränserna inräknade; ett dokument utan fältet kommer inte med")
        doses.upsert(dose("ny", LocalDate(2026, 9, 21))).getOrThrow()
        doses.upsert(dose("utanfor", LocalDate(2026, 9, 24))).getOrThrow()
        assertEquals(listOf("idag", "imorgon", "ny"), days.awaitMatching { it.size == 3 }.map { it.id })
    }

    @Test
    fun observeBetween_ger_dokumenten_i_intervallet_och_foljer_andringar() = contract {
        writeDoseDays()
        assertFollowsTwoDays(doses.observeBetween(EntryCodec.DATE, "2026-09-21", "2026-09-22"))
        assertEquals(listOf("idag", "ny"), doses.observeBetween(EntryCodec.DATE, "2026-09-21", "2026-09-21").awaitMatching { it.size == 2 }.map { it.id }, "en enda dag")
    }

    @Test
    fun observeBetween_tystnar_utloggad_och_tar_upp_lyssningen_vid_inloggning() = contract {
        env.signOut()
        var signedIn = false
        val emissions = Channel<Pair<Boolean, List<String>>>(Channel.UNLIMITED)
        coroutineScope {
            val listening = launch { doses.observeBetween(EntryCodec.DATE, "2026-09-21", "2026-09-21").collect { emissions.send(signedIn to it.map(Entry::id)) } }
            // Ändras samlingen medan ingen är inloggad emitterar ett lyssnande flöde – det här ska tiga.
            env.writeRaw(dosesPath, "utloggad", mapOf("name" to "Alfa", EntryCodec.DATE to "2026-09-21"))
            signedIn = true
            env.signInAgain()
            val received = mutableListOf<Pair<Boolean, List<String>>>()
            while (received.lastOrNull()?.second?.contains("utloggad") != true) received += emissions.receive()
            assertTrue(received.all { it.first }, "inget emitterat utloggad – som observe(): $received")
            env.writeRaw(dosesPath, "inloggad", mapOf("name" to "Alfa", EntryCodec.DATE to "2026-09-21"))
            while (true) if ("inloggad" in emissions.receive().second) break
            listening.cancel()
        }
    }

    @Test
    fun observeHistory_ger_intervallet_och_foljer_egna_skrivningar_och_raderingar() = contract {
        writeDoseDays()
        val history = doses.observeHistory(EntryCodec.DATE, LocalDate(2026, 9, 21), LocalDate(2026, 9, 22))
        // En äldre post som skapas, ändras eller raderas i appen syns direkt – historikläget följer cachen.
        assertFollowsTwoDays(history)
        doses.delete("idag").getOrThrow()
        assertEquals(listOf("imorgon", "ny"), history.awaitMatching { it.size == 2 }.map { it.id })
        assertEquals(listOf("imorgon"), doses.observeHistory(EntryCodec.DATE, LocalDate(2026, 9, 22), LocalDate(2026, 9, 22)).awaitMatching { it.size == 1 }.map { it.id }, "en enda dag")
    }

    @Test
    fun observeHistory_tystnar_utloggad_och_tar_upp_lasningen_vid_inloggning() = contract {
        env.writeRaw(dosesPath, "fore", mapOf("name" to "Alfa", EntryCodec.DATE to "2026-09-21"))
        env.signOut()
        var signedIn = false
        val emissions = Channel<Pair<Boolean, List<String>>>(Channel.UNLIMITED)
        coroutineScope {
            val day = LocalDate(2026, 9, 21)
            val listening = launch { doses.observeHistory(EntryCodec.DATE, day, day).collect { emissions.send(signedIn to it.map(Entry::id)) } }
            signedIn = true
            env.signInAgain()
            val received = mutableListOf<Pair<Boolean, List<String>>>()
            while (received.lastOrNull()?.second?.contains("fore") != true) received += emissions.receive()
            assertTrue(received.all { it.first }, "inget emitterat utloggad – som observe(): $received")
            doses.upsert(dose("inloggad", day)).getOrThrow()
            while (true) if ("inloggad" in emissions.receive().second) break
            listening.cancel()
        }
    }

    @Test
    fun cachedBetween_ger_intervallet_en_gang_och_NotSignedIn_utloggad() = contract {
        for ((id, date) in listOf("igar" to "2026-09-20", "idag" to "2026-09-21", "imorgon" to "2026-09-22")) {
            env.writeRaw(dosesPath, id, mapOf("name" to "Alfa", EntryCodec.DATE to date))
        }
        doses.upsert(dose("ny", LocalDate(2026, 9, 21))).getOrThrow()
        assertEquals(listOf("idag", "ny"), doses.cachedBetween(EntryCodec.DATE, "2026-09-21", "2026-09-21").getOrThrow().map { it.id }.sorted())
        env.signOut()
        assertEquals(DataError.NotSignedIn, doses.cachedBetween(EntryCodec.DATE, "2026-09-21", "2026-09-21").dataError())
    }

    @Test
    fun createIfAbsent_skapar_bara_det_som_saknas_och_skriver_aldrig_over() = contract {
        // Tagen på en annan enhet, okänd för anroparens kopia – och ett okänt fält från en nyare app.
        env.writeRaw(dosesPath, "tagen", mapOf("name" to "Alfa", EntryCodec.STATUS to "taken", "framtidaFält" to "kvar"))
        doses.createIfAbsent(listOf(dose("tagen", LocalDate(2026, 9, 21)), dose("ny", LocalDate(2026, 9, 21)))).getOrThrow()
        doses.observe("ny").awaitMatching { it != null }
        assertEquals(mapOf("name" to "Alfa", EntryCodec.STATUS to "taken", "framtidaFält" to "kvar"), env.readRaw(dosesPath, "tagen"))
        assertEquals("planned", env.readRaw(dosesPath, "ny")?.get(EntryCodec.STATUS))
        doses.createIfAbsent(emptyList()).getOrThrow()
    }

    @Test
    fun move_flyttar_hela_det_lagrade_dokumentet_med_de_andrade_falten_ovanpa() = contract {
        // Det lagrade: ett okänt fält från en nyare app och en anteckning som en annan enhet ändrat –
        // anroparens kopia känner inte till någotdera.
        env.writeRaw(dosesPath, "gammal", mapOf(EntryCodec.DATE to "2026-09-21", "name" to "Alfa", EntryCodec.STATUS to "taken", "note" to "Annan enhet", "framtidaFält" to "kvar"))
        val before = dose("gammal", LocalDate(2026, 9, 21), EntryStatus.TAKEN)
        val after = before.copy(id = "ny", date = LocalDate(2026, 9, 22))
        doses.move("gammal", after, setOf(EntryCodec.DATE)).getOrThrow()
        doses.observe("ny").awaitMatching { it != null }
        assertEquals(
            mapOf(EntryCodec.DATE to "2026-09-22", "name" to "Alfa", EntryCodec.STATUS to "taken", "note" to "Annan enhet", "framtidaFält" to "kvar"),
            env.readRaw(dosesPath, "ny")
        )
        assertNull(env.readRaw(dosesPath, "gammal"), "källan är borta – flyttad, inte kopierad")
    }

    @Test
    fun move_skriver_inget_nar_kallan_saknas_eller_malet_redan_finns() = contract {
        env.writeRaw(dosesPath, "kalla", mapOf("name" to "Alfa", EntryCodec.STATUS to "taken"))
        env.writeRaw(dosesPath, "upptagen", mapOf("name" to "Gamma", EntryCodec.STATUS to "taken"))
        val moved = dose("upptagen", LocalDate(2026, 9, 22)).copy(name = "Skriver över")
        assertTrue(doses.move("kalla", moved, setOf(EntryCodec.DATE, EntryCodec.NAME)).exceptionOrNull() is TargetExists, "målet finns – skrivs aldrig över")
        assertEquals(mapOf("name" to "Gamma", EntryCodec.STATUS to "taken"), env.readRaw(dosesPath, "upptagen"))
        assertEquals(mapOf("name" to "Alfa", EntryCodec.STATUS to "taken"), env.readRaw(dosesPath, "kalla"), "källan står kvar")
        // Källan raderad under tiden (t.ex. på en annan enhet): den återuppstår inte under det nya id:t.
        assertEquals(DataError.NotFound, doses.move("raderad", dose("ny", LocalDate(2026, 9, 22)), setOf(EntryCodec.DATE)).dataError())
        assertNull(env.readRaw(dosesPath, "ny"))
        assertTrue(doses.move("kalla", dose("ny", LocalDate(2026, 9, 22)), setOf("finnsInte")).isFailure, "okänt fält är ett fel")
        assertNull(env.readRaw(dosesPath, "ny"))
    }

    @Test
    fun deleteIf_provar_villkoret_mot_det_lagrade_och_skapar_inget() = contract {
        doses.batch(listOf(dose("planerad", LocalDate(2026, 9, 21)), dose("tagen", LocalDate(2026, 9, 21)))).getOrThrow()
        // Anroparens kopia säger "planerad", men en annan enhet har hunnit ta dosen.
        env.writeRaw(dosesPath, "tagen", mapOf("name" to "Alfa", EntryCodec.STATUS to "taken"))
        doses.deleteIf(listOf("planerad", "tagen", "finns-inte")) { it.status == EntryStatus.PLANNED }.getOrThrow()
        doses.observe("planerad").awaitMatching { it == null }
        assertEquals("taken", env.readRaw(dosesPath, "tagen")?.get(EntryCodec.STATUS))
        assertNull(env.readRaw(dosesPath, "finns-inte"))
        doses.deleteIf(emptyList()) { true }.getOrThrow()
    }

    @Test
    fun updateIf_skriver_bara_falten_dar_det_lagrade_uppfyller_villkoret() = contract {
        doses.batch(listOf(dose("planerad", LocalDate(2026, 9, 21)), dose("tagen", LocalDate(2026, 9, 21)))).getOrThrow()
        // Anroparens kopia säger "planerad", men en annan enhet har hunnit ta dosen – och lagt till ett fält.
        env.writeRaw(dosesPath, "tagen", mapOf("name" to "Alfa", EntryCodec.STATUS to "taken", "framtidaFält" to "kvar"))
        val renamed = listOf("planerad", "tagen", "finns-inte").map { dose(it, LocalDate(2026, 9, 21)).copy(name = "Alfa Ny", note = "skrivs inte") }
        doses.updateIf(renamed, setOf(EntryCodec.NAME)) { it.status == EntryStatus.PLANNED }.getOrThrow()
        doses.observe("planerad").awaitMatching { it?.name == "Alfa Ny" }
        assertNull(env.readRaw(dosesPath, "planerad")?.get("note"), "bara de valda fälten")
        assertEquals(mapOf("name" to "Alfa", EntryCodec.STATUS to "taken", "framtidaFält" to "kvar"), env.readRaw(dosesPath, "tagen"))
        assertNull(env.readRaw(dosesPath, "finns-inte"), "skapar inget")
        assertTrue(doses.updateIf(renamed, setOf("finnsInte")) { true }.isFailure, "ett okänt fält är ett fel")
    }

    @Test
    fun updatedAt_satts_vid_upsert_update_updateIf_och_merge_och_createdAt_raderas_inte() = contract {
        val created = Instant.fromEpochSeconds(1_700_000_000)
        stamped.upsert(StampedItem("a", "Ett", createdAt = created)).getOrThrow()
        stamped.upsert(StampedItem("a", "Ett igen", createdAt = null)).getOrThrow()
        val upserted = stamped.observe("a").awaitMatching { it?.name == "Ett igen" }!!
        assertEquals(created, upserted.createdAt)
        assertEquals(env.now, upserted.updatedAt)

        env.writeRaw(optionsPath, "b", mapOf("name" to "Två"))
        stamped.update(StampedItem("b", "Annat namn", kind = "event"), setOf(StampedItemCodec.KIND)).getOrThrow()
        stamped.observe("b").awaitMatching { it?.kind == "event" }
        assertEquals(mapOf("name" to "Två", "kind" to "event", "updatedAt" to env.now), env.readRaw(optionsPath, "b"), "update skriver alltid updatedAt")

        env.writeRaw(optionsPath, "c", mapOf("name" to "Tre"))
        stamped.updateIf(listOf(StampedItem("c", kind = "event")), setOf(StampedItemCodec.KIND)) { true }.getOrThrow()
        stamped.observe("c").awaitMatching { it?.kind == "event" }
        assertEquals(env.now, env.readRaw(optionsPath, "c")?.get("updatedAt"), "updateIf skriver alltid updatedAt")

        env.writeRaw(optionsPath, "d", mapOf("name" to "Fyra", "framtidaFält" to "kvar"))
        stamped.merge(StampedItem("d", "Gammalt namn", kind = "event"), setOf(listOf(StampedItemCodec.KIND))).getOrThrow()
        stamped.observe("d").awaitMatching { it?.kind == "event" }
        assertEquals(mapOf("name" to "Fyra", "framtidaFält" to "kvar", "kind" to "event", "updatedAt" to env.now), env.readRaw(optionsPath, "d"))

        stamped.merge(StampedItem("ny", kind = "event"), setOf(listOf(StampedItemCodec.KIND))).getOrThrow()
        stamped.observe("ny").awaitMatching { it != null }
        assertEquals(mapOf("kind" to "event", "updatedAt" to env.now), env.readRaw(optionsPath, "ny"), "merge skapar med fälten och updatedAt")
    }

    @Test
    fun ett_olasbart_dokument_rors_inte_och_faller_inte_de_ovriga_villkorade_skrivningarna() = contract {
        val unreadable = mapOf(StampedItemCodec.NAME to StampedItemCodec.UNREADABLE, "kind" to "activity")
        env.writeRaw(optionsPath, "trasig", unreadable)
        env.writeRaw(optionsPath, "hel", mapOf(StampedItemCodec.NAME to "Ett", "kind" to "activity"))
        env.writeRaw(optionsPath, "bort", mapOf(StampedItemCodec.NAME to "Två", "kind" to "activity"))

        stamped.createIfAbsent(listOf(StampedItem("trasig", "Skriver över"), StampedItem("ny", "Fyra"))).getOrThrow()
        stamped.updateIf(listOf(StampedItem("trasig", "Ändrad"), StampedItem("hel", "Ändrad")), setOf(StampedItemCodec.NAME)) { true }.getOrThrow()
        stamped.deleteIf(listOf("trasig", "bort")) { true }.getOrThrow()

        stamped.observe("bort").awaitMatching { it == null }
        assertEquals(unreadable, env.readRaw(optionsPath, "trasig"), "oläsbart: varken skapat över, ändrat eller raderat")
        assertEquals("Fyra", env.readRaw(optionsPath, "ny")?.get(StampedItemCodec.NAME))
        assertEquals("Ändrad", env.readRaw(optionsPath, "hel")?.get(StampedItemCodec.NAME))
    }

    @Test
    fun villkorade_skrivningar_vagras_utloggad_och_nar_datan_ar_nyare() = contract {
        doses.upsert(dose("a", LocalDate(2026, 9, 21))).getOrThrow()
        doses.observe("a").awaitMatching { it != null }
        env.makeUserNewerThanApp()
        assertEquals(DataError.UpdateRequired, doses.createIfAbsent(listOf(dose("b", LocalDate(2026, 9, 21)))).dataError())
        assertEquals(DataError.UpdateRequired, doses.deleteIf(listOf("a")) { true }.dataError())
        assertEquals(DataError.UpdateRequired, doses.updateIf(listOf(dose("a", LocalDate(2026, 9, 21))), setOf(EntryCodec.NAME)) { true }.dataError())
        assertEquals(DataError.UpdateRequired, doses.move("a", dose("b", LocalDate(2026, 9, 22)), setOf(EntryCodec.DATE)).dataError())
        assertNull(env.readRaw(dosesPath, "b"))
        assertEquals("Alfa", env.readRaw(dosesPath, "a")?.get("name"))
        env.signOut()
        assertEquals(DataError.NotSignedIn, doses.confirmedFrom(EntryCodec.DATE, "2026-09-21").dataError())
    }

    @Test
    fun cached_utloggad_ger_NotSignedIn_direkt() = contract {
        env.signOut()
        assertEquals(DataError.NotSignedIn, recipes.cached().dataError())
        assertEquals(DataError.NotSignedIn, recipes.cached("a").dataError())
    }

    @Test
    fun setArchived_vaxlar_arkiverat_utan_att_rora_andra_falt() = contract {
        options.upsert(option("a", "Ett")).getOrThrow()
        options.setArchived("a", true).getOrThrow()
        assertEquals(true, options.observe("a").awaitMatching { it?.archived == true }?.archived)
        options.setArchived("a", false).getOrThrow()
        assertEquals("Ett", options.observe("a").awaitMatching { it?.archived == false }?.name)
    }

    @Test
    fun okant_falt_fran_en_nyare_app_bevaras_vid_upsert() = contract {
        env.writeRaw(medicinesPath, "a", mapOf("name" to "Gamma", "framtidaFält" to "grön"))
        val item = medicines.observe("a").awaitMatching { it != null }!!
        medicines.upsert(item.copy(name = "Gamma 500")).getOrThrow()
        medicines.observe("a").awaitMatching { it?.name == "Gamma 500" }
        assertEquals("grön", env.readRaw(medicinesPath, "a")?.get("framtidaFält"))
    }

    @Test
    fun tomt_valfritt_falt_forsvinner_vid_upsert() = contract {
        medicines.upsert(Item("a", "Gamma", note = "Max 3 g per dygn")).getOrThrow()
        medicines.upsert(Item("a", "Gamma", note = null)).getOrThrow()
        assertNull(medicines.observe("a").awaitMatching { it?.note == null }?.note)
        assertNull(env.readRaw(medicinesPath, "a")?.get("note"))
    }

    @Test
    fun okand_variant_fran_en_nyare_app_bevaras_nar_andra_falt_andras() = contract {
        val newer = mapOf("regel" to "fullmåne", "fas" to 3L)
        env.writeRaw(recipesPath, "a", mapOf("name" to "Nytt", SCHEDULE to newer))
        val item = recipes.observe("a").awaitMatching { it != null }!!
        assertEquals(Schedule.Unknown(newer), item.schedule)
        recipes.upsert(item.copy(note = "Till kvällen")).getOrThrow()
        recipes.observe("a").awaitMatching { it?.note == "Till kvällen" }
        assertEquals(newer, env.readRaw(recipesPath, "a")?.get(SCHEDULE))
    }

    @Test
    fun byte_fran_okand_till_kand_variant_sparar_den_kanda() = contract {
        env.writeRaw(recipesPath, "a", mapOf("name" to "Nytt", SCHEDULE to mapOf("regel" to "fullmåne")))
        val item = recipes.observe("a").awaitMatching { it != null }!!
        val known = Schedule.Repeating(Repeat.CUSTOM, setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))
        recipes.upsert(item.copy(schedule = known)).getOrThrow()
        val stored = recipes.observe("a").awaitMatching { it?.schedule is Schedule.Repeating }
        assertEquals(known, stored?.schedule)
    }

    @Test
    fun createdAt_raderas_inte_av_en_modell_utan_varde() = contract {
        val created = Instant.fromEpochSeconds(1_700_000_000)
        recipes.upsert(Plan("a", "Alfa", createdAt = created)).getOrThrow()
        recipes.upsert(Plan("a", "Alfa igen", createdAt = null)).getOrThrow()
        val stored = recipes.observe("a").awaitMatching { it?.name == "Alfa igen" }!!
        assertEquals(created, stored.createdAt)
    }

    @Test
    fun batch_skriver_och_tar_bort_i_ett_svep() = contract {
        medicines.batch(upserts = listOf(Item("a", "Gamma"), Item("b", "Epsilon"))).getOrThrow()
        medicines.observe().awaitMatching { it.size == 2 }
        medicines.batch(upserts = listOf(Item("c", "Zeta")), deletes = listOf("a")).getOrThrow()
        val list = medicines.observe().awaitMatching { it.map(Item::id).toSet() == setOf("b", "c") }
        assertEquals(setOf("b", "c"), list.map { it.id }.toSet())
        assertEquals(setOf("b", "c"), medicines.getAll().getOrThrow().map { it.id }.toSet())
    }

    @Test
    fun batch_med_merges_skriver_bara_varje_dokuments_falt_i_ett_svep() = contract {
        env.writeRaw(medicinesPath, "a", mapOf("name" to "Gamma", "dose" to "500", "framtidaFält" to "kvar"))
        env.writeRaw(medicinesPath, "b", mapOf("name" to "Epsilon", "dose" to "200", "framtidaFält" to "kvar"))
        medicines.batch(
            upserts = emptyList(),
            merges = listOf(
                FieldMerge(Item("a", "Annat", favorite = true), setOf(listOf(ItemCodec.FAVORITE))),
                FieldMerge(Item("b", "Annat", dose = "400"), setOf(listOf("dose"))),
                FieldMerge(Item("c", "Zeta", dose = "10"), setOf(listOf("dose")))
            )
        ).getOrThrow()
        medicines.observe().awaitMatching { list -> list.size == 3 && list.any { it.favorite } }
        val a = env.readRaw(medicinesPath, "a")!!
        assertEquals(listOf("Gamma", true, "kvar"), listOf(a["name"], a[ItemCodec.FAVORITE], a["framtidaFält"]))
        val b = env.readRaw(medicinesPath, "b")!!
        assertEquals(listOf("Epsilon", "400", "kvar"), listOf(b["name"], b["dose"], b["framtidaFält"]))
        val c = env.readRaw(medicinesPath, "c")!!
        assertEquals("10", c["dose"])
        assertFalse("name" in c, "ett saknat dokument skapas med bara fälten")

        val unknown = medicines.batch(upserts = listOf(Item("d", "Ny")), merges = listOf(FieldMerge(Item("e"), setOf(listOf("okänt")))))
        assertTrue(unknown.isFailure)
        assertNull(env.readRaw(medicinesPath, "d"), "ett okänt fält skriver inget alls")
    }

    @Test
    fun skrivning_vagras_nar_anvandarens_data_ar_nyare_an_appen() = contract {
        recipes.upsert(Plan("a", "Alfa")).getOrThrow()
        recipes.observe().awaitMatching { it.size == 1 }
        env.makeUserNewerThanApp()
        assertEquals(DataError.UpdateRequired, recipes.upsert(Plan("a", "Kapad")).dataError())
        assertEquals(DataError.UpdateRequired, recipes.delete("a").dataError())
        assertEquals(DataError.UpdateRequired, recipes.batch(listOf(Plan("b"))).dataError())
        assertEquals("Alfa", env.readRaw(recipesPath, "a")?.get("name"))
        assertTrue(TEST_SCHEMA.isNewerThanApp(TEST_SCHEMA.currentVersion + 1))
    }

    @Test
    fun setArchived_skapar_inget_dokument_som_inte_finns() = contract {
        options.setArchived("borta", true)
        assertNull(env.readRaw(optionsPath, "borta"))
    }

    @Test
    fun batch_over_500_skrivningar_delas_och_allt_skrivs() = contract {
        val many = List(501) { Item("m%03d".format(it), "Post $it") }
        medicines.batch(many).getOrThrow()
        assertEquals(501, medicines.observe().awaitMatching { it.size == 501 }.size)
    }

    /**
     * En kaskad: en undersamling med fler än 500 dokument skrivs under sin förälder och raderas i bitar om 500 före
     * föräldern – mot riktig Firestore med rules aktiva.
     */
    @Test
    fun undersamling_over_500_raderas_fore_foraldern() = contract {
        val episodes = userCollection(GroupCodec, GROUPS)
        val checkins = env.collection(MemberCodec, MEMBERS, { uid -> ContractPaths.members(signedIn(uid), "flu") })
        val ids = List(501) { "c%03d".format(it) }
        episodes.upsert(Group("flu", "Grupp")).getOrThrow()
        checkins.batch(ids.map { Member(it, value = it.takeLast(1).toInt()) }).getOrThrow()
        checkins.observe().awaitMatching { it.size == 501 }

        checkins.batch(emptyList(), deletes = ids).getOrThrow()
        checkins.observe().awaitMatching { it.isEmpty() }
        episodes.delete("flu").getOrThrow()
        assertNull(episodes.observe("flu").awaitMatching { it == null })
        assertNull(env.readRaw(ContractPaths.members(env.uid, "flu"), "c500"))
    }

    @Test
    fun lika_sortOrder_sorteras_pa_id_och_osorterbart_pa_id() = contract {
        options.batch(listOf(option("c"), option("a"), option("b"))).getOrThrow()
        assertEquals(listOf("a", "b", "c"), options.observe().awaitMatching { it.size == 3 }.map { it.id })
        recipes.batch(listOf(Plan("c"), Plan("a"), Plan("b"))).getOrThrow()
        assertEquals(listOf("a", "b", "c"), recipes.observe().awaitMatching { it.size == 3 }.map { it.id })
    }

    @Test
    fun utloggad_ger_skrivning_NotSignedIn_och_lasning_inget() = contract {
        env.signOut()
        assertEquals(DataError.NotSignedIn, recipes.upsert(Plan("a", "Alfa")).dataError())
        assertEquals(DataError.NotSignedIn, recipes.get("a").dataError())
    }

    @Test
    fun sparren_stanger_lyssnaren_och_vagrar_skrivningar_nar_den_lost_ut() = contract {
        val brake = CallBrake(CallBrake.Limits(perMinute = LIMIT, perDay = LIMIT))
        val braked = userCollection(ItemCodec, ITEMS, brake)
        coroutineScope {
            val listening = async { runCatching { braked.observe().collect { } }.exceptionOrNull() }
            // Varje skrivning räknas som minst en; lyssnarens läsningar från servern räknas också.
            val results = List(LIMIT + 2) { braked.upsert(Item("i$it", "Post $it")) }
            assertEquals(DataError.TooManyCalls, results.last().dataError(), "skrivningen efter gränsen vägras")
            assertEquals(DataError.TooManyCalls, listening.await(), "lyssnaren stängs")
        }
        assertTrue(brake.tripped.value != null)
        assertEquals(DataError.TooManyCalls, braked.get("i0").dataError(), "också läsningar vägras")
        assertEquals(DataError.TooManyCalls, runCatching { braked.observe().first() }.exceptionOrNull(), "en ny lyssnare startar inte")
        brake.reset()
        braked.upsert(Item("efter", "Efter")).getOrThrow()
    }

    @Test
    fun listsvar_kapas_vid_gransen_och_varnar_med_samlingen() = contract {
        val limit = ListLimit(max = LIST_LIMIT)
        val limited = userCollection(ItemCodec, ITEMS, listLimit = limit)
        repeat(LIST_LIMIT - 1) { limited.upsert(Item("i$it", "Post $it")).getOrThrow() }
        limited.awaitWrites().getOrThrow()
        assertEquals(LIST_LIMIT - 1, limited.confirmed().getOrThrow().size)
        assertEquals(LIST_LIMIT - 1, limited.observe().first().size)
        assertNull(limit.reached.value, "under gränsen ingen varning")

        repeat(2) { limited.upsert(Item("j$it", "Post $it")).getOrThrow() }
        limited.awaitWrites().getOrThrow()
        assertEquals(listOf("i0", "i1", "j0"), limited.confirmed().getOrThrow().map { it.id }.sorted(), "svaret är de första i id-ordning")
        assertEquals(ListLimit.Reached(ITEMS, LIST_LIMIT, LIST_LIMIT), limit.reached.value)
        assertEquals(LIST_LIMIT, limited.getAll().getOrThrow().size)
        assertEquals(LIST_LIMIT, limited.observe().first().size)
        assertEquals("j1", limited.get("j1").getOrThrow()?.id, "ett enskilt dokument nås ändå")
    }

    @Test
    fun newId_ger_unika_slumpade_id() = contract {
        val ids = List(50) { recipes.newId() }.toSet()
        assertEquals(50, ids.size)
        assertFalse(ids.any { it.isBlank() })
        assertNotEquals(recipes.newId(), recipes.newId())
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L

        /** Spärrens gräns i testet: långt under en riktig, så att den löser ut efter några anrop. */
        const val LIMIT = 6

        /** Listgränsen i testet ([ListLimit]): några dokument i stället för tiotusen. */
        const val LIST_LIMIT = 3

        /** Planens upprepning i dokumentet ([PlanCodec]). */
        const val SCHEDULE = PlanCodec.SCHEDULE
    }
}
