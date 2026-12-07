import com.android.build.api.dsl.LibraryExtension
import java.time.Duration
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    base
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.spotless)
}

// Kodstil (ktlint) som i apparna – bara lokalt, inte i CI: ./gradlew spotlessApply före push.
val ktlintRules = mapOf(
    "ktlint_code_style" to "android_studio",
    "max_line_length" to "off"
)
spotless {
    kotlin {
        target("db-*/src/**/*.kt")
        ktlint(libs.versions.ktlint.get()).editorConfigOverride(ktlintRules)
    }
    kotlinGradle {
        target("*.gradle.kts", "db-*/*.gradle.kts")
        ktlint(libs.versions.ktlint.get()).editorConfigOverride(ktlintRules)
    }
}

// Gemensam byggkonfiguration för alla moduler – enda stället. Modulfilerna har bara det som är unikt.
val javaVersion = JavaVersion.VERSION_17
val githubPackages = "https://maven.pkg.github.com/Kodhast/db"

subprojects {
    group = rootProject.property("group").toString()
    version = rootProject.property("version").toString()

    tasks.withType<KotlinJvmCompile>().configureEach {
        compilerOptions.jvmTarget.set(JvmTarget.fromTarget(javaVersion.toString()))
    }

    // Publicering: GitHub Packages, se.kodhast.db:<modulnamn>:<version ur gradle.properties>.
    // Inloggningen kommer från miljön (CI: GITHUB_ACTOR/GITHUB_TOKEN, lokalt GPR_USER/GPR_TOKEN) – aldrig från repot.
    fun publish(component: String) = afterEvaluate {
        extensions.configure<PublishingExtension> {
            publications {
                create<MavenPublication>("release") {
                    from(components[component])
                    artifactId = project.name
                    pom {
                        name.set(project.name)
                        description.set("Gemensamt databasbibliotek för Kodhästs appar (Firestore)")
                        url.set("https://github.com/Kodhast/db")
                    }
                }
            }
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri(githubPackages)
                    credentials {
                        username = providers.environmentVariable("GITHUB_ACTOR").orElse(providers.environmentVariable("GPR_USER")).orNull
                        password = providers.environmentVariable("GITHUB_TOKEN").orElse(providers.environmentVariable("GPR_TOKEN")).orNull
                    }
                }
            }
        }
    }

    apply(plugin = "maven-publish")

    plugins.withId("org.jetbrains.kotlin.jvm") {
        publish("java")
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = javaVersion
            targetCompatibility = javaVersion
            withSourcesJar()
        }
    }

    plugins.withId("com.android.library") {
        extensions.configure<LibraryExtension> {
            compileSdk {
                version = release(37) { minorApiLevel = 1 }
            }
            defaultConfig {
                minSdk = 30
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }
            compileOptions {
                sourceCompatibility = javaVersion
                targetCompatibility = javaVersion
            }
            publishing {
                singleVariant("release") { withSourcesJar() }
            }
        }
        publish("release")
    }

    tasks.withType<Test>().configureEach {
        // Ett test som hänger får inte äta upp CI-budgeten: tasken avbryts efter 4 min.
        timeout.set(Duration.ofMinutes(4))
        testLogging {
            events("skipped", "failed")
            exceptionFormat = TestExceptionFormat.FULL
        }
    }
}

// Copy-paste-detektor: PMD CPD för Kotlin via PMD:s CLI, samma tröskel som apparna (80 tokens).
val cpdMinimumTokens = 80
val cpdClasspath = configurations.create("cpdClasspath")
dependencies {
    add(cpdClasspath.name, libs.pmd.cli)
    add(cpdClasspath.name, libs.pmd.kotlin)
}
val cpdSources = fileTree(rootDir) {
    include("db-*/src/**/*.kt")
    exclude("**/build/**")
}

val cpdCheck = tasks.register<JavaExec>("cpdCheck") {
    group = "verification"
    description = "Hittar kopierad Kotlin-kod (PMD CPD, minst $cpdMinimumTokens tokens)."
    val fileList = layout.buildDirectory.file("cpd/files.txt")
    val report = layout.buildDirectory.file("reports/cpd/cpd.txt")
    val root = rootDir
    val tokens = cpdMinimumTokens
    val sources: FileCollection = cpdSources
    val result = executionResult
    workingDir = root
    classpath = cpdClasspath
    mainClass.set("net.sourceforge.pmd.cli.PmdCli")
    inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(report)
    outputs.cacheIf { true }
    isIgnoreExitValue = true
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "cpd", "--language", "kotlin", "--minimum-tokens", "$tokens",
                "--file-list", fileList.get().asFile.path,
                "--format", "text", "--report-file", report.get().asFile.path
            )
        }
    )
    doFirst {
        fileList.get().asFile.apply {
            parentFile.mkdirs()
            writeText(sources.files.map { it.relativeTo(root).path }.sorted().joinToString("\n"))
        }
        report.get().asFile.parentFile.mkdirs()
    }
    doLast {
        // PMD: 0 = inga dubbletter, 4 = dubbletter hittade, annat = verktygsfel.
        val exit = result.get().exitValue
        if (exit != 0 && exit != 4) throw GradleException("cpdCheck: PMD avslutades med kod $exit (se loggen ovan).")
        if (exit == 4) {
            val text = report.get().asFile.takeIf { it.exists() }?.readText().orEmpty()
            throw GradleException("cpdCheck: kopierad kod hittad. Bryt ut till en delad byggsten i stället för att höja tröskeln.\n$text")
        }
    }
}

tasks.named("check") { dependsOn(cpdCheck) }
