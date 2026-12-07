package se.kodhast.db.schema

import kotlin.time.Instant

/**
 * Gränserna och fältkontrollerna i en apps `firestore.rules` på **ett** ställe i Kotlin: textgränser, heltalsintervall,
 * listtak, enumlistor och datum-/klockslagsmönster, per samling och fält precis som rules `valid…`-funktioner. Appen
 * bygger sin tabell ([fields]) med [Check] och [Shape]; motorn ([validate]) är densamma i alla appar. Ett test i appen
 * läser rules och kräver att tabellen är densamma.
 *
 * [validate] kontrollerar ett kodat dokument som rules skulle göra vid `create` (alla fält skrivs): saknat fält eller
 * `null` är tillåtet, okända fält får finnas. Importen kör den på varje dokument och stoppar med en rapport, så att ingen
 * import lämnar data som appen sedan inte kan spara om. Felen nämner fält och värdets längd eller tal, aldrig
 * textinnehållet (persondata).
 */
class DocumentRules(
    /** Fältkontrollerna per samlingsnamn. */
    val fields: Map<String, Map<String, Check>>,
    /** Fält som rules kräver även på toppnivå (läses utan `none`), per samling – t.ex. användardokumentets version. */
    val required: Map<String, Set<String>> = emptyMap(),
    /** Högst så många fält på toppnivå i ett dokument (`maxFields()`). */
    val maxFields: Int = 40,
    val limits: TextLimits = TextLimits()
) {
    /** Längsta text som sparas – samma tak i rules (`maxShort`/`maxLong`) och i appens textfält. */
    data class TextLimits(val short: Int = 200, val long: Int = 5000)

    /** En kontroll av ett fälts värde; `null` (saknat) godtas av alla utom där [Shape.required] säger annat. */
    sealed interface Check {
        /** Heltal (Firestore `int`). */
        data object IntField : Check

        /** Tal, heltal eller decimaltal (Firestore `number`). */
        data object NumberField : Check

        data object BoolField : Check

        /** Tidsstämpel ([Instant] i Kotlin, `timestamp` i Firestore). */
        data object TimestampField : Check

        /** Text utan längdgräns (element i listor, som rules bara typkontrollerar). */
        data object AnyText : Check

        /** Text upp till [TextLimits.short] (`nullOrShort`). */
        data object ShortText : Check

        /** Text upp till [TextLimits.long] (`nullOrLong`). */
        data object LongText : Check

        data object DateText : Check

        data object ClockText : Check

        /** Heltal inom [range] (`nullOrRange`), när [step] > 1 dessutom delbart med [step] (`v % step == 0`). */
        data class Range(val range: IntRange, val step: Int = 1) : Check

        /** Heltal från [min] (`nullOrMin`). */
        data class Min(val min: Long) : Check {
            constructor(min: Int) : this(min.toLong())
        }

        /** Ett av de lagrade enum-namnen (`nullOrIn`). */
        data class OneOf(val values: List<String>) : Check

        /** Lista av heltal i [range], högst [max] (`isEnumList` över tal). */
        data class IntList(val range: IntRange, val max: Int) : Check

        /** Lista av enum-namn, högst [max] (`isEnumList`). */
        data class EnumList(val values: List<String>, val max: Int) : Check

        /** Lista av texter som var och en matchar [pattern] (ett regex), högst [max]. */
        data class PatternList(val pattern: String, val max: Int) : Check

        /** Objekt med högst [max] nycklar som var och en matchar [pattern], varje värde enligt [value]. */
        data class TokenMap(val pattern: String, val max: Int, val value: Check) : Check

        /** Nästlat objekt (`isTheme`, `isSchedule` …). */
        data class Nested(val shape: Shape) : Check

        /** Ett objekt med bara nycklarna i [keys] (`keys().hasOnly`), var och en ett heltal när den finns – t.ex. en markörs `counts`. */
        data class IntMap(val keys: List<String>) : Check

        /** Lista av nästlade objekt, högst [max] eller exakt [exact] element. */
        data class ListOf(val shape: Shape, val max: Int = Int.MAX_VALUE, val exact: Int? = null) : Check
    }

    /**
     * Ett nästlat objekts fält; [required] måste finnas med rätt typ (rules läser dem utan `none`), [nullable] måste
     * finnas som nyckel men får vara `null` (rules läser dem utan `get`). [closed] = inga andra nycklar får finnas
     * (`keys().hasOnly`) – t.ex. en markör som bara appen skriver.
     */
    data class Shape(
        val fields: Map<String, Check>,
        val required: Set<String> = emptySet(),
        val closed: Boolean = false,
        val nullable: Set<String> = emptySet()
    )

    /** Ett brott mot rules: fältvägen (`symptoms[3].score`) och skälet – aldrig textinnehållet. */
    data class Violation(val field: String, val reason: String)

    /** **Alla** brott i [doc] mot [collection]s regler (även i nästlade objekt och varje listelement), i fältordning; tom lista = rules godtar dokumentet vid `create`. */
    fun validate(collection: String, doc: Doc): List<Violation> {
        val shape = requireNotNull(fields[collection]) { "okänd samling $collection" }
        val violations = mutableListOf<Violation>()
        if (doc.size > maxFields) violations += Violation("", "för många fält: ${doc.size} (högst $maxFields)")
        violations += check(Shape(shape, required[collection].orEmpty()), doc, prefix = "")
        return violations
    }

    private fun check(shape: Shape, doc: Doc, prefix: String): List<Violation> = shape.fields.flatMap { (key, check) ->
        val value = doc[key]
        when {
            value != null -> check(check, value, "$prefix$key")
            key in shape.required -> listOf(Violation("$prefix$key", "saknas"))
            key in shape.nullable && !doc.containsKey(key) -> listOf(Violation("$prefix$key", "saknas"))
            else -> emptyList()
        }
    } + if (shape.closed) (doc.keys - shape.fields.keys).map { Violation("$prefix$it", "okänt fält") } else emptyList()

    /** Alla brott i [value] (aldrig `null`) mot [check]; nästlade fel får sin egen fältväg (`symptoms[3].score`). */
    private fun check(check: Check, value: Any, path: String): List<Violation> {
        val reason: String? = when (check) {
            Check.IntField -> whole(value)

            Check.NumberField -> if (value is Int || value is Long || (value is Double && value.isFinite())) null else type(value, "tal")

            Check.BoolField -> if (value is Boolean) null else type(value, "sant/falskt")

            Check.TimestampField -> if (value is Instant) null else type(value, "tidsstämpel")

            Check.AnyText -> if (value is String) null else type(value, "text")

            Check.ShortText -> text(value, limits.short)

            Check.LongText -> text(value, limits.long)

            Check.DateText -> if (value is String) (if (parseDate(value) == null) "ogiltigt datum" else null) else type(value, "datum")

            Check.ClockText -> if (value is String) (if (parseClock(value) == null) "ogiltigt klockslag" else null) else type(value, "klockslag")

            is Check.Range -> whole(value) ?: (value as Number).toLong().let {
                when {
                    it !in check.range.first.toLong()..check.range.last.toLong() -> "utanför intervallet ${check.range}: $it"
                    it % check.step != 0L -> "inte i steg om ${check.step}: $it"
                    else -> null
                }
            }

            is Check.Min -> whole(value) ?: (value as Number).toLong().let { if (it >= check.min) null else "under ${check.min}: $it" }

            is Check.OneOf -> if (value is String) (if (value in check.values) null else "okänt värde (${value.length} tecken)") else type(value, "enum")

            is Check.IntList -> list(value, check.max) ?: return elements(value, path) { i, v -> check(Check.Range(check.range), v, "$path[$i]") }

            is Check.EnumList -> list(value, check.max) ?: return elements(value, path) { i, v -> check(Check.OneOf(check.values), v, "$path[$i]") }

            is Check.PatternList -> list(value, check.max) ?: return elements(value, path) { i, v -> listOfNotNull(token(v, check.pattern)?.let { Violation("$path[$i]", it) }) }

            is Check.Nested -> if (value is Map<*, *>) return check(check.shape, asDoc(value), "$path.") else type(value, "objekt")

            is Check.TokenMap -> when {
                value !is Map<*, *> -> type(value, "objekt")

                value.size > check.max -> "för många nycklar: ${value.size} (högst ${check.max})"

                else -> return asDoc(value).entries.withIndex().flatMap { (i, entry) ->
                    // Nyckeln nämns inte (den kan vara okänd text); platsen i kartan räcker.
                    val key = token(entry.key, check.pattern)?.let { listOf(Violation("$path{$i}", "nyckel: $it")) }.orEmpty()
                    key + (entry.value?.let { check(check.value, it, "$path{$i}") } ?: listOf(Violation("$path{$i}", "saknas")))
                }
            }

            is Check.IntMap -> if (value is Map<*, *>) return check(Shape(check.keys.associateWith { Check.IntField }, closed = true), asDoc(value), "$path.") else type(value, "objekt")

            is Check.ListOf -> list(value, check.max, check.exact) ?: return elements(value, path) { i, element ->
                if (element is Map<*, *>) check(check.shape, asDoc(element), "$path[$i].") else listOf(Violation("$path[$i]", type(element, "objekt")))
            }
        }
        return listOfNotNull(reason?.let { Violation(path, it) })
    }

    /** Brotten i varje element; ett `null`-element saknas (rules läser elementen utan `none`). */
    private fun elements(list: Any, path: String, check: (Int, Any) -> List<Violation>): List<Violation> = (list as List<*>).withIndex().flatMap { (i, element) -> if (element == null) listOf(Violation("$path[$i]", "saknas")) else check(i, element) }

    private fun whole(value: Any): String? = if (value is Int || value is Long) null else type(value, "heltal")

    /** Ett token som ska matcha [pattern]; felet nämner längden, aldrig texten. */
    private fun token(value: Any, pattern: String): String? = when {
        value !is String -> type(value, "text")
        !Regex(pattern).matches(value) -> "ogiltigt token (${value.length} tecken)"
        else -> null
    }

    private fun text(value: Any, limit: Int): String? = when {
        value !is String -> type(value, "text")
        value.length > limit -> "för lång text: ${value.length} tecken (högst $limit)"
        else -> null
    }

    private fun list(value: Any, max: Int, exact: Int? = null): String? = when {
        value !is List<*> -> type(value, "lista")
        exact != null && value.size != exact -> "fel antal element: ${value.size} (ska vara $exact)"
        value.size > max -> "för många element: ${value.size} (högst $max)"
        else -> null
    }

    private fun type(value: Any?, expected: String) = "fel typ: ${value?.let { it::class.simpleName } ?: "null"} (väntat $expected)"

    companion object {
        /** De lagrade namnen för enumvärdena [values] – för [Check.OneOf] och [Check.EnumList]. */
        fun wires(values: List<WireEnum>): List<String> = values.map { it.wire }

        /**
         * Om [id] går att använda som Firestore-dokument-id: inte tomt, inte `.`/`..`, inte reserverat `__…__`, inget `/`
         * och högst 1 500 byte – samma kontroll som `hasValidIds` i `tools/db` gör före en import.
         */
        fun isValidId(id: String): Boolean = id.isNotEmpty() && id != "." && id != ".." && !RESERVED_ID.matches(id) && '/' !in id && id.toByteArray(Charsets.UTF_8).size <= MAX_ID_BYTES

        private val RESERVED_ID = Regex("^__.*__$")
        private const val MAX_ID_BYTES = 1500
    }
}
