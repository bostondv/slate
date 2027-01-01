import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Load optional parent and local .env for builds (local overrides parent; never committed to git)
val dotEnv = Properties().apply {
    listOf(rootProject.file("../.env"), rootProject.file(".env")).forEach { envFile ->
        if (envFile.exists()) {
            envFile.readLines().forEach { raw ->
                val line = raw.trim()
                if (line.isNotEmpty() && !line.startsWith("#") && line.contains("=")) {
                    val idx = line.indexOf("=")
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim().trim('"', '\'')
                    setProperty(k, v)
                }
            }
        }
    }
}

// Load optional local.properties for SDK paths and build-time secrets (never committed to git)
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

fun quoteBuildConfig(raw: String): String =
    "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

fun googleOAuthProp(propKey: String, envKey: String): String =
    quoteBuildConfig(
        localProperties.getProperty(propKey)
            ?: providers.gradleProperty(propKey).orNull
            ?: dotEnv.getProperty(envKey)
            ?: System.getenv(envKey)
            ?: "",
    )

fun envQuoted(key: String, default: String = ""): String =
    quoteBuildConfig(dotEnv.getProperty(key) ?: System.getenv(key) ?: default)

// Store the APK is built for: "direct" (default) or "play" (no prices or purchase links)
val store = providers.gradleProperty("slate.store").orNull ?: "direct"
require(store == "direct" || store == "play") { "slate.store must be direct or play, not $store" }
// Saving streams (recording and downloads): on for both stores; -Pslate.saving=off leaves it out
val saving = providers.gradleProperty("slate.saving").orNull ?: "on"
require(saving == "on" || saving == "off") { "slate.saving must be on or off, not $saving" }
// Where title details come from: "tvdb" is TheTVDB, "tmdb" is TMDB, "none" ships no catalogue, key or address
val catalogue = providers.gradleProperty("slate.catalogue").orNull ?: "tvdb"
require(catalogue in listOf("tvdb", "tmdb", "none")) { "slate.catalogue must be tvdb, tmdb or none, not $catalogue" }
val seedNames = mapOf("tmdb" to listOf("catalog_seed.json"), "tvdb" to listOf("catalog_seed_tvdb.json", "ratings_seed.json", "extras_seed.json", "episodes_seed.json"))
val ownSeedNames = seedNames[catalogue].orEmpty()

// The newest "## vMAJOR.MINOR.PATCH" or "-beta.N" heading in CHANGELOG.md is the app's version, so tags, notes and builds agree.
val releaseMatch: MatchResult = providers.fileContents(rootProject.layout.projectDirectory.file("CHANGELOG.md")).asText.get()
    .let { Regex("""^## v((\d+\.\d+\.\d+)(?:-beta\.(\d+))?)(?=\s|$)""", RegexOption.MULTILINE).find(it) ?: error("CHANGELOG.md has no version heading") }
val releaseVersion: List<Int> = releaseMatch.groupValues[2].split(".").map(String::toInt)
val releaseBeta: Int? = releaseMatch.groupValues[3].toIntOrNull()
require(releaseVersion[0] in 1..99 && releaseVersion[1] < 100 && releaseVersion[2] < 1000 && (releaseBeta ?: 1) in 1..98) { "Version ${releaseMatch.groupValues[1]} is out of range" }

