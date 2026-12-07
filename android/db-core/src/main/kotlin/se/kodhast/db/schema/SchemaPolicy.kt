package se.kodhast.db.schema

/** Ett migreringssteg: lyfter [doc] i samlingen [collection] från formatet [from] till nästa. */
typealias Migrate = (from: Int, collection: String, doc: Doc) -> Doc

/**
 * Appens dataformat (`users/{uid}.schemaVersion`). Höjs vid betydelseändring: omdöpt fält, ändrad enhet
 * eller struktur, eller ett nytt enumvärde som en äldre app inte kan tolka. Ett nytt valfritt fält med
 * default höjer den inte. Varje app har en egen ([currentVersion], [migrate]); biblioteket har ingen.
 *
 * - Äldre data lyfts av [migrate] innan den avkodas.
 * - Nyare data än appen förstår läses som den är, men appen skriver ingenting ([isNewerThanApp],
 *   `UserScope.writeBlocker`), så att en gammal app aldrig skriver över nyare data.
 */
class SchemaPolicy(
    val currentVersion: Int,
    /** Version för ett användardokument utan `schemaVersion` – det första formatet, aldrig "senaste". */
    val firstVersion: Int = 1,
    /** Lyfter ett dokument från en äldre version; standard är inga migreringar (bara en version finns). */
    val migrate: Migrate = { _, _, doc -> doc }
) {
    init {
        require(firstVersion in 1..currentVersion) { "firstVersion ska ligga i 1..$currentVersion" }
    }

    /** Nyare data än appen förstår: läs, men skriv ingenting och be om uppdatering. */
    fun isNewerThanApp(version: Int): Boolean = version > currentVersion

    /**
     * Versionen ur användardokumentets råa `schemaVersion`. Saknas den, eller är den under
     * [firstVersion] (ett trasigt värde som 0), gäller det första formatet.
     */
    fun versionOf(raw: Any?): Int = (raw as? Number)?.toIntClamped()?.coerceAtLeast(firstVersion) ?: firstVersion

    companion object {
        /** Fältet på användardokumentet. */
        const val FIELD = "schemaVersion"
    }
}
