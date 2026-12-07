package se.kodhast.db.data

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.Test

/** Samma fall som `web/test/limit.test.ts`. */
class ListLimitTest {
    @Test
    fun standardgransen_ar_den_rules_godtar() {
        assertEquals(10_000, ListLimit().max)
        assertEquals(ListLimit.MAX, ListLimit().max)
    }

    @Test
    fun under_gransen_ingen_varning() {
        val limit = ListLimit(max = 3)
        limit.record("funds", 0)
        limit.record("funds", 2)
        assertNull(limit.reached.value)
    }

    @Test
    fun ett_svar_som_nar_gransen_varnar_med_samling_och_antal() {
        val limit = ListLimit(max = 3)
        limit.record("funds", 3)
        assertEquals(ListLimit.Reached("funds", 3, 3), limit.reached.value)
    }

    @Test
    fun varningen_star_kvar_nar_ett_senare_svar_ar_mindre() {
        val limit = ListLimit(max = 3)
        limit.record("funds", 3)
        limit.record("funds", 1)
        assertEquals(ListLimit.Reached("funds", 3, 3), limit.reached.value)
    }

    @Test
    fun gransen_maste_ligga_inom_det_rules_godtar() {
        assertFailsWith<IllegalArgumentException> { ListLimit(max = 0) }
        assertFailsWith<IllegalArgumentException> { ListLimit(max = ListLimit.MAX + 1) }
        assertFailsWith<IllegalArgumentException> { ListLimit().record("funds", -1) }
    }
}
