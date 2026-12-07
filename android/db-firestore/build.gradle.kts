plugins {
    alias(libs.plugins.android.library)
}

// Den enda Firestore-koden: FirestoreCollection, instansen med databas-id, felmappning, synkläge, råa dokument.
// Kontraktstestet mot Firebase-emulatorn är ett instrumenttest (androidTest), som i apparna.
android {
    namespace = "se.kodhast.db.firestore"
}

dependencies {
    api(project(":db-core"))
    api(platform(libs.firebase.bom))
    api(libs.firebase.firestore)
    implementation(libs.kotlinx.coroutines.play.services)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)

    androidTestImplementation(project(":db-testing"))
    androidTestImplementation(platform(libs.firebase.bom))
    androidTestImplementation(libs.firebase.auth)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
