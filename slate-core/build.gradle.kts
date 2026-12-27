import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
}

// Slate's shared data and logic: the Android app uses the Android target, Apple apps the SlateCore framework.
// The JVM target runs the common tests on the build machine.
kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    val xcframework = XCFramework("SlateCore")
    listOf(iosArm64(), iosSimulatorArm64(), tvosArm64(), tvosSimulatorArm64(), macosArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "SlateCore"
            isStatic = true
            xcframework.add(this)
        }
    }

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmShared") {
                withJvm()
                withAndroidTarget()
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.androidx.room.runtime)
            api(libs.androidx.sqlite)
            api(libs.kotlinx.datetime)
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.io.core)
            api(libs.ktor.client.core)
            implementation(libs.kotlinx.serialization.json)
        }
        getByName("jvmSharedMain").dependencies {
            api(libs.ktor.client.okhttp)
            api(libs.okhttp)
        }
        androidMain.dependencies {
            api(libs.androidx.room.ktx)
        }
        jvmMain.dependencies {
            implementation(libs.androidx.sqlite.bundled)
        }
        appleMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.androidx.sqlite.bundled)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        // Database tests run wherever the bundled driver does: not in the Android unit tests
        listOf(jvmTest, appleTest).forEach { set -> set { kotlin.srcDir("src/bundledTest/kotlin") } }
    }
}

android {
    namespace = "com.slate.tv.core"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    listOf("Android", "Jvm", "IosArm64", "IosSimulatorArm64", "TvosArm64", "TvosSimulatorArm64", "MacosArm64")
        .forEach { add("ksp$it", libs.androidx.room.compiler) }
}

tasks.register("smokeCheckXCFramework") {
    group = "verification"
    description = "Builds the debug SlateCore.xcframework (macOS with Xcode)."
    dependsOn("assembleSlateCoreDebugXCFramework")
}
