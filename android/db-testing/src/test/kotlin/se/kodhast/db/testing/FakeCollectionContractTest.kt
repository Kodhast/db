package se.kodhast.db.testing

import se.kodhast.db.data.CallBrake
import se.kodhast.db.data.ListLimit
import se.kodhast.db.schema.Doc
import se.kodhast.db.schema.DocCodec
import se.kodhast.db.schema.Identified

/** [CollectionContract] mot [FakeCollection] – körs i JVM i varje PR. */
class FakeCollectionContractTest : CollectionContract() {
    override fun createEnvironment(): Environment = object : Environment {
        private val scope = TestUserScope()
        private val clock = FixedClock()
        private val factory = FakeCollections(scope = scope, clock = clock)

        override val uid = scope.uid.value!!
        override val now = clock.instant

        override fun <T : Identified> collection(codec: DocCodec<T>, name: String, path: (uid: String?) -> String, brake: CallBrake?, listLimit: ListLimit?) = factory.collection(codec, name, path).also {
            if (brake != null) factory.store.brake = brake
            if (listLimit != null) factory.store.listLimit = listLimit
        }

        override suspend fun writeRaw(path: String, id: String, doc: Doc) = factory.store.set(path, id, doc, merge = false)

        override suspend fun readRaw(path: String, id: String) = factory.store.read(path, id)

        override fun makeUserNewerThanApp() = scope.setVersion(TEST_SCHEMA.currentVersion + 1)

        override fun signOut() {
            scope.uid.value = null
        }

        override fun signInAgain() {
            scope.uid.value = uid
        }
    }
}
