<p align="center">
  <img src="./materials/images/brand/xmax-sdk.png" alt="XmaxSDK — Realtime Interactive Video Generation" width="880">
</p>

<p align="center">
  <a href="https://developer.android.com/about/versions/marshmallow"><img src="https://img.shields.io/badge/Android-6.0%2B-3DDC84" alt="Android 6.0+"></a>
  <a href="https://kotlinlang.org/"><img src="https://img.shields.io/badge/Kotlin-2.1-7F52FF" alt="Kotlin 2.1"></a>
  <a href="https://platform.xmaxai.com/"><img src="https://img.shields.io/badge/Realtime-AI-FF9500" alt="Realtime AI"></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-MIT-4C9A2A" alt="MIT License"></a>
</p>

We introduce XmaxSDK, a native Android SDK designed for real-time interactive video generation via Xmax models. XmaxSDK implements an end-to-end pipeline covering media acquisition, video streaming, frame-by-frame generation, and on-device rendering, enabling developers to seamlessly integrate low-latency, high-fidelity video transformations into creative applications at a much lower cost than alternative solutions.

<p align="center"><img src="./materials/images/xlab/generation-demo.gif" alt="X-Lab realtime generation demo" width="33%" /><img src="./materials/images/xlab/index-demo.gif" alt="X-Lab index demo" width="33%" /><img src="./materials/images/xlab/storage-demo.gif" alt="X-Lab storage demo" width="33%" /></p>

<br>

## What you can build with XmaxSDK

<table>
  <tr>
    <th width="24%" align="left">Realtime Use Case</th>
    <th width="60%" align="left">Description</th>
    <th width="16%" align="center">Demo</th>
  </tr>
  <tr>
    <td rowspan="2" width="24%" valign="middle">
      <strong>Character Swapping</strong>
    </td>
    <td width="60%" valign="middle">
      Replace anyone in your live feed with a designated avatar in real-time.
    </td>
    <td rowspan="2" width="16%" align="center" valign="middle">
      <a href="./materials/videos/use-cases/character-swapping.mp4">
        <img src="./materials/images/use-cases/character-swapping-poster.png" alt="Play the Character Swapping demo" width="120">
        <br>
        <sub>▶ Play demo</sub>
      </a>
    </td>
  </tr>
  <tr>
    <td width="60%" valign="middle">
      <strong>Prompt:</strong> <code>视频中角色替换成参考图中角色</code>
      <br><br>
      <strong>Reference image:</strong> Select a clear image of the desired character with a clean background.
    </td>
  </tr>
  <tr>
    <td rowspan="2" width="24%" valign="middle">
      <strong>Virtual Try-On</strong>
    </td>
    <td width="60%" valign="middle">
      Seamlessly change outfits, preserving exact body shape, natural motion, and an
      authentic fit.
    </td>
    <td rowspan="2" width="16%" align="center" valign="middle">
      <a href="./materials/videos/use-cases/virtual-try-on.mp4">
        <img src="./materials/images/use-cases/virtual-try-on-poster.png" alt="Play the Virtual Try-On demo" width="120">
        <br>
        <sub>▶ Play demo</sub>
      </a>
    </td>
  </tr>
  <tr>
    <td width="60%" valign="middle">
      <strong>Prompt:</strong> <code>视频中人物衣服替换成参考图中衣服</code>
      <br><br>
      <strong>Reference image:</strong> Select a clear image of the target outfit with a clean background.
    </td>
  </tr>
  <tr>
    <td rowspan="2" width="24%" valign="middle">
      <strong>Video Restyling</strong>
    </td>
    <td width="60%" valign="middle">
      Reimagine your world in any style with an immersive visual experience.
    </td>
    <td rowspan="2" width="16%" align="center" valign="middle">
      <a href="./materials/videos/use-cases/video-restyling.mp4">
        <img src="./materials/images/use-cases/video-restyling-poster.png" alt="Play the Video Restyling demo" width="120">
        <br>
        <sub>▶ Play demo</sub>
      </a>
    </td>
  </tr>
  <tr>
    <td width="60%" valign="middle">
      <strong>Prompt:</strong> <code>视频风格变为参考图指定的风格</code>
      <br><br>
      <strong>Reference image:</strong> Select an image that captures the artistic style you want to apply.
    </td>
  </tr>
  <tr>
    <td rowspan="2" width="24%" valign="middle">
      <strong>AI Companions</strong>
    </td>
    <td width="60%" valign="middle">
      Summon virtual characters into your live camera feed and interact with them
      through gestures.
    </td>
    <td rowspan="2" width="16%" align="center" valign="middle">
      <a href="./materials/videos/use-cases/ai-companions.mp4">
        <img src="./materials/images/use-cases/ai-companions-poster.png" alt="Play the AI Companions demo" width="120">
        <br>
        <sub>▶ Play demo</sub>
      </a>
    </td>
  </tr>
  <tr>
    <td width="60%" valign="middle">
      <strong>Prompt:</strong> <code>指定角色在场景中互动</code>
      <br><br>
      <strong>Reference image:</strong> Select a clear image of the virtual character you want to summon with a clean background.
    </td>
  </tr>
  <tr>
    <td rowspan="2" width="24%" valign="middle">
      <strong>Live Photo</strong>
    </td>
    <td width="60%" valign="middle">
      Animate and control characters in your images simply by drawing motion
      trajectories.
    </td>
    <td rowspan="2" width="16%" align="center" valign="middle">
      <a href="./materials/videos/use-cases/live-photo.mp4">
        <img src="./materials/images/use-cases/live-photo-poster.png" alt="Play the Live Photo demo" width="120">
        <br>
        <sub>▶ Play demo</sub>
      </a>
    </td>
  </tr>
  <tr>
    <td width="60%" valign="middle">
      <strong>Prompt:</strong> <code>让画面自然动起来</code>
      <br><br>
      <strong>Reference image:</strong> Use the input image as the reference
    </td>
  </tr>
