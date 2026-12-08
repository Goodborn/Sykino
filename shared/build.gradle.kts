// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

// Everything the phone/TV app and the PC app share: screens, Jellyfin, look & feel.
plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

val ktor = "3.6.2"

kotlin {
    android {
        namespace = "app.sykino.shared"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 26
        androidResources { enable = true }
    }
    jvm("desktop")
    // the iPhone app (iosApp/): the same screens in a framework, built on a Mac (the code compiles on Linux too)
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }
    jvmToolchain(21)
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }

    sourceSets {
        // code every device shares (phone, TV, PC and iPhone): multiplatform libraries only
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.ui)
            implementation(compose.material3)
            implementation(compose.components.resources)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            implementation("io.ktor:ktor-client-core:$ktor")
            implementation("io.ktor:ktor-client-websockets:$ktor")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
            implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.8.0")
            api("com.squareup.okio:okio:3.18.2")
            implementation("io.coil-kt.coil3:coil-compose:3.6.3")
            implementation("io.coil-kt.coil3:coil-network-ktor3:3.6.3")
            // see-through blur behind the top bar and the search field
            implementation("dev.chrisbanes.haze:haze:2.0.1")
            implementation("dev.chrisbanes.haze:haze-blur:2.0.1")
        }
        // the iPhone (and its simulator on a Mac)
        val iosMain = create("iosMain") {
            dependsOn(commonMain.get())
            dependencies {
                implementation("io.ktor:ktor-client-darwin:$ktor"); implementation("io.ktor:ktor-network:$ktor")
            }
        }
        getByName("iosArm64Main").dependsOn(iosMain)
        getByName("iosSimulatorArm64Main").dependsOn(iosMain)
        // the phone/TV app and the PC app run on the JVM: what's left here still uses JVM libraries
        val jvmShared by creating {
            dependsOn(commonMain.get())
            dependencies {
                implementation("io.ktor:ktor-client-okhttp:$ktor")
                implementation("com.squareup.okhttp3:okhttp:5.5.0")
                implementation("org.json:json:20260814")
                // the QR code a TV or PC shows for signing in with a phone (and the phone's own scanner reads)
                implementation("com.google.zxing:core:3.5.3")
            }
        }
        androidMain {
            dependsOn(jvmShared)
            dependencies {
                implementation("androidx.activity:activity-compose:1.13.0")
                implementation("androidx.core:core-ktx:1.19.1")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
                val media3 = "1.9.4"
                implementation("androidx.media3:media3-exoplayer:$media3")
                implementation("androidx.media3:media3-ui-compose:$media3")
                implementation("androidx.media3:media3-ui:$media3")
                implementation("androidx.media3:media3-datasource-okhttp:$media3")
                implementation("androidx.media3:media3-exoplayer-hls:$media3")
                // the lock screen and notification controls of a film cast to a TV
                implementation("androidx.media3:media3-session:$media3")
                // Scan a TV: Sykino's own QR scanner (no Google services)
                implementation("com.journeyapps:zxing-android-embedded:4.3.0") { isTransitive = false }
            }
        }
        // checks against a real (test) Jellyfin server; they skip themselves when JB_TEST_SERVER isn't set
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test")); implementation(compose.desktop.currentOs)
                // clicks and typing on real screens (the setup wizard)
                implementation(compose.desktop.uiTestJUnit4)
            }
        }
        val desktopMain by getting {
            dependsOn(jvmShared)
            dependencies {
                implementation(compose.desktop.common)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
                implementation("net.java.dev.jna:jna:5.19.1")
            }
        }
    }
}

compose.resources {
    packageOfResClass = "app.sykino.client.res"
    publicResClass = true
}
