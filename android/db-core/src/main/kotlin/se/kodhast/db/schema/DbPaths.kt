package se.kodhast.db.schema

/**
 * Sökvägarna i en apps databas: allt ligger under ett dokument per användare, `<root>/{uid}`. Appen
 * namnger sina samlingar; biblioteket bygger sökvägarna, så att samma regel gäller i Android, webben
 * och `tools/db` (som läser samma rot ur `db.config.json`).
 */
class DbPaths(val root: String = USERS) {
    init {
        require(root.isNotBlank() && '/' !in root) { "roten ska vara ett samlingsnamn utan /" }
    }

    /** Användardokumentet, `users/{uid}`. */
    fun user(uid: String): String = "$root/$uid"

    /** En samling direkt under användaren, t.ex. `users/{uid}/funds`. */
    fun collection(uid: String, name: String): String = "${user(uid)}/$name"

    /** Ett dokument i en samling direkt under användaren. */
    fun document(uid: String, collection: String, id: String): String = "${collection(uid, collection)}/$id"

    /** En undersamling under ett dokument, t.ex. `users/{uid}/episodes/{eid}/checkins`. */
    fun subcollection(uid: String, parent: String, parentId: String, name: String): String = "${document(uid, parent, parentId)}/$name"

    companion object {
        const val USERS = "users"

        /** Samlingens namn ur en dokumentsökväg (näst sista ledet); `users/{uid}` → `users`. */
        fun collectionOf(path: String): String = path.split('/').let { it[it.size - 2] }
    }
}
