import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The recogniser's library (Tinyasr.kt), built from the source this program carries (../vendor/tinyasr) wherever the
// program is built: for each of [abis] by the NDK that ANDROID_NDK_HOME names into the program's native libraries,
// and for this machine for the JVM's tests, which load it as a phone does. Cargo decides what is built again: each
// task runs it, and it does nothing where nothing changed.
val component = rootProject.file("..")
val abis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val libraries = layout.buildDirectory.dir("generated/tinyasr/jniLibs")
val cargoTarget = System.getenv("CARGO_TARGET_DIR")?.let(::File) ?: File(component, "target")
val androidLibraries by tasks.registering(Exec::class) {
    description = "The recogniser's library for the program's ABIs: libtinyasr.so"
    workingDir = component
    commandLine("bash", "scripts/build-android-lib.sh", libraries.get().asFile.absolutePath, *abis.toTypedArray())
}
val hostLibrary by tasks.registering(Exec::class) {
    description = "The recogniser's library for this machine, which the JVM's tests load"
    workingDir = component
    environment("CARGO_TARGET_DIR", cargoTarget.absolutePath)
    commandLine("cargo", "rustc", "--manifest-path", "vendor/tinyasr/Cargo.toml", "--locked", "--release", "--features", "c-api", "--crate-type", "cdylib")
}

/** A setting of a release's signing: the environment's, else `keystore.properties`'s beside this project. */
val keystore = Properties().apply { rootProject.file("keystore.properties").takeIf(File::exists)?.inputStream()?.use(::load) }
fun releaseSetting(environment: String, property: String): String? = System.getenv(environment) ?: keystore.getProperty(property)

android {
    namespace = "io.saltix.speech"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.saltix.speech"
        // The lowest Android the program runs on: 9, as the wallet it serves.
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        // A release's credentials never lie in the source: SALTIX_KEYSTORE, SALTIX_KEYSTORE_PASSWORD and
        // SALTIX_KEY_ALIAS, or else `keystore.properties` beside this project (storeFile, storePassword, keyAlias,
        // keyPassword). A debug build is signed with the SDK's own debug key.
        create("release") {
            val storePath = releaseSetting("SALTIX_KEYSTORE", "storeFile")
            if (storePath != null) {
                storeFile = file(storePath)
                storePassword = releaseSetting("SALTIX_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = releaseSetting("SALTIX_KEY_ALIAS", "keyAlias") ?: "saltix"
                keyPassword = releaseSetting("SALTIX_KEYSTORE_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Beside a release of it, as the wallet's debug build stands beside the wallet.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSetting("SALTIX_KEYSTORE", "storeFile") != null) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                logger.warn("no release keystore (SALTIX_KEYSTORE or keystore.properties): the release APK stays unsigned")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }

    // The ABIs the library is built for, and no other's code of a dependency (JNA carries eight).
    packaging {
        jniLibs { excludes += listOf("lib/x86/**", "lib/armeabi/**", "lib/mips/**", "lib/mips64/**") }
        resources { excludes += listOf("/META-INF/*.version", "/kotlin/**.kotlin_builtins", "/kotlin-tooling-metadata.json", "/DebugProbesKt.bin") }
    }
    // What an APK says of the libraries it was built with is for a store's scanner: this one goes to no store.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    sourceSets.getByName("main").jniLibs.srcDir(libraries)

    testOptions {
        // The binder's classes are stubs off a device: a test calls the service's objects as plain ones.
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            it.dependsOn(hostLibrary)
            it.systemProperty("jna.library.path", File(cargoTarget, "release").absolutePath)
            // The model files and recordings the tests of recognition itself read (README.md, *Tests*): where a run
            // names none, those tests are skipped and say so.
            (findProperty("speech.models") as String?)?.let { dir -> it.systemProperty("speech.models", dir) }
            (findProperty("speech.audio") as String?)?.let { dir -> it.systemProperty("speech.audio", dir) }
            it.testLogging {
                events("failed", "skipped")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                showStackTraces = true
            }
            // The tests' temporary directory is the build's own, emptied before each run: JNA unpacks its native
            // part there and leaves it, and a build's machine shares the system's among everything it runs.
            val tmp = layout.buildDirectory.dir("tmp/${it.name}/java").get().asFile
            it.systemProperty("java.io.tmpdir", tmp.absolutePath)
            it.doFirst { tmp.deleteRecursively(); tmp.mkdirs() }
        }
    }
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
    dependsOn(androidLibraries)
}

dependencies {
    implementation("net.java.dev.jna:jna:5.14.0@aar")

    testImplementation("junit:junit:4.13.2")
    testImplementation("net.java.dev.jna:jna:5.14.0")
    // The real org.json for the JVM's tests (android.jar's copy is a stub off a device).
    testImplementation("org.json:json:20240303")
}