</table>

<br>

## Why XmaxSDK?

<table>
  <thead>
    <tr>
      <th height="104" align="center" valign="middle">
        <img src="./materials/images/why/low-latency.svg" alt="Low latency" width="36" height="36"><br>Low latency
      </th>
      <th height="104" align="center" valign="middle">
        <img src="./materials/images/why/low-cost.svg" alt="Cost efficiency" width="36" height="36"><br>Cost efficiency
      </th>
      <th height="104" align="center" valign="middle">
        <img src="./materials/images/why/high-fidelity.svg" alt="High fidelity" width="36" height="36"><br>High fidelity
      </th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td>End-to-end latency is measured in <img src="./materials/images/why/latency-highlight.svg" alt="hundreds of milliseconds" width="192" height="20" align="absmiddle">, ensuring that updates to generation conditions and interaction controls are reflected instantly.</td>
      <td>Run on a <img src="./materials/images/why/gpu-highlight.svg" alt="single RTX 5090" width="126" height="20" align="absmiddle">, reducing inference costs by orders of magnitude versus datacenter GPUs like H100.</td>
      <td>Our models support real-time generation at up to <img src="./materials/images/why/resolution-highlight.svg" alt="1080p" width="48" height="20" align="absmiddle">, delivering production-ready, high-quality video output.</td>
    </tr>
  </tbody>
</table>

<br>

## Prerequisites

- Android 6.0 (API level 23) or later
- Kotlin 2.1.21 and JDK 17
- Android SDK 36, with `compileSdk` 36 or later in the integrating app
- An Xmax API key

