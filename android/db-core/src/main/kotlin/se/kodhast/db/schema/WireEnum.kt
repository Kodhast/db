package se.kodhast.db.schema

/**
 * Ett enumvärde som lagras med ett stabilt namn, [wire], oberoende av Kotlin-namnet – en omdöpt
 * konstant ändrar aldrig lagrad data. Ett okänt namn (från en nyare app) läses som modellens
 * default. Ett nytt värde kräver därför höjd `schemaVersion` och samma lista i `firestore.rules`
 * (skill firestore-data-layer).
 */
interface WireEnum {
    val wire: String
}
