package se.kodhast.db.testing

import kotlin.time.Instant
import se.kodhast.db.schema.DocCodec
import se.kodhast.db.schema.Identified
import se.kodhast.db.schema.instant
import se.kodhast.db.schema.string

/**
 * Testmodellen med `updatedAt` – så att `CollectionContract` bevisar regeln för fältet mot riktig Firestore.
 * Lagrad bland [Tag] (`tags`), med `createdAt` och `updatedAt` som `prepareForWrite` behandlar särskilt.
 * Ett dokument med namnet [StampedItemCodec.UNREADABLE] går inte att avkoda – så prövas att ett oläsbart
 * dokument inte fäller en villkorad skrivning.
 */
data class StampedItem(
    override val id: String,
    val name: String = "",
    val kind: String = "activity",
    val createdAt: Instant? = null,
    val updatedAt: Instant? = null
) : Identified

object StampedItemCodec : DocCodec<StampedItem> {
    const val NAME = "name"
    const val KIND = "kind"

    /** Namnet som gör dokumentet oläsbart (som data från en app som inte finns ännu). */
    const val UNREADABLE = "OLÄSBAR"

    override fun encode(value: StampedItem): Map<String, Any?> = mapOf(
        NAME to value.name,
        KIND to value.kind,
        "createdAt" to value.createdAt,
        "updatedAt" to value.updatedAt
    )

    override fun decode(id: String, map: Map<String, Any?>): StampedItem = if (map[NAME] == UNREADABLE) {
        error("Oläsbart testdokument")
    } else {
        StampedItem(
            id = id,
            name = map.string(NAME),
            kind = map.string(KIND, "activity"),
            createdAt = map.instant("createdAt"),
            updatedAt = map.instant("updatedAt")
        )
    }
}
