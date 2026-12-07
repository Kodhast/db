plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Fejkar och kontraktstestet: apparna lägger till artefakten som testImplementation och testar sina repositories mot
// FakeCollections. CollectionContract körs här mot fejken och i db-firestore mot emulatorn.
dependencies {
    api(project(":db-core"))
    api(libs.junit)
    api(libs.kotlin.test)
    api(libs.kotlinx.coroutines.test)
}
