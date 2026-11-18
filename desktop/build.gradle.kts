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
    // Windows: asking for an administrator's Yes (ShellExecuteEx "runas") and waiting on what it started
    implementation("net.java.dev.jna:jna-platform:5.19.1")
    // JB_INSTALL_E2E only: really installs Jellyfin, into a corner of its own
    testImplementation(kotlin("test"))
}

// tools/publish.sh passes the same number/name as for the phone app
val versionCode = (findProperty("jb.versionCode") as String?) ?: "0"
val versionName = (findProperty("jb.versionName") as String?) ?: "dev"
// Sykino Beta (tools/publish.sh --beta): its own app, settings and package beside the stable one (Os.beta)
val beta = findProperty("jb.beta") == "true"

val writeVersion by tasks.registering(WriteProperties::class) {
    destinationFile = layout.buildDirectory.file("generated/version/sykino-version.properties")
    property("versionCode", versionCode)
    property("versionName", versionName)
    property("beta", beta.toString())
}
sourceSets.main { resources.srcDir(writeVersion.map { it.destinationFile.get().asFile.parentFile }) }
// this version's release notes, written by tools/publish.sh just before it builds (About shows them)
sourceSets.main { resources.srcDir(rootProject.file("build/release-notes")) }

// The Windows app's jars (tools/package-windows.sh packs them, built here on Linux): the same as
// this PC's, with Compose's Windows drawing library in place of the Linux one
val windowsRuntime by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    extendsFrom(configurations.implementation.get(), configurations.runtimeOnly.get())
    exclude(group = "org.jetbrains.compose.desktop", module = "desktop-jvm-linux-x64")
    exclude(group = "org.jetbrains.skiko", module = "skiko-awt-runtime-linux-x64")
}
afterEvaluate {
    val from = configurations.runtimeClasspath.get().attributes
    windowsRuntime.attributes { from.keySet().forEach { @Suppress("UNCHECKED_CAST") attribute(it as Attribute<Any>, from.getAttribute(it)!!) } }
}
dependencies { windowsRuntime(compose.desktop.windows_x64) }

val windowsJars by tasks.registering(Sync::class) {
    from(tasks.jar)
    from(windowsRuntime)
    into(layout.buildDirectory.dir("windows/lib"))
    // two libraries can share a file name (Compose's and AndroidX's runtime-saveable-desktop): the second
    // gets the start of its download's checksum (the folder it's cached in) added
    val seen = mutableSetOf<String>()
    eachFile { if (!seen.add(name)) name = name.removeSuffix(".jar") + "-" + file.parentFile.name.take(10) + ".jar" }
    doFirst { seen.clear() }
}

compose.desktop {
    application {
        mainClass = "app.sykino.desktop.MainKt"
        // ZGC: Java's tidy-ups no longer stop the app for 5 to 25 ms (frames missed on a fast screen)
        jvmArgs += listOf("-Xss4m", "-XX:+UseZGC", "-XX:+ZGenerational",
            // and memory it no longer needs goes back to the computer after 30 s, not 5 minutes
            "-XX:ZUncommitDelay=30", "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED",
            // the player's layers reach their X11 window (see noWindowAnimation)
            "--add-opens=java.desktop/java.awt=ALL-UNNAMED")
        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = if (beta) "sykino-beta" else "sykino"
            packageVersion = "2.0.0"
            // java.management + jdk.management: Java's memory aim is set from inside (see softHeap in Main.kt)
            modules("java.naming", "jdk.unsupported", "java.management", "jdk.management")
            linux { iconFile.set(rootProject.file("shared/src/commonMain/composeResources/drawable/" + if (beta) "logo_beta.png" else "logo.png")) }
        }
    }
}