// Release signing lives outside git: SLATE_SIGNING_DIR, or .slate-signing beside the repo.
val signingDir = file(System.getenv("SLATE_SIGNING_DIR") ?: rootProject.file("../.slate-signing"))
val releaseSigning = Properties().apply {
    signingDir.resolve("release.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

android {
    namespace = "com.slate.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.slate.tv"
        minSdk = 26
        targetSdk = 36
        // 1.2.3 becomes 410200399 and 1.2.3-beta.4 becomes 410200304, so a release is above its betas.
        // The 400000000 keeps every version above the older codes (up to 301001000)
        versionCode = releaseVersion.let { (major, minor, patch) -> 400_000_000 + major * 10_000_000 + minor * 100_000 + patch * 100 + (releaseBeta ?: 99) }
        versionName = releaseMatch.groupValues[1]
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "TMDB_API_KEY", if (catalogue == "tmdb") envQuoted("TMDB_API_KEY") else "\"\"")
        buildConfigField("String", "STORE", "\"$store\"")
        buildConfigField("String", "CATALOGUE", "\"$catalogue\"")
        buildConfigField(
            "String",
            "SNAPSHOT_URL",
            when (catalogue) {
                "tmdb" -> envQuoted("SNAPSHOT_URL", "https://catalog.getslate.fyi/v1/catalog.json.gz")
                "tvdb" -> envQuoted("TVDB_SNAPSHOT_URL", "https://catalog.getslate.fyi/v1/tvdb/catalog.json.gz")
                else -> "\"\""
            },
        )
        buildConfigField(
            "String",
            "RATINGS_URL",
            if (catalogue == "tvdb") envQuoted("TVDB_RATINGS_URL", "https://catalog.getslate.fyi/v1/tvdb/ratings.json.gz") else "\"\"",
        )
        // Cast, trailers and coming titles; next episodes
        buildConfigField(
            "String",
            "EXTRAS_URL",
            if (catalogue == "tvdb") envQuoted("TVDB_EXTRAS_URL", "https://catalog.getslate.fyi/v1/tvdb/extras.json.gz") else "\"\"",
        )
        buildConfigField(
            "String",
            "EPISODES_URL",
            if (catalogue == "tvdb") envQuoted("TVDB_EPISODES_URL", "https://catalog.getslate.fyi/v1/tvdb/episodes.json.gz") else "\"\"",
        )
        // Optional dev-only prefill for internal dogfooding on Google TV (empty in release builds)
        buildConfigField("boolean", "SAVING", "${saving == "on"}")
        buildConfigField("String", "GOOGLE_CLIENT_ID", googleOAuthProp("slate.googleClientId", "SLATE_GOOGLE_CLIENT_ID"))
        buildConfigField("String", "GOOGLE_CLIENT_SECRET", googleOAuthProp("slate.googleClientSecret", "SLATE_GOOGLE_CLIENT_SECRET"))
        buildConfigField("String", "DEV_XTREAM_HOST", envQuoted("XTREME_HOST"))
        buildConfigField("String", "DEV_XTREAM_USER", envQuoted("XTREME_USER"))
        buildConfigField("String", "DEV_XTREAM_PASS", envQuoted("XTREME_PASSWORD"))
    }

    // Only the chosen source's data goes in the APK
    androidResources {
        val unused = (seedNames.values.flatten() - ownSeedNames).joinToString(":") { "!$it.gz:!$it" }
        ignoreAssetsPattern = "$unused:!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }

    // Exported Room schemas feed MigrationTestHelper in instrumented tests
    sourceSets {
        getByName("androidTest").assets.srcDir("$rootDir/slate-core/schemas")
        // The ADB playlist-setup hook lives in src/debug only; a "benchmark" build type shares it
        configureEach {
            if (name == "benchmark") {
                java.srcDir("src/debug/java")
                manifest.srcFile("src/debug/AndroidManifest.xml")
            }
        }
    }

    // Robolectric runs the Room-backed repository tests on the JVM
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Room and Robolectric tests mostly wait on their own database: run test classes side by side
        unitTests.all { it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 2) }
    }

    signingConfigs {
        if (!releaseSigning.isEmpty) {
            create("release") {
                storeFile = signingDir.resolve(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Without the release key (forks, CI) builds are signed with the local debug key
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // TVs are ARM; many run 32-bit apps only. Intel libraries stay in debug builds for emulators.
            ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
            buildConfigField("String", "DEV_XTREAM_HOST", "\"\"")
            buildConfigField("String", "DEV_XTREAM_USER", "\"\"")
            buildConfigField("String", "DEV_XTREAM_PASS", "\"\"")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // Release as shipped, under its own app id, for macrobenchmarks (tools/perf). Never published.
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".perf"
            matchingFallbacks += "release"
            // Match against the bundled seed only, so runs are offline and repeatable
            buildConfigField("String", "SNAPSHOT_URL", "\"\"")
            buildConfigField("String", "RATINGS_URL", "\"\"")
            buildConfigField("String", "EXTRAS_URL", "\"\"")
            buildConfigField("String", "EPISODES_URL", "\"\"")
            buildConfigField("String", "TMDB_API_KEY", "\"\"")
        }
    }

    // Test-only hooks (mock playlist setup, probes). Release never compiles them.
    sourceSets {
        getByName("debug").java.srcDir("src/testhooks/java")
        getByName("benchmark").java.srcDir("src/testhooks/java")
        // createBillingProvider, and what only one store may ship
        getByName("main").java.srcDir("src/$store/java")
        if (store == "direct") {
            getByName("main").res.srcDir("src/direct/res")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // Compressed native libraries roughly halve the sideload download
        jniLibs.useLegacyPackaging = true
    }
}

// The account server. Release builds always use production; -Pslate.cloud=staging moves the others.
androidComponents {
    onVariants { variant ->
        val staging = providers.gradleProperty("slate.cloud").orNull == "staging" && variant.buildType != "release"
        val host = if (staging) "https://account-staging.getslate.fyi" else "https://account.getslate.fyi"
        variant.buildConfigFields?.put(
            "CLOUD_HOST",
            com.android.build.api.variant.BuildConfigField("String", "\"$host\"", null),
        )
        // Development builds have no Free limits. Staging keeps them, to test them.
        variant.buildConfigFields?.put(
            "IGNORE_LIMITS",
            com.android.build.api.variant.BuildConfigField("boolean", "${variant.buildType != "release" && !staging}", null),
        )
        if (store == "direct") {
            variant.sources.manifests.addStaticManifestFile("src/direct/AndroidManifest.xml")
        }
        if (saving == "on") {
            variant.sources.manifests.addStaticManifestFile("src/saving/AndroidManifest.xml")
        }
    }
}

// A fresh checkout has no seed (it is gitignored); shipping without it means nothing matches.
if (ownSeedNames.isNotEmpty()) {
    // The extras seeds are optional: without them cast and coming titles arrive with the first download
    val seeds = ownSeedNames.filterNot { it.startsWith("extras") || it.startsWith("episodes") }.map { file("src/main/assets/$it.gz") }
    tasks.configureEach {
        if (name.startsWith("pre") && name.endsWith("Build") && (name.contains("Release") || name.contains("Benchmark"))) {
            doFirst {
                seeds.firstOrNull { !it.isFile }?.let { missing ->
                    throw GradleException(
                        "Missing ${missing.path}. Copy the catalogue seed there, or build with -Pslate.catalogue=none.",
                    )
                }
            }
        }
    }
}

// Opt-in Compose compiler reports: ./gradlew --no-watch-fs :app:compileReleaseKotlin -Pslate.composeReports=true
composeCompiler {
    stabilityConfigurationFile = layout.projectDirectory.file("compose_stability.conf")
    if (providers.gradleProperty("slate.composeReports").orNull == "true") {
        reportsDestination = layout.buildDirectory.dir("compose_reports")
        metricsDestination = layout.buildDirectory.dir("compose_metrics")
    }
}

dependencies {
    implementation(project(":slate-core"))
    if (store == "play") implementation(libs.play.billing)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.tv.foundation)
    implementation(libs.androidx.tv.material)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.ui)
    implementation(libs.jellyfin.media3.ffmpeg)
    implementation(libs.libvlc.all)

    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.nanohttpd)
    implementation(libs.smbj)
    implementation(libs.zxing.core)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.profileinstaller)
    "benchmarkImplementation"(libs.androidx.compose.runtime.tracing)

    testImplementation(libs.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
    testImplementation("net.sf.kxml:kxml2:2.3.0") {
        exclude(group = "xmlpull", module = "xmlpull")
    }
}
