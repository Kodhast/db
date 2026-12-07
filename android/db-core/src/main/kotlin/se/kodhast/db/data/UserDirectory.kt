package se.kodhast.db.data

import se.kodhast.db.schema.Doc

/** Användardokumentet `users/{uid}` – skapas en gång, vid första inloggningen. */
interface UserDirectory {
    /**
     * Skapar användardokumentet med [initial] om det saknas – bevisligen, prövat mot servern i en transaktion, så att ett
     * befintligt dokument aldrig skrivs över. Ger det lagrade dokumentet (eller [initial] när det skapades). Kräver nät:
     * offline [DataError.Offline].
     */
    suspend fun createIfMissing(uid: String, initial: Doc): Result<Doc>
}
