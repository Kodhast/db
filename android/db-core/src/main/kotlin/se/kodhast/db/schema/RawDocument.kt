package se.kodhast.db.schema

/**
 * Ett dokument som det ligger lagrat – full sökväg och data med `Instant` för tidsstämplar – utan codec: exporten tar med
 * allt, även fält som appen inte känner till, och importen skriver filens dokument som de är. Samma form som
 * `documents` i `tools/db`:s exportfil.
 */
data class RawDocument(val path: String, val data: Doc)
