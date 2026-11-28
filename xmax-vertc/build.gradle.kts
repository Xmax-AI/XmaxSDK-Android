//
//  build.gradle.kts
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.jvm.tasks.Jar

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("com.vanniktech.maven.publish")
}

val sdkGroup = providers.gradleProperty("GROUP").get()
val sdkVersion = providers.gradleProperty("VERSION_NAME").get()
val rtcVersion = providers.gradleProperty("VERTC_VERSION").get()

group = sdkGroup
version = sdkVersion

android {
    namespace = "ai.xmax.sdk.foundation.rtc.vertc"
    compileSdk = 36

    defaultConfig {
        minSdk = 23
        aarMetadata {
            minCompileSdk = 36
        }
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
    implementation(project(":xmax-sdk"))
    implementation("com.volcengine:VolcEngineRTC:$rtcVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}

// The adapter's integration guide is shared with the core SDK.
val adapterDocumentationJar by tasks.registering(Jar::class) {
    archiveClassifier.set("javadoc")
    from(rootProject.file("README.md"))
}

publishing.publications.withType<MavenPublication>().configureEach {
    artifact(adapterDocumentationJar)
}

mavenPublishing {
    configure(AndroidSingleVariantLibrary(publishJavadocJar = false))
    coordinates(sdkGroup, "xmax-vertc", sdkVersion)
    publishToMavenCentral()
    signAllPublications()

    pom {
        name.set("XmaxSDK VeRTC")
        description.set("VeRTC adapter for XmaxSDK Android")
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
