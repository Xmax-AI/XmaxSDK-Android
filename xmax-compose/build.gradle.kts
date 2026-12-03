//
//  build.gradle.kts
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.vanniktech.maven.publish")
}

val sdkGroup = providers.gradleProperty("GROUP").get()
val sdkVersion = providers.gradleProperty("VERSION_NAME").get()

group = sdkGroup
version = sdkVersion

android {
    namespace = "ai.xmax.sdk.compose"
    compileSdk = 36

    defaultConfig {
        minSdk = 23
        aarMetadata {
            minCompileSdk = 36
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":xmax-sdk"))
    api(platform("androidx.compose:compose-bom:2026.06.01"))
    api("androidx.compose.runtime:runtime")
    api("androidx.compose.ui:ui")
}

mavenPublishing {
    coordinates(sdkGroup, "xmax-compose", sdkVersion)
    publishToMavenCentral()
    signAllPublications()

    pom {
        name.set("XmaxSDK Compose")
        description.set("Jetpack Compose video components for XmaxSDK Android")
        url.set("https://github.com/Xmax-AI/XmaxSDK-Android")
        inceptionYear.set("2026")

        licenses {
            license {
                name.set("MIT License")
                url.set("https://opensource.org/license/mit")
                distribution.set("repo")
            }
        }

        developers {
            developer {
                id.set("xmax")
                name.set("XMAX.AI PTE. LTD.")
                url.set("https://xmax.ai")
            }
        }

        scm {
            url.set("https://github.com/Xmax-AI/XmaxSDK-Android")
            connection.set("scm:git:https://github.com/Xmax-AI/XmaxSDK-Android.git")
            developerConnection.set("scm:git:ssh://git@github.com/Xmax-AI/XmaxSDK-Android.git")
        }
    }
}
