package se.kodhast.db.schema

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.Test

class DbPathsTest {

    private val paths = DbPaths()

    @Test
    fun `sökvägarna byggs under users`() {
        assertEquals("users/u1", paths.user("u1"))
        assertEquals("users/u1/funds", paths.collection("u1", "funds"))
        assertEquals("users/u1/funds/f1", paths.document("u1", "funds", "f1"))
        assertEquals("users/u1/episodes/e1/checkins", paths.subcollection("u1", "episodes", "e1", "checkins"))
    }

    @Test
    fun `en egen rot`() {
        assertEquals("households/h1/items", DbPaths("households").collection("h1", "items"))
    }

    @Test
    fun `roten är ett samlingsnamn`() {
        assertFailsWith<IllegalArgumentException> { DbPaths("") }
        assertFailsWith<IllegalArgumentException> { DbPaths("a/b") }
    }

    @Test
    fun `collectionOf ger samlingen ur en dokumentsökväg`() {
        assertEquals("funds", DbPaths.collectionOf("users/u1/funds/f1"))
        assertEquals("users", DbPaths.collectionOf("users/u1"))
    }
}
