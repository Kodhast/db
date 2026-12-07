package se.kodhast.db.data

import se.kodhast.db.schema.RawDocument

/**
 * Skriver råa dokument ([RawDocument], sökväg + data med `Instant` för tidsstämplar) som de är – importen och
 * flytten skriver filens dokument, aldrig via codecarna. Firestore-koden för det är `FirestoreRawWriter` i db-firestore.
 */
interface RawDocumentWriter {
    /**
     * Skriver [documents] atomärt i **en** batch (högst [MAX_BATCH] skrivningar) med
     * merge på samma dokument-id:n, så att en omkörning ger samma dokument utan dubbletter, och
     * väntar in serverns kvitto. Nekar rules ett dokument skrivs inget i batchen (`PermissionDenied`);
     * utan nät `DataError.Offline`; slut på kvot `DataError.QuotaExceeded`.
     */
    suspend fun writeBatch(documents: List<RawDocument>): Result<Unit>

    /**
     * Raderar [paths] atomärt i **en** batch (högst [MAX_BATCH]) och väntar in serverns kvitto.
     * Ett dokument som redan saknas är inget fel.
     */
    suspend fun deleteBatch(paths: List<String>): Result<Unit>

    companion object {
        /** Firestores gräns för antal skrivningar i en batch. */
        const val MAX_BATCH = 500
    }
}
