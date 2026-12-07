package se.kodhast.db.schema

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

class SchemaPolicyTest {

    private val policy = SchemaPolicy(currentVersion = 3, firstVersion = 2)

    @Test
    fun `versionOf läser talet, och saknat eller trasigt värde är det första formatet`() {
        assertEquals(3, policy.versionOf(3L))
        assertEquals(5, policy.versionOf(5))
        assertEquals(2, policy.versionOf(null))
        assertEquals(2, policy.versionOf("3"))
        assertEquals(2, policy.versionOf(0L))
        assertEquals(Int.MAX_VALUE, policy.versionOf(Long.MAX_VALUE))
    }

    @Test
    fun `bara en högre version än appens är nyare`() {
        assertFalse(policy.isNewerThanApp(3))
        assertTrue(policy.isNewerThanApp(4))
    }

    @Test
    fun `första versionen ligger i 1 till den aktuella`() {
        assertFailsWith<IllegalArgumentException> { SchemaPolicy(currentVersion = 1, firstVersion = 2) }
        assertFailsWith<IllegalArgumentException> { SchemaPolicy(currentVersion = 1, firstVersion = 0) }
    }

    @Test
    fun `utan migreringar lämnas dokumentet orört`() {
        val doc = mapOf("namn" to "a")
        assertEquals(doc, SchemaPolicy(currentVersion = 1).migrate(1, "tags", doc))
    }
}
