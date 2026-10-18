// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

// The PC app (Linux): the shared screens in a desktop window, films through libmpv.
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.components.resources)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("org.json:json:20260814")
    implementation("net.java.dev.jna:jna:5.19.1")
    // JB_INSTALL_E2E only: really installs Jellyfin, into a corner of its own
    testImplementation(kotlin("test"))
}

// tools/publish.sh passes the same number/name as for the phone app
val versionCode = (findProperty("jb.versionCode") as String?) ?: "0"
val versionName = (findProperty("jb.versionName") as String?) ?: "dev"

val writeVersion by tasks.registering(WriteProperties::class) {
    destinationFile = layout.buildDirectory.file("generated/version/sykino-version.properties")
    property("versionCode", versionCode)
    property("versionName", versionName)
}
sourceSets.main { resources.srcDir(writeVersion.map { it.destinationFile.get().asFile.parentFile }) }
// this version's release notes, written by tools/publish.sh just before it builds (About shows them)
sourceSets.main { resources.srcDir(rootProject.file("build/release-notes")) }

compose.desktop {
    application {
        mainClass = "app.sykino.desktop.MainKt"
        jvmArgs += listOf("-Xss4m", "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED",
            // the player's layers reach their X11 window (see noWindowAnimation)
            "--add-opens=java.desktop/java.awt=ALL-UNNAMED")
        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = "sykino"
            packageVersion = "2.0.0"
            modules("java.naming", "jdk.unsupported")
            linux { iconFile.set(rootProject.file("shared/src/commonMain/composeResources/drawable/logo.png")) }
        }
    }
}
