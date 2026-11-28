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
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.vanniktech.maven.publish")
}

val sdkGroup = providers.gradleProperty("GROUP").get()
val sdkVersion = providers.gradleProperty("VERSION_NAME").get()

group = sdkGroup
version = sdkVersion

android {
    namespace = "ai.xmax.sdk"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 23
        aarMetadata {
            minCompileSdk = 36
        }
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "XMAX_SDK_VERSION", "\"$sdkVersion\"")
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = false
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    val agoraVersion = providers.gradleProperty("AGORA_VERSION").get()

    api(composeBom)
    api("androidx.compose.ui:ui")

    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.core:core:1.16.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("io.agora.rtc:full-rtc-basic:$agoraVersion")
    implementation("io.agora.rtc:clear-vision:$agoraVersion")
    compileOnly("com.volcengine:VolcEngineRTC:${providers.gradleProperty("VERTC_VERSION").get()}")
    compileOnly("com.tencent.liteav:LiteAVSDK_TRTC:${providers.gradleProperty("TRTC_VERSION").get()}")
    implementation("com.qcloud.cos:cos-android-lite-nobeacon:5.9.52")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.json:json:20260814")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("com.volcengine:VolcEngineRTC:${providers.gradleProperty("VERTC_VERSION").get()}")
    androidTestImplementation("com.tencent.liteav:LiteAVSDK_TRTC:${providers.gradleProperty("TRTC_VERSION").get()}")
}

mavenPublishing {
    coordinates(sdkGroup, "xmax-sdk", sdkVersion)
    publishToMavenCentral()
    signAllPublications()

    pom {
        name.set("XmaxSDK")
        description.set("Xmax real-time interactive video generation SDK for Android")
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
