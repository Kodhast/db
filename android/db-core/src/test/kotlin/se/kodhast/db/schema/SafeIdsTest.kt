package se.kodhast.db.schema

import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Test

class SafeIdsTest {

    @Test
    fun `nya id ligger i 1 till MAX_SAFE`() {
        val random = Random(7)
        repeat(1_000) { assertTrue(SafeIds.isSafe(SafeIds.newLongId(random = random))) }
        assertEquals(9_007_199_254_740_991L, SafeIds.MAX_SAFE)
    }

    @Test
    fun `ett upptaget id hoppas över`() {
        val first = SafeIds.newLongId(random = Random(1))
        val next = SafeIds.newLongId(taken = { it == first }, random = Random(1))
        assertNotEquals(first, next)
    }

    @Test
    fun `ger upp när inget id är ledigt`() {
        assertFailsWith<IllegalStateException> { SafeIds.newLongId(taken = { true }, attempts = 3) }
    }

    @Test
    fun `isSafe utesluter noll, negativa och för stora`() {
        assertFalse(SafeIds.isSafe(0))
        assertFalse(SafeIds.isSafe(-1))
        assertFalse(SafeIds.isSafe(SafeIds.MAX_SAFE + 1))
        assertTrue(SafeIds.isSafe(SafeIds.MAX_SAFE))
    }
}
