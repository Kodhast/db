package se.kodhast.db.testing

import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import se.kodhast.db.data.DayMarks
import se.kodhast.db.data.HistoryCoverage

/** [DayMarks] i minnet; [fails] låter lagringen fallera (som en trasig DataStore-fil). */
class MemoryDayMarks : DayMarks {
    val marks = mutableMapOf<String, LocalDate>()

    /** Lagringen går inte att läsa eller skriva. */
    var fails = false

    override suspend fun get(key: String): LocalDate? {
        check()
        return marks[key]
    }

    override suspend fun set(key: String, day: LocalDate) {
        check()
        marks[key] = day
    }

    override suspend fun remove(key: String) {
        check()
        marks.remove(key)
    }

    override suspend fun removeStartingWith(prefix: String) {
        check()
        marks.keys.removeAll { it.startsWith(prefix) }
    }

    private fun check() {
        if (fails) throw java.io.IOException("anteckningarna gick inte att nå")
    }
}

/** En täckning för tester: UTC, och hämtningen i ett eget scope som aldrig avbryts. */
fun testCoverage(marks: DayMarks = MemoryDayMarks(), clock: Clock = FixedClock()): HistoryCoverage = HistoryCoverage(marks, clock, { TimeZone.UTC }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
