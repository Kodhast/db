package se.kodhast.db.schema

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import org.junit.Test
import se.kodhast.db.schema.DocumentRules.Check
import se.kodhast.db.schema.DocumentRules.Shape
import se.kodhast.db.schema.DocumentRules.Violation

class DocumentRulesTest {

    private enum class Kind(override val wire: String) : WireEnum { BUY("buy"), SELL("sell") }

    private val rules = DocumentRules(
        fields = mapOf(
            "transactions" to mapOf(
                "kind" to Check.OneOf(DocumentRules.wires(Kind.entries)),
                "units" to Check.NumberField,
                "count" to Check.Min(0),
                "percent" to Check.Range(0..100, step = 5),
                "note" to Check.ShortText,
                "date" to Check.DateText,
                "at" to Check.TimestampField,
                "tags" to Check.EnumList(DocumentRules.wires(Kind.entries), max = 2),
                "fee" to Check.Nested(Shape(mapOf("amount" to Check.NumberField), required = setOf("amount"), closed = true)),
                "lots" to Check.ListOf(Shape(mapOf("units" to Check.IntField)), max = 2)
            )
        ),
        required = mapOf("transactions" to setOf("kind")),
        maxFields = 12,
        limits = DocumentRules.TextLimits(short = 5)
    )

    private val valid: Doc = mapOf(
        "kind" to "buy",
        "units" to 1.5,
        "count" to 0L,
        "percent" to 25L,
        "note" to "hej",
        "date" to "2026-12-07",
        "at" to Instant.parse("2026-12-07T10:00:00Z"),
        "tags" to listOf("sell"),
        "fee" to mapOf("amount" to 2L),
        "lots" to listOf(mapOf("units" to 3L)),
        "okänt" to "får finnas"
    )

    @Test
    fun `ett giltigt dokument har inga brott`() {
        assertEquals(emptyList(), rules.validate("transactions", valid))
    }

    @Test
    fun `alla brott rapporteras med fältväg, utan textinnehåll`() {
        val doc = valid + mapOf(
            "kind" to "hemlig",
            "units" to Double.NaN,
            "count" to -1L,
            "percent" to 26L,
            "note" to "för lång",
            "date" to "2026-13-01",
            "tags" to listOf("buy", null, "x"),
            "fee" to mapOf("extra" to 1L),
            "lots" to listOf(mapOf("units" to 1.5))
        )
        val violations = rules.validate("transactions", doc)
        assertEquals(
            listOf(
                Violation("kind", "okänt värde (6 tecken)"),
                Violation("units", "fel typ: Double (väntat tal)"),
                Violation("count", "under 0: -1"),
                Violation("percent", "inte i steg om 5: 26"),
                Violation("note", "för lång text: 8 tecken (högst 5)"),
                Violation("date", "ogiltigt datum"),
                Violation("tags", "för många element: 3 (högst 2)"),
                Violation("fee.amount", "saknas"),
                Violation("fee.extra", "okänt fält"),
                Violation("lots[0].units", "fel typ: Double (väntat heltal)")
            ),
            violations
        )
        assertTrue(violations.none { "hemlig" in it.reason })
    }

    @Test
    fun `ett krävt toppfält får inte saknas, och för många fält fångas`() {
        assertEquals(listOf(Violation("kind", "saknas")), rules.validate("transactions", valid - "kind"))
        val many = valid + (1..5).associate { "x$it" to it }
        assertEquals(Violation("", "för många fält: 16 (högst 12)"), rules.validate("transactions", many).first())
    }

    @Test
    fun `giltiga dokument-id`() {
        assertTrue(DocumentRules.isValidId("abc-123"))
        listOf("", ".", "..", "__id__", "a/b", "x".repeat(1501)).forEach { assertFalse(DocumentRules.isValidId(it), it) }
    }
}
