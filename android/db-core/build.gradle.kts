plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Ren Kotlin/JVM: codecs, fälthjälpare, rules-motorn, samlingskontraktet, spärren. Inget Firebase – apparnas :core kan
// bero på den, och den testas i sekunder.
dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.datetime)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
