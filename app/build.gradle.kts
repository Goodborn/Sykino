// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.sykino.client"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // The app id and signing key never change, so every update installs over the one already there.
        applicationId = "app.sykino"
        minSdk = 26
        targetSdk = 36
        // tools/publish.sh passes the number; otherwise minutes since 2026-01-01 (+3,000,000 to stay
        // above the old TV app). Gradle's configuration cache can reuse the fallback, publish can't.
        versionCode = (findProperty("jb.versionCode") as String?)?.toInt()
            ?: (3_000_000 + ((System.currentTimeMillis() / 60_000) - 29_453_760).toInt())
        // readable build stamp, e.g. 2026.09.25-2030 (tools/publish.sh passes it)
        versionName = (findProperty("jb.versionName") as String?) ?: "dev"
        // Sykino Beta (tools/publish.sh --beta passes jb.beta): its own app beside the stable one, same key
        val beta = findProperty("jb.beta") == "true"
        if (beta) applicationIdSuffix = ".beta"
        manifestPlaceholders["appName"] = if (beta) "Sykino Beta" else "Sykino"
        manifestPlaceholders["linkScheme"] = if (beta) "sykinobeta" else "sykino"
        manifestPlaceholders["appIcon"] = if (beta) "@mipmap/ic_launcher_beta" else "@mipmap/ic_launcher"
    }
    // this version's release notes, written by tools/publish.sh just before it builds (About shows them)
    sourceSets.getByName("main").resources.srcDir(rootProject.file("build/release-notes"))

    // Local signing key (keystore.properties is not in git): ../sykino-signing/sykino.p12
    val keys = Properties().apply {
        rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    signingConfigs {
        if (keys.isNotEmpty()) create("sykino") {
            storeFile = file(keys.getProperty("storeFile"))
            storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keys.getProperty("keyPassword")
            // v3 lets the key be rotated later without breaking updates
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // never falls back to the debug key; publish.sh refuses an unsigned build
            signingConfig = signingConfigs.findByName("sykino")
        }
        debug {
            // Signed with the same key, so test builds and in-app updates can replace each other.
            signingConfigs.findByName("sykino")?.let { signingConfig = it }
        }
    }

    // github: the app from GitHub, with the in-app updater. play: the Google Play version, which may only
    // update through Play, so it has no updater and no permission to install apps.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            buildConfigField("boolean", "UPDATES", "true")
        }
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "UPDATES", "false")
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
}

dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-compose:1.13.0")
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
}
