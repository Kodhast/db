package se.kodhast.db.testing

import kotlin.time.Instant
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import se.kodhast.db.schema.DatedCodec
import se.kodhast.db.schema.DbPaths
import se.kodhast.db.schema.Doc
import se.kodhast.db.schema.DocCodec
import se.kodhast.db.schema.Identified
import se.kodhast.db.schema.Sortable
import se.kodhast.db.schema.ValueCodec
import se.kodhast.db.schema.WireEnum
import se.kodhast.db.schema.asDoc
import se.kodhast.db.schema.bool
import se.kodhast.db.schema.encodeDate
import se.kodhast.db.schema.encodeWeekdays
import se.kodhast.db.schema.encodeWire
import se.kodhast.db.schema.instant
import se.kodhast.db.schema.int
import se.kodhast.db.schema.localDate
import se.kodhast.db.schema.nested
import se.kodhast.db.schema.string
import se.kodhast.db.schema.stringOrNull
import se.kodhast.db.schema.weekdays
import se.kodhast.db.schema.wire
import se.kodhast.db.schema.wireValue

// Kontraktstestets egna modeller ([CollectionContract]) – var och en prövar en sorts dokument, oberoende av apparna:
// [Plan] ett nästlat värde med okänd variant, valfritt fält och `createdAt`; [Item] enkla fält och stora batchar;
// [Tag] det som sorteras på `sortOrder` och arkiveras; [Entry] villkorade skrivningar och läsning på datum; [Group] och
// [Member] en undersamling. Alla ligger under `users/{uid}` ([ContractPaths]).

/** Sökvägarna i kontraktstestet – samma regel som apparnas ([DbPaths]). */
object ContractPaths {
    val paths = DbPaths()
    const val PLANS = "plans"
    const val ITEMS = "items"
    const val TAGS = "tags"
    const val ENTRIES = "entries"
    const val GROUPS = "groups"
    const val MEMBERS = "members"

    fun members(uid: String, groupId: String) = paths.subcollection(uid, GROUPS, groupId, MEMBERS)
}

enum class Repeat(override val wire: String) : WireEnum {
    DAILY("daily"),
    INTERVAL("interval"),
    CUSTOM("custom")
}

/** Ett nästlat värde: en känd variant, eller ett okänt format från en nyare app som skrivs tillbaka oförändrat. */
sealed interface Schedule {
    data class Repeating(val repeat: Repeat = Repeat.DAILY, val days: Set<DayOfWeek> = emptySet(), val intervalDays: Int = 1) : Schedule

    data class Unknown(val raw: Any?) : Schedule
}

object ScheduleCodec : ValueCodec<Schedule> {
    override fun encode(value: Schedule): Any? = when (value) {
        is Schedule.Repeating -> mapOf("repeat" to value.repeat.encodeWire(), "days" to value.days.encodeWeekdays(), "intervalDays" to value.intervalDays)
        is Schedule.Unknown -> value.raw
    }

    override fun decode(raw: Any?): Schedule {
        if (raw == null) return Schedule.Repeating()
        val doc = asDoc(raw)
        val repeat = wireValue<Repeat>(doc["repeat"]) ?: return Schedule.Unknown(raw)
        return Schedule.Repeating(repeat, doc.weekdays("days"), doc.int("intervalDays", 1))
    }
}

data class Plan(
    override val id: String,
    val name: String = "",
    val schedule: Schedule = Schedule.Repeating(),
    val active: Boolean = true,
    val note: String? = null,
    val createdAt: Instant? = null
) : Identified

object PlanCodec : DocCodec<Plan> {
    const val ACTIVE = "active"
    const val SCHEDULE = "schedule"

    override fun encode(value: Plan): Doc = mapOf(
        "name" to value.name,
        SCHEDULE to ScheduleCodec.encode(value.schedule),
        ACTIVE to value.active,
        "note" to value.note,
        "createdAt" to value.createdAt
    )

    override fun decode(id: String, map: Doc) = Plan(
        id = id,
        name = map.string("name"),
        schedule = map.nested(SCHEDULE, ScheduleCodec),
        active = map.bool(ACTIVE, true),
        note = map.stringOrNull("note"),
        createdAt = map.instant("createdAt")
    )
}

data class Item(
    override val id: String,
    val name: String = "",
    val dose: String = "",
    val favorite: Boolean = false,
    val note: String? = null
) : Identified

object ItemCodec : DocCodec<Item> {
    const val FAVORITE = "favorite"

    override fun encode(value: Item): Doc = mapOf("name" to value.name, "dose" to value.dose, FAVORITE to value.favorite, "note" to value.note)

    override fun decode(id: String, map: Doc) = Item(id, map.string("name"), map.string("dose"), map.bool(FAVORITE), map.stringOrNull("note"))
}

data class Tag(
    override val id: String,
    val name: String = "",
    override val sortOrder: Int = 0,
    val archived: Boolean = false
) : Identified,
    Sortable

object TagCodec : DocCodec<Tag> {
    override fun encode(value: Tag): Doc = mapOf("name" to value.name, "sortOrder" to value.sortOrder, "archived" to value.archived)

    override fun decode(id: String, map: Doc) = Tag(id, map.string("name"), map.int("sortOrder"), map.bool("archived"))
}

enum class EntryStatus(override val wire: String) : WireEnum {
    PLANNED("planned"),
    TAKEN("taken")
}

data class Entry(
    override val id: String,
    val date: LocalDate? = null,
    val name: String = "",
    val status: EntryStatus = EntryStatus.PLANNED,
    val note: String? = null
) : Identified

object EntryCodec : DatedCodec<Entry> {
    const val DATE = "date"
    const val NAME = "name"
    const val STATUS = "status"
    override val dateField = DATE

    override fun encode(value: Entry): Doc = mapOf(DATE to value.date.encodeDate(), NAME to value.name, STATUS to value.status.encodeWire(), "note" to value.note)

    override fun decode(id: String, map: Doc) = Entry(id, map.localDate(DATE), map.string(NAME), map.wire(STATUS, EntryStatus.PLANNED), map.stringOrNull("note"))
}

data class Group(override val id: String, val name: String = "") : Identified

object GroupCodec : DocCodec<Group> {
    override fun encode(value: Group): Doc = mapOf("name" to value.name)

    override fun decode(id: String, map: Doc) = Group(id, map.string("name"))
}

data class Member(override val id: String, val value: Int = 0) : Identified

object MemberCodec : DocCodec<Member> {
    override fun encode(value: Member): Doc = mapOf("value" to value.value)

    override fun decode(id: String, map: Doc) = Member(id, map.int("value"))
}
