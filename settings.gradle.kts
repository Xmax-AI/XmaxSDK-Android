//
//  settings.gradle.kts
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://artifact.bytedance.com/repository/Volcengine/") {
            content { includeModule("com.volcengine", "VolcEngineRTC") }
        }
        maven("https://developer.huawei.com/repo/") {
            content { includeModule("com.huawei.multimedia", "audiokit") }
        }
    }
}

rootProject.name = "XmaxSDK"

include(":xmax-sdk")
include(":xmax-compose")
include(":xmax-trtc")
include(":xmax-vertc")
include(":examples:XLab")

// 可选播放器适配组件；SDK 核心不依赖 Media3。
include(":xmax-media3")
