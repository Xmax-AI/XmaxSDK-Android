//
//  build.gradle.kts
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("com.vanniktech.maven.publish")
}

val sdkGroup = providers.gradleProperty("GROUP").get()
val sdkVersion = providers.gradleProperty("VERSION_NAME").get()

group = sdkGroup
version = sdkVersion

android {
    namespace = "ai.xmax.media3"
    compileSdk = 36
    defaultConfig {
        minSdk = 23
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin {
    jvmToolchain(17)
}
dependencies {
    api(project(":xmax-sdk"))
    api("androidx.media3:media3-exoplayer:1.9.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}

mavenPublishing {
    coordinates(sdkGroup, "xmax-media3", sdkVersion)
    publishToMavenCentral()
    signAllPublications()

    pom {
        name.set("XmaxSDK Media3")
        description.set("Jetpack Media3 video source for XmaxSDK Android")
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