> [!WARNING]
> Never commit your Xmax API key to version control. Pass it securely at runtime or
> use short-lived temporary keys issued by the Xmax API. For step-by-step
> instructions, see [Authentication](https://platform.xmaxai.com/docs/authentication).

<br>

## Installation

XmaxSDK is distributed through [**Maven Central**](#maven-central).

### Maven Central

Configure the repositories used by your application in `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

Enable AndroidX in your application's `gradle.properties`:

```properties
android.useAndroidX=true
```

Add XmaxSDK to your application module:

```kotlin
dependencies {
    implementation("ai.xmax:xmax-sdk:1.1.4")
}
```

### Optional RTC providers

The core SDK includes Agora. Add the XmaxSDK module for any other provider your app uses.
Use the same version for the core SDK and the provider module. Upgrading apps can replace
their direct dependency on the vendor SDK with the corresponding XmaxSDK module.

When an explicitly selected provider's module is missing, `createRealtimeManager()` throws
`XmaxError` with code `RTC_UNAVAILABLE` before a session is requested.
Use `RtcProvider.AGORA` to request Agora, or omit `provider` to let the service select it.
A session must confirm an explicitly selected provider before joining.

#### Volcengine RTC

Add the following repositories in `settings.gradle.kts` for sessions routed to Volcengine RTC.

```kotlin
dependencyResolutionManagement {
    repositories {
        maven("https://artifact.bytedance.com/repository/Volcengine/") {
            content { includeModule("com.volcengine", "VolcEngineRTC") }
        }
        maven("https://developer.huawei.com/repo/") {
            content { includeModule("com.huawei.multimedia", "audiokit") }
        }
    }
}
```

Set `android.enableJetifier=true` in `gradle.properties` and add the VeRTC adapter to the app module.

```kotlin
dependencies {
    implementation("ai.xmax:xmax-vertc:<sdk-version>")
}
```

Select a provider when creating the realtime manager.

```kotlin
val realtime = client.createRealtimeManager(
    configuration = RealtimeConfiguration(
        model = RealtimeModel.X2_1,
        provider = RtcProvider.VERTC,
    ),
)
```

Enable RTS Advanced on the Volcengine application that serves the session for generation messages
larger than 1 KiB. See the
[Volcengine Android API reference](https://docs.volcengine.com/docs/real-time-communication/rtc-android-api-details?lang=en).

#### Tencent RTC

Add the TRTC adapter from Maven Central to the app module for sessions routed to TRTC.

```kotlin
dependencies {
    implementation("ai.xmax:xmax-trtc:<sdk-version>")
}
```

Pass `provider = RtcProvider.TRTC` in `RealtimeConfiguration` when the session service accepts
explicit TRTC selection. For server selection, omit `provider`. The session must supply its TRTC
login user, UserSig, and authorization key for a string room ID. Camera and microphone capture
remain managed by XmaxSDK. TRTC uses its supported resolution presets for uplink encoding.

<br>

## Quick Start

Use your front camera to turn yourself into a character from a reference image in real time.

```kotlin
import ai.xmax.sdk.*

// Initialize the client
val client = XmaxClient(applicationContext, XmaxConfiguration(
    apiKey = "<YOUR_XMAX_API_KEY>",
    environment = XmaxEnvironment.GLOBAL
))

// Initialize the realtime manager
val realtime = client.createRealtimeManager(
    configuration = RealtimeConfiguration(model = RealtimeModel.X2_1),
)

// Create the video view
val videoView = XmaxRealtimeDualVideoView(this)
setContentView(videoView)

// Create a camera stream and bind the preview
// Obtain camera permission first
val localStream = realtime.createLocalCameraStream(
    videoFormat = RealtimeCameraPreset.RESOLUTION_1080X1920,
    camera = RealtimeCamera.Position(CameraPosition.FRONT),
    microphone = RealtimeMicrophone.Disabled,
)
videoView.localTrack = localStream.videoTrack

// Once the preview is ready, start generation and display the result
val remoteStream = realtime.startGeneration(
    localStream = localStream,
    context = RealtimeContext(
        prompt = "视频中角色替换成参考图中角色",
        referencePath = "https://cdn.xmax.ai/images/playground/charx/charx_image1.png?v=26&presetVersion=20261022"
    )
)
videoView.remoteTrack = remoteStream.videoTrack

// Run the following when generation is no longer needed
realtime.close()
```

Omit `camera` to prefer the front camera. Use `captureFormat = RealtimeCameraCaptureFormat(3840, 2160)` to prefer 4K input while keeping the output dimensions set by `videoFormat`. Use `mirror` to override automatic mirroring and `warmupMs` to set a warmup period that overlaps session setup and room entry.

### Realtime model IDs

Pass a string as the `model` argument when your app gets a model ID from its own configuration or service.

```kotlin
val realtime = client.createRealtimeManager(
    configuration = RealtimeConfiguration(model = "your-model-id"),
)
```

The SDK sends the ID as provided. Known IDs use their built-in media settings, and other IDs use
X2.1 media settings locally. The realtime service determines whether it can open a session for the ID.

### Realtime beauty

Realtime beauty is included in `ai.xmax:xmax-sdk` and is off by default. It processes
decoded result frames on Android 11 or later for Agora, VeRTC, and TRTC sessions.
SDK previews, remote video frame callbacks, and recordings from those callbacks share the processed result.

```kotlin
import ai.xmax.sdk.RealtimeBeautyOption

realtime.setRealtimeBeautyErrorListener { error -> handleBeautyError(error) }
realtime.setRealtimeBeauty(
    RealtimeBeautyOption(
        smoothness = 0.6f,
        lightening = 0.3f,
    ),
)

// Restore original result frames.
realtime.setRealtimeBeauty(null)
```

Settings can be applied before a result is available. Processing failures restore the original video
and report through the beauty error listener.

<br>

## Example Project

A complete example application featuring a Jetpack Compose implementation
is available in
[`examples/XLab`](https://github.com/Xmax-AI/XmaxSDK-Android/tree/main/examples/XLab).
It demonstrates real-time generation using live camera feeds, static images, and
local video files.

XLab includes Agora, VeRTC, and TRTC by default. To test missing optional RTC adapters, build with
`./gradlew :examples:XLab:assembleDebug -PxlabFullRtc=false`.

<p align="center"><img src="./materials/images/xlab/home.jpg" alt="X-Lab home" width="20%" /><img src="./materials/images/xlab/features.jpg" alt="X-Lab SDK features" width="20%" /><img src="./materials/images/xlab/storage.jpg" alt="X-Lab storage service" width="20%" /><img src="./materials/images/xlab/realtime-generation.jpg" alt="X-Lab realtime generation" width="20%" /><img src="./materials/images/xlab/trajectory-generation.jpg" alt="X-Lab trajectory generation" width="20%" /></p>

<br>

## Dependencies

- <ins><strong>Agora RTC SDK</strong></ins> enables low-latency, real-time audio and video communication.
- <ins><strong>Tencent Cloud COS SDK</strong></ins> handles media upload and download through object storage.

<br>

## Contact us

For bug reports and feature requests, please open a
[GitHub Issue](https://github.com/Xmax-AI/XmaxSDK-Android/issues). For integration
assistance and technical support, contact us at [sdk@xmax.ai](mailto:sdk@xmax.ai).

<br>

## License

XmaxSDK is available under the terms of the [MIT License](LICENSE).
