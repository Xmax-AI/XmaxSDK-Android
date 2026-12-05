//
//  RealtimeScreen.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxEnvironment
import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.RealtimeConnectionState
import ai.xmax.sdk.CameraPosition
import ai.xmax.sdk.RealtimeCamera
import ai.xmax.sdk.RealtimeCameraRotation
import ai.xmax.sdk.RealtimeConfiguration
import ai.xmax.sdk.RealtimeContext
import ai.xmax.sdk.RealtimeMediaFrameListener
import ai.xmax.sdk.RealtimeMediaStream
import ai.xmax.sdk.RealtimeMicrophone
import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.RealtimeReason
import ai.xmax.sdk.RealtimeVideoFormat
import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.XmaxClient
import ai.xmax.sdk.XmaxConfiguration
import ai.xmax.sdk.XmaxLoggerOption
import ai.xmax.sdk.XmaxRealtimeDualVideo
import ai.xmax.sdk.UplinkVideoStatistics
import ai.xmax.sdk.DownlinkVideoStatistics
import ai.xmax.sdk.RealtimeNetworkQuality
import ai.xmax.sdk.RealtimeQualityLevel
import coil3.compose.AsyncImage
import com.xmax.xlab.R
import com.xmax.xlab.LocalXLabLanguage
import com.xmax.xlab.xLabErrorText
import com.xmax.xlab.xLabLocalizedContext
import com.xmax.xlab.xLabText
import com.xmax.xlab.xLabUsesSimplifiedChinese
import com.xmax.xlab.modules.xlrealtime.recording.RealtimeRecordingController
import com.xmax.xlab.modules.xlrealtime.recording.RealtimeVideoRecorder
import com.xmax.xlab.modules.xlrealtime.recording.RecordingState
import com.xmax.xlab.modules.xlrealtime.recording.RecordingVideoStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

public sealed interface RealtimeSource {
    public data object Camera : RealtimeSource

    public data class Video(public val uri: Uri) : RealtimeSource

    public data class ExternalVideo(public val uri: Uri) : RealtimeSource

    public data class Image(public val uri: Uri) : RealtimeSource
}

private val RealtimeSource.isVideoInput: Boolean
    get() = this is RealtimeSource.Video || this is RealtimeSource.ExternalVideo

public enum class RealtimeTrajectoryStyle {
    SDK_DEFAULT,
    XLAB_CUSTOM,
}

private enum class PickerTarget {
    LOCAL_VIDEO,
    LOCAL_IMAGE,
    CATEGORY_REFERENCE,
    PROMPT_REFERENCE,
}

private enum class ReferenceUploadState {
    READY,
    UPLOADING,
    FAILED,
}

private const val DEFAULT_LOCAL_AUDIO_VOLUME = 0.45f
private const val DEFAULT_REMOTE_AUDIO_VOLUME = 1f

private data class LocalReference(
    val id: String,
    val categoryId: String,
    val uri: Uri,
    val remoteUrl: String? = null,
    val uploadState: ReferenceUploadState = ReferenceUploadState.UPLOADING,
)

private data class PromptReference(
    val uri: Uri,
    val remoteUrl: String? = null,
    val uploadState: ReferenceUploadState = ReferenceUploadState.UPLOADING,
)

@Composable
public fun RealtimeScreen(
    apiKey: String,
    environment: XmaxEnvironment = XmaxEnvironment.CHINA,
    model: RealtimeModel = RealtimeModel.X2_1,
    source: RealtimeSource,
    trajectoryStyle: RealtimeTrajectoryStyle = RealtimeTrajectoryStyle.SDK_DEFAULT,
    provider: RtcProvider? = null,
    alignFrames: Boolean = false,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val localizedContext = xLabLocalizedContext(LocalXLabLanguage.current)
    val localizedContextState = rememberUpdatedState(localizedContext)
    val cameraPermissionMessage = xLabText(R.string.realtime_camera_permission)
    val recordingPermissionMessage = xLabText(R.string.realtime_record_permission)
    val sessionEndedMessage = xLabText(R.string.realtime_session_ended)
    val inputUploadErrorMessage = xLabText(R.string.realtime_input_upload_error)
    val recordingStartHint = xLabText(R.string.realtime_record_start_hint)
    val generationErrorMessage = xLabText(R.string.realtime_generation_error)
    val stopErrorMessage = xLabText(R.string.realtime_stop_error)
    val mediaStartErrorMessage = xLabText(R.string.realtime_media_start_error)
    val referenceErrorMessage = xLabText(R.string.realtime_reference_error)
    val referenceRetryErrorMessage = xLabText(R.string.realtime_reference_retry_error)
    val cameraSwitchErrorMessage = xLabText(R.string.realtime_camera_switch_error)
    val microphoneSwitchErrorMessage = xLabText(R.string.realtime_microphone_switch_error)
    val cameraRotationErrorMessage = xLabText(R.string.realtime_camera_rotate_error)
    val focusManager = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val client = remember(context, apiKey, environment) {
        XmaxClient(
            context,
            XmaxConfiguration(
                apiKey = apiKey,
                environment = environment,
                loggerOptions = XmaxLoggerOption.all,
            ),
        )
    }
    val realtimeManager = remember(client, model, provider) {
        runCatching {
            client.createRealtimeManager(
                configuration = RealtimeConfiguration(
                    model = model,
                    provider = provider,
                ),
            )
        }
    }.getOrElse { error ->
        AlertDialog(
            onDismissRequest = onBack,
            title = { Text((error as? XmaxError)?.code?.name ?: mediaStartErrorMessage) },
            text = { Text(xLabErrorText(error.message, mediaStartErrorMessage, localizedContext)) },
            confirmButton = {
                TextButton(onClick = onBack) {
                    Text(localizedContext.getString(android.R.string.ok))
                }
            },
        )
        return
    }
    fun wasReportedByState(error: Throwable): Boolean =
        error is XmaxError &&
            (realtimeManager.currentState.reason as? RealtimeReason.Failure)?.error === error

    val realtimeOperationMutex = remember(realtimeManager) { Mutex() }
    val alignmentCallbacks = remember(realtimeManager) { AtomicReference<FrameAlignmentFrames?>() }
    val recordingCallbacks = remember(realtimeManager) { AtomicReference<RealtimeMediaFrameListener?>() }
    var alignmentRun by remember(realtimeManager) { mutableStateOf<FrameAlignmentFrames?>(null) }

    fun resetAlignment() {
        alignmentCallbacks.getAndSet(null)?.close()
        alignmentRun = null
    }

    val recordingController = remember(realtimeManager, context, alignFrames) {
        val appContext = context.applicationContext
        val videoStore = RecordingVideoStore(appContext)
        RealtimeRecordingController(
            setFrameListener = if (alignFrames) {
                { listener -> recordingCallbacks.set(listener) }
            } else {
                realtimeManager::setRemoteMediaFrameListener
            },
            createRecording = { RealtimeVideoRecorder(File(appContext.cacheDir, "recordings")) },
            saveVideo = { videoStore.save(it) },
            notify = { Toast.makeText(appContext, it, Toast.LENGTH_LONG).show() },
            message = { id, detail ->
                val currentContext = localizedContextState.value
                val resources = currentContext.resources
                if (detail == null) {
                    resources.getString(id)
                } else {
                    resources.getString(
                        id,
                        xLabErrorText(detail, resources.getString(R.string.realtime_retry), currentContext),
                    )
                }
            },
        )
    }
    val recordingState by recordingController.state.collectAsState()
    var recordingPermissionRequest by remember(realtimeManager) {
        mutableStateOf<Pair<RealtimeSource, RealtimeGenerationSelection.Intent>?>(null)
    }
    val referenceUploader = remember(context, client) {
        RealtimeReferenceUploader(context, client)
    }
    var currentSource by remember(source) { mutableStateOf(source) }
    val categories = realtimeReferenceCategories
    var selectedCategoryId by remember(source) {
        mutableStateOf(if (source is RealtimeSource.Image) "mox" else "charx")
    }
    val generationSelection = remember(realtimeManager) { RealtimeGenerationSelection() }
    var selectedReferenceId by generationSelection::referenceId
    var localReferences by remember { mutableStateOf<Map<String, List<LocalReference>>>(emptyMap()) }
    var prompt by remember { mutableStateOf("") }
    var promptReference by remember { mutableStateOf<PromptReference?>(null) }
    var moxActive by remember { mutableStateOf(false) }
    var demoGenerationActive by remember { mutableStateOf(false) }
    var pickerTarget by remember { mutableStateOf<PickerTarget?>(null) }
    var pickerCategoryId by remember { mutableStateOf<String?>(null) }
    var cameraSwitching by remember { mutableStateOf(false) }
    var microphoneDeviceId by remember(realtimeManager) { mutableStateOf<String?>(null) }
    var localMediaStream by remember(realtimeManager) { mutableStateOf<RealtimeMediaStream?>(null) }
    var preparedSource by remember(realtimeManager) { mutableStateOf<RealtimeSource?>(null) }
    var externalFileSource by remember(realtimeManager) { mutableStateOf<RealtimeFileVideoSource?>(null) }

    suspend fun closeRealtimeMedia(): Unit = withContext(NonCancellable) {
        try {
            realtimeManager.close()
        } finally {
            val sourceToRelease = externalFileSource
            externalFileSource = null
            sourceToRelease?.release()
        }
    }

    var remoteStream by remember(realtimeManager) { mutableStateOf<RealtimeMediaStream?>(null) }
    var cameraPreviewReady by remember(realtimeManager) { mutableStateOf(false) }
    var generationBusy by remember(realtimeManager) { mutableStateOf(false) }
    var generationLoading by remember(realtimeManager) { mutableStateOf(false) }
    var generationVersion by remember(realtimeManager) { mutableStateOf(0L) }
    // 只管理 SDK 调用前的图片上传等待；生成调用本身由 SDK 负责替换与取消。
    var generationPreparationJob by remember(realtimeManager) { mutableStateOf<Job?>(null) }

    fun invalidateGeneration() {
        resetAlignment()
        generationVersion++
        generationPreparationJob?.cancel()
        generationPreparationJob = null
        generationBusy = false
        generationLoading = false
    }
    var cameraSwitchJob by remember(realtimeManager) { mutableStateOf<Job?>(null) }
    var cameraFormatJob by remember(realtimeManager) { mutableStateOf<Job?>(null) }
    var cameraRotationJob by remember(realtimeManager) { mutableStateOf<Job?>(null) }
    var cameraRotation by remember(realtimeManager) { mutableStateOf(RealtimeCameraRotation.ROTATION_0) }
    var cameraVideoFormat by remember(realtimeManager) { mutableStateOf(realtimeManager.currentCameraVideoFormat) }
    var isCameraFormatMenuVisible by remember { mutableStateOf(false) }
    var localAudioVolumeJob by remember(realtimeManager) { mutableStateOf<Job?>(null) }
    var remoteAudioVolumeJob by remember(realtimeManager) { mutableStateOf<Job?>(null) }
    var localAudioVolume by remember { mutableStateOf(DEFAULT_LOCAL_AUDIO_VOLUME) }
    var remoteAudioVolume by remember(source) {
        mutableStateOf(if (source.isVideoInput) DEFAULT_REMOTE_AUDIO_VOLUME else 0f)
    }
    var isAudioMuted by remember { mutableStateOf(false) }
    var isAudioVolumeMenuVisible by remember { mutableStateOf(false) }
    var isBeautyPanelVisible by remember(realtimeManager) { mutableStateOf(false) }
    var statisticsVisible by remember { mutableStateOf(false) }
    var uplinkStatistics by remember(realtimeManager) { mutableStateOf<UplinkVideoStatistics?>(null) }
    var downlinkStatistics by remember(realtimeManager) { mutableStateOf<DownlinkVideoStatistics?>(null) }
    var networkQuality by remember(realtimeManager) { mutableStateOf<RealtimeNetworkQuality?>(null) }
    var uplinkLevel by remember(realtimeManager) { mutableStateOf<RealtimeQualityLevel?>(null) }
    var downlinkLevel by remember(realtimeManager) { mutableStateOf<RealtimeQualityLevel?>(null) }
    var qualityConnectionState by remember(realtimeManager) { mutableStateOf(realtimeManager.currentState.connectionState) }
    var qualityAdjustmentJob by remember(realtimeManager) { mutableStateOf<Job?>(null) }
    var qualityError by remember(realtimeManager) { mutableStateOf<String?>(null) }
    var isSuspendedForBackground by remember { mutableStateOf(false) }
    var sourceImageReferenceUrl by remember(currentSource) { mutableStateOf<String?>(null) }
    var sourceImageUploadState by remember(currentSource) {
        mutableStateOf(
            if (currentSource is RealtimeSource.Image) {
                ReferenceUploadState.UPLOADING
            } else {
                ReferenceUploadState.READY
            },
        )
    }
    var cameraPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var microphonePermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var cameraBlurTarget by remember { mutableStateOf(0f) }
    val cameraBlur by animateFloatAsState(
        targetValue = cameraBlurTarget,
        animationSpec = tween(if (cameraBlurTarget > 0f) 140 else 180),
        label = "camera blur",
    )
    val cameraPermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { permissions ->
        cameraPermissionGranted = permissions[Manifest.permission.CAMERA] == true
        microphonePermissionGranted = permissions[Manifest.permission.RECORD_AUDIO] == true
        if (!cameraPermissionGranted || !microphonePermissionGranted) {
            Toast.makeText(context, cameraPermissionMessage, Toast.LENGTH_SHORT).show()
        }
    }

    val recordingPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val request = recordingPermissionRequest
        recordingPermissionRequest = null
        if (request != null && request.first == currentSource && request.second === generationSelection.current &&
            preparedSource == currentSource && localMediaStream != null && !isSuspendedForBackground
        ) {
            if (granted) recordingController.start()
            else Toast.makeText(context, recordingPermissionMessage, Toast.LENGTH_SHORT).show()
        }
    }

    fun leaveRealtimeScreen() {
        recordingPermissionRequest = null
        recordingController.stopAndSave()
        onBack()
    }
    BackHandler(onBack = ::leaveRealtimeScreen)

    fun handleRealtimeError(error: XmaxError) {
        recordingPermissionRequest = null
        recordingController.stopAndSave()
        invalidateGeneration()
        generationSelection.clear()
        demoGenerationActive = false
        moxActive = false
        remoteStream = null
        Toast.makeText(
            context,
            xLabErrorText(error.message, sessionEndedMessage, localizedContext),
            Toast.LENGTH_SHORT,
        ).show()
    }

    DisposableEffect(Unit) {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> isSuspendedForBackground = true
                Lifecycle.Event.ON_START -> isSuspendedForBackground = false
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun refreshQualityLevels() {
        uplinkLevel = realtimeManager.uplinkQualityLevel
        downlinkLevel = realtimeManager.downlinkQualityLevel
    }

    LaunchedEffect(realtimeManager, statisticsVisible) {
        if (statisticsVisible) {
            while (true) {
                refreshQualityLevels()
                delay(500)
            }
        }
    }

    LaunchedEffect(realtimeManager, alignFrames) {
        try {
            if (alignFrames) {
                realtimeManager.setLocalMediaFrameListener { frame ->
                    alignmentCallbacks.get()?.onLocalFrame(frame)
                }
                realtimeManager.setRemoteMediaFrameListener { frame ->
                    val alignment = alignmentCallbacks.get()
                    recordingCallbacks.get()?.onFrame(frame)
                    alignment?.onRemoteFrame(frame)
                }
            }
            realtimeManager.setUplinkVideoStatisticsListener { uplinkStatistics = it }
            realtimeManager.setDownlinkVideoStatisticsListener { downlinkStatistics = it }
            realtimeManager.setNetworkQualityListener {
                networkQuality = it.takeIf {
                    realtimeManager.currentState.connectionState == RealtimeConnectionState.CONNECTED ||
                        realtimeManager.currentState.connectionState == RealtimeConnectionState.GENERATING
                }
            }
            realtimeManager.setStateListener { state ->
                qualityConnectionState = state.connectionState
                cameraVideoFormat = realtimeManager.currentCameraVideoFormat
                refreshQualityLevels()
                if (state.connectionState != RealtimeConnectionState.GENERATING) {
                    qualityAdjustmentJob?.cancel()
                    qualityError = null
                }
                if (state.connectionState == RealtimeConnectionState.IDLE ||
                    state.connectionState == RealtimeConnectionState.READY ||
                    state.connectionState == RealtimeConnectionState.PREPARING
                ) {
                    uplinkStatistics = null
                    downlinkStatistics = null
                    networkQuality = null
                }
                if (currentSource is RealtimeSource.Camera) {
                    when (state.connectionState) {
                        RealtimeConnectionState.READY -> cameraPreviewReady = true
                        RealtimeConnectionState.IDLE,
                        RealtimeConnectionState.PREPARING -> cameraPreviewReady = false
                        else -> Unit
                    }
                }
                val failure = state.reason as? RealtimeReason.Failure
                if (failure != null && !isSuspendedForBackground) {
                    handleRealtimeError(failure.error)
                }
            }
            awaitCancellation()
        } finally {
            withContext(NonCancellable) {
                recordingController.stopAndSave()
                try {
                    invalidateGeneration()
                    qualityAdjustmentJob?.cancelAndJoin()
                    cameraSwitchJob?.cancelAndJoin()
                    cameraFormatJob?.cancelAndJoin()
                    cameraRotationJob?.cancelAndJoin()
                    realtimeOperationMutex.withLock {
                        // Manager 的公共监听器跨 close 保留；页面销毁时由拥有者显式注销。
                        runCatching { realtimeManager.setStateListener(null) }
                        runCatching { realtimeManager.setUplinkVideoStatisticsListener(null) }
                        runCatching { realtimeManager.setDownlinkVideoStatisticsListener(null) }
                        runCatching { realtimeManager.setNetworkQualityListener(null) }
                        if (alignFrames) {
                            runCatching { realtimeManager.setLocalMediaFrameListener(null) }
                            runCatching { realtimeManager.setRemoteMediaFrameListener(null) }
                        }
                        closeRealtimeMedia()
                    }
                } finally {
                    recordingController.close()
                }
            }
        }
    }

    LaunchedEffect(currentSource, referenceUploader) {
        val sourceImage = currentSource as? RealtimeSource.Image ?: return@LaunchedEffect
        sourceImageUploadState = ReferenceUploadState.UPLOADING
        try {
            sourceImageReferenceUrl = referenceUploader.upload(sourceImage.uri)
            sourceImageUploadState = ReferenceUploadState.READY
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            sourceImageUploadState = ReferenceUploadState.FAILED
            Toast.makeText(context, inputUploadErrorMessage, Toast.LENGTH_SHORT).show()
            onBack()
        }
    }

    LaunchedEffect(currentSource) {
        if (currentSource is RealtimeSource.Image) {
            selectedCategoryId = "mox"
        }
        if (currentSource is RealtimeSource.Image) {
            isAudioVolumeMenuVisible = false
        }
    }

    fun updateLocalReference(
        referenceId: String,
        update: (LocalReference) -> LocalReference,
    ) {
        localReferences = localReferences.mapValues { (_, references) ->
            references.map { reference ->
                if (reference.id == referenceId) update(reference) else reference
            }
        }
    }

    fun canRequestGeneration(): Boolean = !isSuspendedForBackground && !cameraSwitching && cameraFormatJob == null &&
        cameraRotationJob == null &&
        preparedSource == currentSource && localMediaStream != null &&
        (currentSource !is RealtimeSource.Camera || cameraPreviewReady)

    fun isDeviceSwitchState(state: RealtimeConnectionState): Boolean =
        state == RealtimeConnectionState.READY || state == RealtimeConnectionState.CONNECTED

    fun switchCaptureDevice(
        isCamera: Boolean,
        errorMessage: String,
        switchDevice: suspend () -> Unit,
    ) {
        if (currentSource !is RealtimeSource.Camera || generationBusy || !canRequestGeneration() ||
            !isDeviceSwitchState(realtimeManager.currentState.connectionState)
        ) return

        cameraSwitching = true
        cameraSwitchJob = scope.launch {
            val requestJob = coroutineContext[Job]
            try {
                if (isCamera) {
                    cameraBlurTarget = 24f
                    withFrameNanos { }
                }
                realtimeOperationMutex.withLock {
                    if (!generationBusy && !isSuspendedForBackground && preparedSource == currentSource &&
                        currentSource is RealtimeSource.Camera && localMediaStream != null && cameraPreviewReady &&
                        isDeviceSwitchState(realtimeManager.currentState.connectionState)
                    ) {
                        switchDevice()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (!wasReportedByState(error)) {
                    Toast.makeText(
                        context,
                        xLabErrorText(error.message, errorMessage, localizedContext),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } finally {
                if (isCamera) {
                    withContext(NonCancellable) {
                        cameraBlurTarget = 0f
                        delay(180)
                    }
                }
                if (cameraSwitchJob === requestJob) {
                    cameraSwitching = false
                    cameraSwitchJob = null
                }
            }
        }
    }

    fun rotateCamera() {
        if (currentSource !is RealtimeSource.Camera || generationBusy || !canRequestGeneration()) return

        cameraRotationJob = scope.launch(start = CoroutineStart.LAZY) {
            val requestJob = coroutineContext[Job]
            try {
                realtimeOperationMutex.withLock {
                    if (!isSuspendedForBackground && preparedSource == currentSource &&
                        localMediaStream != null && cameraPreviewReady && currentSource is RealtimeSource.Camera
                    ) {
                        val rotations = RealtimeCameraRotation.entries
                        val next = rotations[(cameraRotation.ordinal + 1) % rotations.size]
                        realtimeManager.setCameraRotation(next)
                        cameraRotation = next
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Toast.makeText(
                    context,
                    xLabErrorText(error.message, cameraRotationErrorMessage, localizedContext),
                    Toast.LENGTH_SHORT,
                ).show()
            } finally {
                if (cameraRotationJob === requestJob) cameraRotationJob = null
            }
        }
        cameraRotationJob?.start()
    }

    fun toggleRecording() {
        when (recordingState) {
            RecordingState.RECORDING -> recordingController.stopAndSave()
            RecordingState.PREPARING, RecordingState.SAVING -> Unit
            RecordingState.IDLE -> {
                val intent = generationSelection.current
                if (!currentSource.isVideoInput || !canRequestGeneration() || intent == null) {
                    Toast.makeText(context, recordingStartHint, Toast.LENGTH_SHORT).show()
                } else if (Build.VERSION.SDK_INT <= 28 && ContextCompat.checkSelfPermission(
                        context, Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    recordingPermissionRequest = currentSource to intent
                    recordingPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    recordingController.start()
                }
            }
        }
    }

    fun startGenerationRequest(intent: RealtimeGenerationSelection.Intent) {
        if (!canRequestGeneration() || generationSelection.current !== intent) return
        val requestedSource = currentSource
        if (generationBusy) {
            recordingPermissionRequest = null
            recordingController.stopAndSave()
            demoGenerationActive = false
            remoteStream = null
        }
        generationPreparationJob?.cancel()
        val requestVersion = ++generationVersion
        generationBusy = true
        generationLoading = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            generationPreparationJob = currentCoroutineContext()[Job]
            suspend fun ensureSelected() {
                currentCoroutineContext().ensureActive()
                if (generationVersion != requestVersion || generationSelection.current !== intent || currentSource != requestedSource ||
                    isSuspendedForBackground
                ) {
                    throw CancellationException("Generation selection was replaced")
                }
            }
            try {
                // 仅上传等待属于页面；进入 SDK 后不再由页面取消旧生成。
                val imageReference = if (intent.isMotion && requestedSource is RealtimeSource.Image) {
                    snapshotFlow { sourceImageReferenceUrl }.filterNotNull().first()
                } else null
                ensureSelected()
                if (!canRequestGeneration()) return@launch
                val localStream = localMediaStream ?: return@launch
                val generationContext = intent.resolveContext(imageReference)
                generationPreparationJob = null
                if (alignFrames) {
                    val alignment = FrameAlignmentFrames()
                    alignmentCallbacks.getAndSet(alignment)?.close()
                    alignmentRun = alignment
                }
                // 不持有页面的生命周期锁，让最新请求直接交给 SDK 替换上一请求。
                try {
                    val result = realtimeManager.startGeneration(
                        localStream,
                        generationContext,
                        faceRestoration = intent.faceRestoration,
                    )
                    ensureSelected()
                    remoteStream = result
                    demoGenerationActive = true
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    ensureSelected()
                    demoGenerationActive = realtimeManager.currentState.connectionState == RealtimeConnectionState.GENERATING
                    if (!demoGenerationActive) {
                        resetAlignment()
                        recordingController.stopAndSave()
                        generationSelection.clear(intent)
                        moxActive = false
                        remoteStream = null
                    }
                    if (!wasReportedByState(error)) {
                        Toast.makeText(
                            context,
                            xLabErrorText(error.message, generationErrorMessage, localizedContext),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            } finally {
                if (generationVersion == requestVersion) {
                    generationPreparationJob = null
                    generationBusy = false
                    generationLoading = false
                }
            }
        }
    }

    fun startOrUpdateGeneration(contextValue: RealtimeContext, categoryId: String = selectedCategoryId) {
        if (isSuspendedForBackground) return
        startGenerationRequest(
            generationSelection.select(
                contextValue,
                selectedReferenceId,
                faceRestoration = categoryId == "clothx",
            ),
        )
    }

    fun stopDemoGeneration() {
        recordingPermissionRequest = null
        recordingController.stopAndSave()
        generationSelection.clear()
        moxActive = false
        focusManager.clearFocus()
        demoGenerationActive = false
        remoteStream = null
        invalidateGeneration()
        val requestVersion = generationVersion
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                realtimeManager.disconnect()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                currentCoroutineContext().ensureActive()
                if (generationVersion != requestVersion) return@launch
                if (!wasReportedByState(error)) {
                    Toast.makeText(
                        context,
                        xLabErrorText(error.message, stopErrorMessage, localizedContext),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    LaunchedEffect(
        currentSource,
        cameraPermissionGranted,
        microphonePermissionGranted,
        realtimeManager,
        isSuspendedForBackground,
    ) {
        recordingPermissionRequest = null
        recordingController.stopAndSave()
        // 系统输入选图器可能使整个应用暂时进入后台，这次暂停仍属于切源流程。
        val preservesPickerSelection = pickerTarget == PickerTarget.LOCAL_IMAGE ||
            pickerTarget == PickerTarget.LOCAL_VIDEO
        if (isSuspendedForBackground && !preservesPickerSelection) {
            generationSelection.clear()
            moxActive = false
        }
        // 先让旧页面结果失效，再由 SDK close 取消生成并等待资源回收。
        preparedSource = null
        localMediaStream = null
        demoGenerationActive = false
        remoteStream = null
        invalidateGeneration()
        cameraSwitchJob?.cancelAndJoin()
        cameraSwitchJob = null
        cameraFormatJob?.cancelAndJoin()
        cameraFormatJob = null
        cameraRotationJob?.cancelAndJoin()
        cameraRotationJob = null
        isCameraFormatMenuVisible = false
        realtimeOperationMutex.withLock {
            val selectedSource = currentSource
            if (isSuspendedForBackground) {
                generationLoading = false
                withContext(NonCancellable) {
                    closeRealtimeMedia()
                }
                localMediaStream = null
                remoteStream = null
                cameraPreviewReady = false
                demoGenerationActive = false
                cameraSwitching = false
                cameraBlurTarget = 0f
                focusManager.clearFocus()
                return@withLock
            }
            if (selectedSource is RealtimeSource.Camera &&
                (!cameraPermissionGranted || !microphonePermissionGranted)
            ) {
                cameraPermissionsLauncher.launch(
                    arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
                )
                return@withLock
            }
            generationLoading = false
            closeRealtimeMedia()
            localMediaStream = null
            remoteStream = null
            cameraPreviewReady = false
            demoGenerationActive = false
            moxActive = generationSelection.current?.isMotion == true
            cameraSwitching = false
            cameraBlurTarget = 0f
            try {
                // 本地预览音量跨媒体重建保留；远端音量由 SDK 按新来源重置。
                realtimeManager.setLocalAudioVolume(if (isAudioMuted) 0f else localAudioVolume)
                when (selectedSource) {
                    RealtimeSource.Camera -> {
                        cameraPreviewReady = false
                        localMediaStream = realtimeManager.createLocalCameraStream(
                            camera = RealtimeCamera.Position(CameraPosition.FRONT),
                            microphone = RealtimeMicrophone.SystemDefault,
                            rotation = cameraRotation,
                        )
                        microphoneDeviceId = null
                    }
                    is RealtimeSource.Image -> {
                        localMediaStream = realtimeManager.createLocalImageStream(selectedSource.uri)
                    }
                    is RealtimeSource.Video -> {
                        localMediaStream = realtimeManager.createLocalVideoStream(selectedSource.uri)
                    }
                    is RealtimeSource.ExternalVideo -> {
                        val externalSource = RealtimeFileVideoSource.make(context, selectedSource.uri)
                        externalFileSource = externalSource
                        try {
                            localMediaStream = realtimeManager.createExternalVideoStream(externalSource)
                        } catch (error: Throwable) {
                            externalFileSource = null
                            withContext(NonCancellable) {
                                runCatching { externalSource.release() }.exceptionOrNull()?.let(error::addSuppressed)
                            }
                            throw error
                        }
                    }
                }
                remoteAudioVolume = if (selectedSource.isVideoInput) 1f else 0f
                if (isAudioMuted) realtimeManager.setRemoteAudioVolume(0f)
                preparedSource = selectedSource
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                generationSelection.clear()
                moxActive = false
                if (!wasReportedByState(error)) {
                    Toast.makeText(
                        context,
                        xLabErrorText(error.message, mediaStartErrorMessage, localizedContext),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
        // 恢复时读取最新意图；等待期间的停止、上传完成或新选择都优先于旧条件。
        generationSelection.current?.let(::startGenerationRequest)
    }

    fun uploadLocalReference(reference: LocalReference) {
        updateLocalReference(reference.id) {
            it.copy(remoteUrl = null, uploadState = ReferenceUploadState.UPLOADING)
        }
        if (selectedReferenceId == reference.id) {
            demoGenerationActive = false
        }
        scope.launch {
            try {
                val remoteUrl = referenceUploader.upload(reference.uri)
                updateLocalReference(reference.id) {
                    it.copy(remoteUrl = remoteUrl, uploadState = ReferenceUploadState.READY)
                }
                if (selectedReferenceId == reference.id) {
                    startOrUpdateGeneration(
                        RealtimeContext(
                            prompt = promptForReferenceCategory(reference.categoryId),
                            referencePath = remoteUrl,
                        ),
                        categoryId = reference.categoryId,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                updateLocalReference(reference.id) {
                    it.copy(remoteUrl = null, uploadState = ReferenceUploadState.FAILED)
                }
                if (selectedReferenceId == reference.id) {
                    demoGenerationActive = false
                }
                Toast.makeText(context, referenceErrorMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun uploadPromptReference(uri: Uri) {
        val pendingReference = PromptReference(uri)
        promptReference = pendingReference
        scope.launch {
            try {
                val remoteUrl = referenceUploader.upload(uri)
                if (promptReference === pendingReference) {
                    promptReference = pendingReference.copy(
                        remoteUrl = remoteUrl,
                        uploadState = ReferenceUploadState.READY,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                if (promptReference === pendingReference) {
                    promptReference = null
                    Toast.makeText(context, referenceRetryErrorMessage, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = pickerTarget
        val categoryId = pickerCategoryId
        pickerTarget = null
        pickerCategoryId = null
        if (uri != null && target != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            when (target) {
                PickerTarget.LOCAL_VIDEO -> currentSource = if (currentSource is RealtimeSource.ExternalVideo) {
                    RealtimeSource.ExternalVideo(uri)
                } else {
                    RealtimeSource.Video(uri)
                }
                PickerTarget.LOCAL_IMAGE -> currentSource = RealtimeSource.Image(uri)
                PickerTarget.CATEGORY_REFERENCE -> if (categoryId != null) {
                    stopDemoGeneration()
                    val reference = LocalReference(
                        id = "custom-${System.currentTimeMillis()}",
                        categoryId = categoryId,
                        uri = uri,
                    )
                    localReferences = localReferences +
                        (categoryId to (listOf(reference) + localReferences[categoryId].orEmpty()))
                    selectedReferenceId = reference.id
                    moxActive = false
                    demoGenerationActive = false
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    uploadLocalReference(reference)
                }
                PickerTarget.PROMPT_REFERENCE -> uploadPromptReference(uri)
            }
        }
    }

    fun launchPicker(target: PickerTarget, categoryId: String? = null) {
        pickerTarget = target
        pickerCategoryId = categoryId
        val mediaType = when (target) {
            PickerTarget.LOCAL_VIDEO -> ActivityResultContracts.PickVisualMedia.VideoOnly
            else -> ActivityResultContracts.PickVisualMedia.ImageOnly
        }
        picker.launch(PickVisualMediaRequest(mediaType))
    }

    fun applyLocalAudioVolume(volume: Float) {
        localAudioVolumeJob?.cancel()
        localAudioVolumeJob = scope.launch {
            try {
                realtimeManager.setLocalAudioVolume(volume)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                Unit
            }
        }
    }

    fun applyRemoteAudioVolume(volume: Float) {
        remoteAudioVolumeJob?.cancel()
        remoteAudioVolumeJob = scope.launch {
            try {
                realtimeManager.setRemoteAudioVolume(volume)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                Unit
            }
        }
    }

    fun setAudioMuted(muted: Boolean) {
        isAudioMuted = muted
        applyLocalAudioVolume(if (muted) 0f else localAudioVolume)
        applyRemoteAudioVolume(if (muted) 0f else remoteAudioVolume)
    }

    fun setLocalAudioVolume(volume: Float) {
        localAudioVolume = volume
        if (isAudioMuted) {
            isAudioMuted = false
            applyRemoteAudioVolume(remoteAudioVolume)
        }
        applyLocalAudioVolume(volume)
    }

    fun setRemoteAudioVolume(volume: Float) {
        remoteAudioVolume = volume
        if (isAudioMuted) {
            isAudioMuted = false
            applyLocalAudioVolume(localAudioVolume)
        }
        applyRemoteAudioVolume(volume)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .pointerInput(focusManager) {
                awaitEachGesture {
                    awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial,
                    )
                    focusManager.clearFocus()
                }
            },
    ) {
        Box(modifier = Modifier.weight(1f)) {
            MediaCanvas(
                source = currentSource,
                localStream = localMediaStream,
                remoteStream = remoteStream.takeIf { demoGenerationActive },
                trajectoryStyle = trajectoryStyle,
                cameraPreviewReady = cameraPreviewReady,
                // 普通相机翻转只做预览过渡；生成中翻转才需要等待生成恢复。
                generationLoading = generationLoading || (cameraSwitching && demoGenerationActive),
                sourceImageUploading = sourceImageUploadState == ReferenceUploadState.UPLOADING,
                isSuspendedForBackground = isSuspendedForBackground,
                cameraBlur = cameraBlur,
                cameraVideoFormat = cameraVideoFormat,
                isLandscape = isLandscape,
                alignment = alignmentRun,
            )

            if (statisticsVisible) {
                StatisticsPanel(
                    uplink = uplinkStatistics,
                    downlink = downlinkStatistics,
                    quality = networkQuality,
                    uplinkLevel = uplinkLevel,
                    downlinkLevel = downlinkLevel,
                    canAdjustQuality = qualityConnectionState == RealtimeConnectionState.GENERATING && !isSuspendedForBackground,
                    isAdjustingQuality = qualityAdjustmentJob != null,
                    qualityError = qualityError,
                    onQualityLevel = { level, downlink ->
                        if (qualityAdjustmentJob == null && qualityConnectionState == RealtimeConnectionState.GENERATING) {
                            qualityError = null
                            qualityAdjustmentJob = scope.launch(start = CoroutineStart.LAZY) {
                                try {
                                    if (downlink) realtimeManager.setDownlinkQualityLevel(level)
                                    else realtimeManager.setUplinkQualityLevel(level)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Throwable) {
                                    if (qualityConnectionState == RealtimeConnectionState.GENERATING) {
                                        qualityError = xLabErrorText(error.message, sessionEndedMessage, localizedContext)
                                    }
                                } finally {
                                    refreshQualityLevels()
                                    qualityAdjustmentJob = null
                                }
                            }
                            qualityAdjustmentJob?.start()
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(start = 12.dp, top = 66.dp, bottom = 12.dp),
                )
            }

            OverlayAction(
                label = xLabText(R.string.realtime_back),
                showLabel = false,
                containerSize = 44.dp,
                modifier = Modifier
                    .statusBarsPadding()
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 8.dp),
                onClick = ::leaveRealtimeScreen,
            ) {
                Image(
                    painter = painterResource(R.drawable.realtime_nav_back),
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                )
            }

            if (currentSource is RealtimeSource.Camera) {
                var isDeviceListVisible by remember { mutableStateOf(false) }
                val canSwitchDevices = !generationBusy && canRequestGeneration() &&
                    isDeviceSwitchState(qualityConnectionState)
                CameraToolbar(
                    horizontal = isLandscape,
                    modifier = Modifier
                        .statusBarsPadding()
                        .align(Alignment.TopEnd)
                        .padding(end = 8.dp, top = 8.dp),
                ) {
                    OverlayAction(
                        label = xLabText(R.string.realtime_beauty),
                        modifier = Modifier.semantics { selected = isBeautyPanelVisible },
                        onClick = { isBeautyPanelVisible = !isBeautyPanelVisible },
                    ) {
                        Image(
                            painter = painterResource(R.drawable.realtime_beauty),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    OverlayAction(
                        label = xLabText(R.string.realtime_devices),
                        modifier = Modifier,
                        onClick = { isDeviceListVisible = true },
                    ) {
                        DeviceListGlyph(Modifier.size(18.dp))
                    }
                    OverlayAction(
                        label = xLabText(R.string.realtime_flip),
                        enabled = canSwitchDevices,
                        modifier = Modifier,
                        onClick = {
                            switchCaptureDevice(
                                isCamera = true,
                                errorMessage = cameraSwitchErrorMessage,
                            ) {
                                localMediaStream = realtimeManager.toggleCamera()
                            }
                        },
                    ) {
                        CameraSwitchGlyph(Modifier.size(20.dp))
                    }
                    val canRotate = !generationBusy && canRequestGeneration()
                    val rotationLabel = xLabText(R.string.realtime_camera_rotate)
                    OverlayAction(
                        label = rotationLabel,
                        enabled = canRotate,
                        modifier = Modifier
                            .alpha(if (canRotate) 1f else 0.4f)
                            .semantics { contentDescription = rotationLabel },
                        onClick = ::rotateCamera,
                    ) {
                        Text(
                            text = "${cameraRotation.degrees}°",
                            color = Color.White,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            maxLines = 1,
                        )
                    }
                    Box(modifier = Modifier.size(58.dp)) {
                        OverlayAction(
                            label = xLabText(R.string.realtime_volume),
                            modifier = Modifier.fillMaxSize(),
                            onClick = {
                                isAudioVolumeMenuVisible = !isAudioVolumeMenuVisible
                            },
                        ) {
                            VolumeSlidersGlyph(Modifier.size(17.dp))
                        }
                        AudioVolumeMenu(
                            expanded = isAudioVolumeMenuVisible,
                            onDismissRequest = { isAudioVolumeMenuVisible = false },
                            localVolume = null,
                            remoteVolume = remoteAudioVolume,
                            onLocalVolumeChange = null,
                            onRemoteVolumeChange = ::setRemoteAudioVolume,
                        )
                    }
                    Box(modifier = Modifier.size(58.dp)) {
                        val formatHint = cameraFormatHint(
                            connectionState = qualityConnectionState,
                            generationBusy = generationBusy,
                            cameraSwitching = cameraSwitching,
                            cameraFormatUpdating = cameraFormatJob != null || cameraRotationJob != null,
                            isSuspendedForBackground = isSuspendedForBackground,
                        )
                        val canUpdate = formatHint == null
                        OverlayAction(
                            label = xLabText(R.string.realtime_camera_format),
                            modifier = Modifier.fillMaxSize().alpha(if (canUpdate) 1f else 0.4f),
                            onClick = {
                                if (formatHint == null) {
                                    isCameraFormatMenuVisible = true
                                } else {
                                    isCameraFormatMenuVisible = false
                                    Toast.makeText(
                                        context,
                                        localizedContext.getString(formatHint),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        ) {
                            CameraFormatGlyph(Modifier.size(20.dp))
                        }
                        DropdownMenu(
                            expanded = isCameraFormatMenuVisible && canUpdate,
                            onDismissRequest = { isCameraFormatMenuVisible = false },
                            containerColor = Color(0xFF1C1C1E),
                        ) {
                            val model = realtimeManager.configuration.model
                            model.supportedVideoFormats.forEach { format ->
                                val selected = cameraVideoFormat?.let {
                                    it.width == format.width && it.height == format.height
                                } == true
                                DropdownMenuItem(
                                    text = {
                                        Text(cameraAspectRatioLabel(format) + if (selected) " ✓" else "", color = Color.White)
                                    },
                                    onClick = {
                                        isCameraFormatMenuVisible = false
                                        if (canUpdate && cameraFormatJob == null) {
                                            cameraFormatJob = scope.launch(start = CoroutineStart.LAZY) {
                                                try {
                                                    realtimeOperationMutex.withLock {
                                                        realtimeManager.updateCameraFormat(format)
                                                        cameraVideoFormat = realtimeManager.currentCameraVideoFormat
                                                    }
                                                } catch (error: CancellationException) {
                                                    throw error
                                                } catch (error: Throwable) {
                                                    Toast.makeText(
                                                        context,
                                                        xLabErrorText(error.message, localizedContext.getString(R.string.realtime_camera_format_error), localizedContext),
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                } finally {
                                                    cameraFormatJob = null
                                                }
                                            }
                                            cameraFormatJob?.start()
                                        }
                                    },
                                )
                            }
                        }
                    }
                    OverlayAction(
                        label = xLabText(R.string.realtime_statistics),
                        modifier = Modifier.semantics { selected = statisticsVisible },
                        onClick = { statisticsVisible = !statisticsVisible },
                    ) {
                        StatisticsGlyph(statisticsVisible, Modifier.size(17.dp))
                    }
                }
                if (isDeviceListVisible) {
                    RealtimeDeviceListDialog(
                        cameraDeviceId = localMediaStream?.videoTrack?.cameraDevice?.id,
                        microphoneDeviceId = microphoneDeviceId,
                        canSwitch = canSwitchDevices,
                        isGenerating = qualityConnectionState == RealtimeConnectionState.GENERATING,
                        onCameraSelected = { deviceId ->
                            switchCaptureDevice(
                                isCamera = true,
                                errorMessage = cameraSwitchErrorMessage,
                            ) {
                                localMediaStream = realtimeManager.switchCamera(deviceId)
                            }
                        },
                        onMicrophoneSelected = { deviceId ->
                            switchCaptureDevice(
                                isCamera = false,
                                errorMessage = microphoneSwitchErrorMessage,
                            ) {
                                realtimeManager.switchMicrophone(deviceId)
                                microphoneDeviceId = deviceId
                            }
                        },
                        onDismiss = { isDeviceListVisible = false },
                    )
                }
            } else {
                MediaTopMenu(
                    statisticsVisible = statisticsVisible,
                    onStatisticsClick = { statisticsVisible = !statisticsVisible },
                    beautyPanelVisible = isBeautyPanelVisible,
                    onBeautyClick = { isBeautyPanelVisible = !isBeautyPanelVisible },
                    showsAudioControls = currentSource.isVideoInput,
                    recordingState = if (recordingPermissionRequest != null) RecordingState.PREPARING else recordingState,
                    onRecordingClick = ::toggleRecording,
                    localAudioVolume = localAudioVolume.takeIf { currentSource is RealtimeSource.Video },
                    remoteAudioVolume = remoteAudioVolume,
                    isMuted = isAudioMuted,
                    isVolumeMenuVisible = isAudioVolumeMenuVisible,
                    modifier = Modifier
                        .statusBarsPadding()
                        .align(Alignment.TopEnd)
                        .padding(end = 12.dp, top = 8.dp),
                    onVolumeClick = {
                        isAudioVolumeMenuVisible = !isAudioVolumeMenuVisible
                    },
                    onVolumeMenuDismiss = { isAudioVolumeMenuVisible = false },
                    onLocalVolumeChange = ::setLocalAudioVolume,
                    onRemoteVolumeChange = ::setRemoteAudioVolume,
                    onMuteClick = { setAudioMuted(!isAudioMuted) },
                    onGalleryClick = {
                        recordingPermissionRequest = null
                        recordingController.stopAndSave()
                        isAudioVolumeMenuVisible = false
                        launchPicker(
                            if (currentSource is RealtimeSource.Image) {
                                PickerTarget.LOCAL_IMAGE
                            } else {
                                PickerTarget.LOCAL_VIDEO
                            },
                        )
                    },
                )
            }

            val portraitCamera = currentSource is RealtimeSource.Camera && !isLandscape
            ResultBeautyPanel(
                manager = realtimeManager,
                mediaReady = preparedSource == currentSource && !isSuspendedForBackground,
                visible = isBeautyPanelVisible,
                horizontal = isLandscape,
                onDismiss = { isBeautyPanelVisible = false },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(
                        top = if (portraitCamera) 8.dp else 68.dp,
                        end = if (portraitCamera) 74.dp else 12.dp,
                        bottom = 4.dp,
                    ),
            )
        }

        RealtimeControlPanel(
            categories = categories,
            selectedCategoryId = selectedCategoryId,
            selectedReferenceId = selectedReferenceId,
            localReferences = localReferences,
            prompt = prompt,
            promptReference = promptReference,
            moxActive = moxActive,
            canStop = demoGenerationActive || generationBusy || selectedReferenceId != null || generationSelection.current != null,
            onStop = ::stopDemoGeneration,
            onCategorySelected = {
                focusManager.clearFocus()
                selectedCategoryId = it
            },
            onReferenceSelected = { referenceId ->
                if (canRequestGeneration()) {
                    focusManager.clearFocus()
                    val selecting = selectedReferenceId != referenceId
                    selectedReferenceId = if (selecting) referenceId else null
                    moxActive = false
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    if (selecting) {
                        realtimeReferenceCategories
                            .flatMap(ReferenceCategory::references)
                            .firstOrNull { it.id == referenceId }
                            ?.let { reference ->
                                startOrUpdateGeneration(
                                    RealtimeContext(
                                        prompt = reference.prompt,
                                        referencePath = reference.defaultReferenceUrl,
                                    ),
                                )
                            }
                    } else {
                        stopDemoGeneration()
                    }
                }
            },
            onLocalReferenceSelected = { reference ->
                if (canRequestGeneration()) {
                    focusManager.clearFocus()
                    val selecting = selectedReferenceId != reference.id ||
                        reference.uploadState == ReferenceUploadState.FAILED
                    if (!selecting) {
                        stopDemoGeneration()
                    } else {
                        if (reference.uploadState != ReferenceUploadState.READY) stopDemoGeneration()
                        selectedReferenceId = reference.id
                        moxActive = false
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        when (reference.uploadState) {
                            ReferenceUploadState.UPLOADING -> Unit
                            ReferenceUploadState.FAILED -> uploadLocalReference(reference)
                            ReferenceUploadState.READY -> reference.remoteUrl?.let { remoteUrl ->
                                startOrUpdateGeneration(
                                    RealtimeContext(
                                        prompt = promptForReferenceCategory(reference.categoryId),
                                        referencePath = remoteUrl,
                                    ),
                                    categoryId = reference.categoryId,
                                )
                            }
                        }
                    }
                }
            },
            onAddReference = { categoryId ->
                focusManager.clearFocus()
                launchPicker(PickerTarget.CATEGORY_REFERENCE, categoryId)
            },
            onPromptChange = { prompt = it },
            onPromptSubmit = {
                val normalized = prompt.trim()
                if (normalized.isNotEmpty() && canRequestGeneration()) {
                    prompt = normalized
                    selectedReferenceId = null
                    moxActive = false
                    focusManager.clearFocus()
                    startOrUpdateGeneration(
                        RealtimeContext(
                            prompt = normalized,
                            referencePath = promptReference?.remoteUrl,
                        ),
                    )
                }
            },
            onPromptReferenceClick = {
                focusManager.clearFocus()
                if (promptReference == null) {
                    launchPicker(PickerTarget.PROMPT_REFERENCE)
                } else if (promptReference?.uploadState != ReferenceUploadState.UPLOADING) {
                    promptReference = null
                }
            },
            onMoxClick = {
                focusManager.clearFocus()
                val sourceImageReady = currentSource !is RealtimeSource.Image ||
                    sourceImageUploadState == ReferenceUploadState.READY
                if (!moxActive && canRequestGeneration() && sourceImageReady) {
                    selectedReferenceId = null
                    moxActive = true
                    startGenerationRequest(generationSelection.select(context = null))
                }
            },
        )
    }
}

@Composable
private fun MediaCanvas(
    source: RealtimeSource,
    localStream: RealtimeMediaStream?,
    remoteStream: RealtimeMediaStream?,
    trajectoryStyle: RealtimeTrajectoryStyle,
    cameraPreviewReady: Boolean,
    generationLoading: Boolean,
    sourceImageUploading: Boolean,
    isSuspendedForBackground: Boolean,
    cameraBlur: Float,
    cameraVideoFormat: RealtimeVideoFormat?,
    isLandscape: Boolean,
    alignment: FrameAlignmentFrames?,
) {
    val isPreviewReady = when (source) {
        RealtimeSource.Camera -> remoteStream != null || cameraPreviewReady
        is RealtimeSource.Image,
        is RealtimeSource.Video,
        is RealtimeSource.ExternalVideo,
        -> remoteStream != null || localStream != null
    }
    val contentMode = when {
        isLandscape || source !is RealtimeSource.Camera -> VideoContentMode.FIT
        else -> when (cameraVideoFormat?.let { it.width to it.height }) {
            1920 to 1080, 1080 to 1920, 1280 to 704, 704 to 1280 -> VideoContentMode.FILL
            else -> VideoContentMode.FIT
        }
    }
    val containerModifier = Modifier
        .fillMaxSize()
        .then(
            if (source is RealtimeSource.Camera) {
                Modifier
            } else {
                Modifier
                    .statusBarsPadding()
                    .padding(top = 68.dp)
            },
        )
        .background(Color.Black)
    val previewModifier = Modifier
        .fillMaxSize()
        .blur(cameraBlur.dp)
        .background(Color.Black)

    Box(modifier = containerModifier, contentAlignment = Alignment.Center) {
        Box(modifier = previewModifier, contentAlignment = Alignment.Center) {
            var showsAlignedResults by remember(alignment) { mutableStateOf(false) }
            LaunchedEffect(alignment) {
                if (alignment != null) {
                    alignment.firstOutput.await()
                    showsAlignedResults = true
                }
            }
            if (alignment != null && showsAlignedResults) {
                key(alignment) {
                    FrameAlignmentPreview(alignment, contentMode)
                }
            } else {
                SdkRealtimePreview(
                    localStream = localStream,
                    remoteStream = remoteStream.takeIf { alignment == null },
                    contentMode = contentMode,
                    trajectoryStyle = trajectoryStyle,
                )
            }
        }
        RealtimeLoadingView(
            isLoading = !isSuspendedForBackground &&
                (!isPreviewReady || sourceImageUploading || generationLoading),
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Lays out the camera controls along the available screen axis.
 *
 * @param horizontal Whether the controls are arranged in a row.
 * @param modifier The toolbar position and insets.
 * @param content The camera controls.
 */
@Composable
private fun CameraToolbar(
    horizontal: Boolean,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    if (horizontal) {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content()
        }
    } else {
        Column(
            modifier = modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            content()
        }
    }
}

@Composable
private fun SdkRealtimePreview(
    localStream: RealtimeMediaStream?,
    remoteStream: RealtimeMediaStream?,
    contentMode: VideoContentMode,
    trajectoryStyle: RealtimeTrajectoryStyle,
) {
    val context = LocalContext.current
    val customTrajectoryRenderer = remember(context, trajectoryStyle) {
        if (trajectoryStyle == RealtimeTrajectoryStyle.XLAB_CUSTOM) {
            CustomTrajectoryRenderer(context)
        } else {
            null
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF050506)),
        contentAlignment = Alignment.Center,
    ) {
        XmaxRealtimeDualVideo(
            localTrack = localStream?.videoTrack,
            remoteTrack = remoteStream?.videoTrack,
            modifier = Modifier.fillMaxSize(),
            videoContentMode = contentMode,
            trajectoryRenderer = customTrajectoryRenderer,
        )
    }
}

@Composable
private fun MediaTopMenu(
    statisticsVisible: Boolean,
    onStatisticsClick: () -> Unit,
    beautyPanelVisible: Boolean,
    onBeautyClick: () -> Unit,
    showsAudioControls: Boolean,
    recordingState: RecordingState,
    onRecordingClick: () -> Unit,
    localAudioVolume: Float?,
    remoteAudioVolume: Float,
    isMuted: Boolean,
    isVolumeMenuVisible: Boolean,
    modifier: Modifier,
    onVolumeClick: () -> Unit,
    onVolumeMenuDismiss: () -> Unit,
    onLocalVolumeChange: (Float) -> Unit,
    onRemoteVolumeChange: (Float) -> Unit,
    onMuteClick: () -> Unit,
    onGalleryClick: () -> Unit,
) {
    Row(modifier = modifier.height(50.dp)) {
        MediaTopAction(
            label = xLabText(R.string.realtime_statistics),
            modifier = Modifier.semantics { selected = statisticsVisible },
            accessibilityLabel = xLabText(if (statisticsVisible) R.string.realtime_statistics_hide else R.string.realtime_statistics_show),
            onClick = onStatisticsClick,
        ) {
            StatisticsGlyph(statisticsVisible, Modifier.size(17.dp))
        }
        MediaTopAction(
            label = xLabText(R.string.realtime_beauty),
            modifier = Modifier.semantics { selected = beautyPanelVisible },
            onClick = onBeautyClick,
        ) {
            Image(
                painter = painterResource(R.drawable.realtime_beauty),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
        if (showsAudioControls) {
            val saving = recordingState == RecordingState.SAVING
            val preparing = recordingState == RecordingState.PREPARING
            val recording = recordingState == RecordingState.RECORDING
            MediaTopAction(
                label = when (recordingState) {
                    RecordingState.IDLE -> xLabText(R.string.realtime_record)
                    RecordingState.PREPARING -> xLabText(R.string.realtime_record_preparing)
                    RecordingState.RECORDING -> xLabText(R.string.realtime_record_stop)
                    RecordingState.SAVING -> xLabText(R.string.realtime_record_saving)
                },
                enabled = !saving && !preparing,
                tint = if (recording) Color(0xFFFF453A) else Color.White,
                accessibilityLabel = xLabText(
                    if (recording) R.string.realtime_record_stop_description
                    else R.string.realtime_record_start_description,
                ),
                onClick = onRecordingClick,
            ) {
                if (saving || preparing) {
                    CircularProgressIndicator(Modifier.size(17.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Canvas(Modifier.size(18.dp)) {
                        drawCircle(Color.White, style = Stroke(width = 1.5.dp.toPx()))
                        if (recording) {
                            val side = size.minDimension * 0.42f
                            drawRect(Color(0xFFFF453A), Offset((size.width - side) / 2, (size.height - side) / 2),
                                androidx.compose.ui.geometry.Size(side, side))
                        } else drawCircle(Color(0xFFFF453A), radius = size.minDimension * 0.28f)
                    }
                }
            }
            Box(modifier = Modifier.size(width = 48.dp, height = 50.dp)) {
                MediaTopAction(
                    label = xLabText(R.string.realtime_volume),
                    modifier = Modifier.fillMaxSize(),
                    onClick = onVolumeClick,
                ) {
                    VolumeSlidersGlyph(Modifier.size(17.dp))
                }
                AudioVolumeMenu(
                    expanded = isVolumeMenuVisible,
                    onDismissRequest = onVolumeMenuDismiss,
                    localVolume = localAudioVolume,
                    remoteVolume = remoteAudioVolume,
                    onLocalVolumeChange = onLocalVolumeChange,
                    onRemoteVolumeChange = onRemoteVolumeChange,
                )
            }
            MediaTopAction(
                label = xLabText(if (isMuted) R.string.realtime_mute else R.string.realtime_sound),
                onClick = onMuteClick,
            ) {
                SpeakerGlyph(muted = isMuted, modifier = Modifier.size(17.dp))
            }
        }
        MediaTopAction(label = xLabText(R.string.realtime_gallery), onClick = onGalleryClick) {
            AlbumGlyph(Modifier.size(14.dp))
        }
    }
}

@Composable
private fun MediaTopAction(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Color.White,
    accessibilityLabel: String = label,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 50.dp)
            .semantics { contentDescription = accessibilityLabel }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 5.dp)
                .size(width = 28.dp, height = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 29.dp)
                .height(16.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            Text(
                text = label,
                color = tint,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun AudioVolumeMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    localVolume: Float?,
    remoteVolume: Float,
    onLocalVolumeChange: ((Float) -> Unit)?,
    onRemoteVolumeChange: (Float) -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.width(236.dp),
        shape = RoundedCornerShape(12.dp),
        containerColor = Color(0xFF1C1C1E),
    ) {
        if (localVolume != null && onLocalVolumeChange != null) {
            RealtimeSliderRow(
                label = xLabText(R.string.realtime_local_volume),
                value = localVolume,
                onValueChange = onLocalVolumeChange,
            )
        }
        RealtimeSliderRow(
            label = xLabText(R.string.realtime_remote_volume),
            value = remoteVolume,
            onValueChange = onRemoteVolumeChange,
        )
    }
}

/**
 * Displays a labeled realtime control and its current percentage.
 *
 * @param label The control's localized name.
 * @param value The current strength from 0 to 1.
 * @param onValueChange Updates the value as the slider moves.
 * @param onValueChangeFinished Runs once the current adjustment ends.
 * @param modifier Positions the control within its panel.
 */
@Composable
internal fun RealtimeSliderRow(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "${(value * 100f).roundToInt()}%",
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = 0f..1f,
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .semantics { contentDescription = label },
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFFFF2E88),
                activeTrackColor = Color(0xFFFF2E88),
                inactiveTrackColor = Color.White.copy(alpha = 0.22f),
            ),
        )
    }
}

@Composable
private fun CameraFormatGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawRect(
            color = Color.White,
            topLeft = Offset(size.width * 0.1f, size.height * 0.2f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.8f, size.height * 0.6f),
            style = Stroke(width = 1.5.dp.toPx()),
        )
    }
}

/**
 * Draws two arrows for switching between the front and rear cameras.
 *
 * @param modifier The icon's layout and size.
 */
@Composable
private fun CameraSwitchGlyph(
    modifier: Modifier,
) {
    Canvas(modifier) {
        val left = size.width * 0.18f
        val right = size.width * 0.82f
        val centerY = size.height * 0.5f
        val arrowWidth = size.width * 0.12f
        val arrowHeight = size.height * 0.13f
        val topLeft = Offset(left, size.height * 0.18f)
        val arcSize = androidx.compose.ui.geometry.Size(right - left, size.height * 0.64f)
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawArc(
            color = Color.White,
            startAngle = 205f,
            sweepAngle = 155f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = stroke,
        )
        drawArc(
            color = Color.White,
            startAngle = 25f,
            sweepAngle = 155f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = stroke,
        )
        val arrowheads = Path().apply {
            moveTo(right - arrowWidth, centerY - arrowHeight)
            lineTo(right, centerY)
            lineTo(right + arrowWidth, centerY - arrowHeight)
            moveTo(left - arrowWidth, centerY + arrowHeight)
            lineTo(left, centerY)
            lineTo(left + arrowWidth, centerY + arrowHeight)
        }
        drawPath(
            path = arrowheads,
            color = Color.White,
            style = stroke,
        )
    }
}

/**
 * Draws the device list icon for the camera toolbar.
 *
 * @param modifier The icon's layout and size.
 */
@Composable
private fun DeviceListGlyph(
    modifier: Modifier,
) {
    Canvas(modifier) {
        repeat(3) { row ->
            val y = size.height * (0.25f + row * 0.25f)
            drawCircle(
                color = Color.White,
                radius = 1.dp.toPx(),
                center = Offset(size.width * 0.12f, y),
            )
            drawLine(
                color = Color.White,
                start = Offset(size.width * 0.33f, y),
                end = Offset(size.width * 0.88f, y),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun VolumeSlidersGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = 1.7.dp.toPx()
        val knobRadius = 2.2.dp.toPx()
        val rows = listOf(0.24f to 0.68f, 0.5f to 0.36f, 0.76f to 0.58f)
        rows.forEach { (yFraction, knobFraction) ->
            val y = size.height * yFraction
            drawLine(
                color = Color.White,
                start = Offset(size.width * 0.12f, y),
                end = Offset(size.width * 0.88f, y),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = Color.White,
                radius = knobRadius,
                center = Offset(size.width * knobFraction, y),
            )
        }
    }
}

@Composable
private fun SpeakerGlyph(muted: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = 1.7.dp.toPx()
        val speaker = Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.41f)
            lineTo(size.width * 0.32f, size.height * 0.41f)
            lineTo(size.width * 0.53f, size.height * 0.22f)
            lineTo(size.width * 0.53f, size.height * 0.78f)
            lineTo(size.width * 0.32f, size.height * 0.59f)
            lineTo(size.width * 0.12f, size.height * 0.59f)
            close()
        }
        drawPath(speaker, color = Color.White)
        if (muted) {
            drawLine(
                color = Color.White,
                start = Offset(size.width * 0.62f, size.height * 0.34f),
                end = Offset(size.width * 0.88f, size.height * 0.66f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = Color.White,
                start = Offset(size.width * 0.88f, size.height * 0.34f),
                end = Offset(size.width * 0.62f, size.height * 0.66f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        } else {
            val innerWave = Path().apply {
                moveTo(size.width * 0.62f, size.height * 0.35f)
                quadraticTo(
                    size.width * 0.76f,
                    size.height * 0.5f,
                    size.width * 0.62f,
                    size.height * 0.65f,
                )
            }
            val outerWave = Path().apply {
                moveTo(size.width * 0.7f, size.height * 0.24f)
                quadraticTo(
                    size.width * 0.94f,
                    size.height * 0.5f,
                    size.width * 0.7f,
                    size.height * 0.76f,
                )
            }
            drawPath(innerWave, Color.White, style = Stroke(strokeWidth, cap = StrokeCap.Round))
            drawPath(outerWave, Color.White, style = Stroke(strokeWidth, cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun OverlayAction(
    label: String,
    modifier: Modifier,
    containerSize: Dp = 58.dp,
    enabled: Boolean = true,
    showLabel: Boolean = true,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .size(containerSize)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier.size(if (showLabel) 28.dp else containerSize),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        if (showLabel) {
            Box(
                modifier = Modifier.height(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = Color.White,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                )
            }
        }
    }
}

@Composable
private fun RealtimeControlPanel(
    categories: List<ReferenceCategory>,
    selectedCategoryId: String,
    selectedReferenceId: String?,
    localReferences: Map<String, List<LocalReference>>,
    prompt: String,
    promptReference: PromptReference?,
    moxActive: Boolean,
    canStop: Boolean,
    onStop: () -> Unit,
    onCategorySelected: (String) -> Unit,
    onReferenceSelected: (String) -> Unit,
    onLocalReferenceSelected: (LocalReference) -> Unit,
    onAddReference: (String) -> Unit,
    onPromptChange: (String) -> Unit,
    onPromptSubmit: () -> Unit,
    onPromptReferenceClick: () -> Unit,
    onMoxClick: () -> Unit,
) {
    val selectedCategory = categories.firstOrNull { it.id == selectedCategoryId } ?: categories.first()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0D0D0E))
            .navigationBarsPadding()
            .padding(bottom = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            StopButton(
                enabled = canStop,
                onClick = onStop,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            LazyRow(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(categories, key = { it.id }) { category ->
                    Text(
                        text = xLabText(
                            when (category.id) {
                                "charx" -> R.string.realtime_category_charx
                                "clothx" -> R.string.realtime_category_clothx
                                "vibex" -> R.string.realtime_category_vibex
                                "dimx" -> R.string.realtime_category_dimx
                                "mox" -> R.string.realtime_category_mox
                                else -> R.string.realtime_category_free
                            },
                        ),
                        modifier = Modifier
                            .height(36.dp)
                            .clickable { onCategorySelected(category.id) }
                            .padding(horizontal = 1.dp, vertical = 10.dp),
                        color = if (category.id == selectedCategoryId) {
                            Color.White
                        } else {
                            Color.White.copy(alpha = 0.48f)
                        },
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = if (category.id == selectedCategoryId) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        },
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp),
            contentAlignment = Alignment.TopStart,
        ) {
            when (selectedCategory.input) {
                ReferenceInput.REFERENCES -> ReferenceStrip(
                    category = selectedCategory,
                    localReferences = localReferences[selectedCategory.id].orEmpty(),
                    selectedReferenceId = selectedReferenceId,
                    onRemoteSelect = onReferenceSelected,
                    onLocalSelect = onLocalReferenceSelected,
                    onAdd = { onAddReference(selectedCategory.id) },
                )
                ReferenceInput.INSTRUCTION -> MoxControl(
                    active = moxActive,
                    instruction = xLabText(R.string.realtime_generation_drag),
                    onClick = onMoxClick,
                )
                ReferenceInput.PROMPT -> PromptControl(
                    prompt = prompt,
                    reference = promptReference,
                    onPromptChange = onPromptChange,
                    onSubmit = onPromptSubmit,
                    onReferenceClick = onPromptReferenceClick,
                )
            }
        }
    }
}

@Composable
private fun StopButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = xLabText(R.string.realtime_generation_stop)
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "⊘",
            color = Color.White.copy(alpha = if (enabled) 1f else 0.32f),
            fontSize = 13.sp,
            lineHeight = 13.sp,
            fontWeight = FontWeight.Light,
        )
    }
}

@Composable
private fun ReferenceStrip(
    category: ReferenceCategory,
    localReferences: List<LocalReference>,
    selectedReferenceId: String?,
    onRemoteSelect: (String) -> Unit,
    onLocalSelect: (LocalReference) -> Unit,
    onAdd: () -> Unit,
) {
    val listState = rememberLazyListState()
    val selectedItemIndex = selectedReferenceId?.let { referenceId ->
        val localIndex = localReferences.indexOfFirst { it.id == referenceId }
        if (localIndex >= 0) {
            localIndex + 1
        } else {
            category.references.indexOfFirst { it.id == referenceId }
                .takeIf { it >= 0 }
                ?.plus(localReferences.size + 1)
        }
    }

    LaunchedEffect(selectedReferenceId, selectedItemIndex) {
        val targetIndex = selectedItemIndex ?: return@LaunchedEffect
        withFrameNanos { }
        val layoutInfo = listState.layoutInfo
        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex }
            ?: return@LaunchedEffect
        val viewportCenter =
            (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
        val itemCenter = itemInfo.offset + itemInfo.size / 2f
        listState.animateScrollBy(itemCenter - viewportCenter)
    }

    LazyRow(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "${category.id}-add") {
            AddReferenceCell(onClick = onAdd)
        }
        items(localReferences, key = { it.id }) { item ->
            ReferenceCell(
                model = item.uri,
                title = xLabText(R.string.realtime_reference_custom),
                selected = selectedReferenceId == item.id,
                uploadState = item.uploadState,
                onClick = {
                    onLocalSelect(item)
                },
            )
        }
        items(category.references, key = { it.id }) { item ->
            ReferenceCell(
                model = item.iconUrl,
                title = item.title,
                selected = selectedReferenceId == item.id,
                uploadState = ReferenceUploadState.READY,
                onClick = {
                    onRemoteSelect(item.id)
                },
            )
        }
    }
}

@Composable
private fun AddReferenceCell(onClick: () -> Unit) {
    val imageResource = if (xLabUsesSimplifiedChinese(LocalXLabLanguage.current)) {
        R.drawable.realtime_add_reference
    } else {
        R.drawable.realtime_add_reference_en
    }
    Box(
        modifier = Modifier
            .size(48.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(imageResource),
            contentDescription = xLabText(R.string.realtime_reference_add),
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(7.dp)),
            contentScale = ContentScale.Crop,
        )
    }
}

@Composable
private fun ReferenceCell(
    model: Any,
    title: String,
    selected: Boolean,
    uploadState: ReferenceUploadState,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Color(0xFFFF4F9A) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = model,
            contentDescription = title,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(Color(0xFF303032)),
            contentScale = ContentScale.Crop,
        )
        when (uploadState) {
            ReferenceUploadState.UPLOADING -> ReferenceUploadOverlay(isFailed = false)
            ReferenceUploadState.FAILED -> ReferenceUploadOverlay(isFailed = true)
            ReferenceUploadState.READY -> Unit
        }
    }
}

@Composable
private fun ReferenceUploadOverlay(isFailed: Boolean) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(Color.Black.copy(alpha = if (isFailed) 0.46f else 0.42f)),
        contentAlignment = Alignment.Center,
    ) {
        if (isFailed) {
            Text(
                text = "↻",
                color = Color.White,
                fontSize = 18.sp,
                lineHeight = 18.sp,
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = Color.White,
                strokeWidth = 2.dp,
            )
        }
    }
}

@Composable
private fun MoxControl(active: Boolean, instruction: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .padding(horizontal = 14.dp)
            .offset(y = 10.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = if (active) 0.094f else 0.141f))
            .clickable(enabled = !active, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (active) instruction else xLabText(R.string.realtime_generation_start),
            color = Color.White.copy(alpha = if (active) 0.4f else 0.85f),
            fontSize = if (active) 11.sp else 12.sp,
        )
    }
}

@Composable
private fun PromptControl(
    prompt: String,
    reference: PromptReference?,
    onPromptChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onReferenceClick: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val isReferenceUploading = reference?.uploadState == ReferenceUploadState.UPLOADING
    val canSubmit = prompt.trim().isNotEmpty() && !isReferenceUploading
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .padding(horizontal = 14.dp)
            .offset(y = 10.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF272728))
            .padding(start = 11.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = prompt,
            onValueChange = onPromptChange,
            modifier = Modifier
                .weight(1f)
                .height(40.dp),
            textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = {
                if (canSubmit) onSubmit()
            }),
            decorationBox = { field ->
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    if (prompt.isEmpty()) {
                        Text(
                            text = xLabText(R.string.realtime_prompt_placeholder),
                            color = Color.White.copy(alpha = 0.5f),
                            fontSize = 14.sp,
                        )
                    }
                    field()
                }
            },
        )
        Box(
            modifier = Modifier
                .padding(start = 10.dp)
                .size(28.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f))
                .clickable(enabled = !isReferenceUploading, onClick = onReferenceClick),
            contentAlignment = Alignment.Center,
        ) {
            if (reference != null) {
                AsyncImage(
                    model = reference.uri,
                    contentDescription = xLabText(R.string.realtime_prompt_reference_delete),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Image(
                    painter = painterResource(R.drawable.realtime_prompt_add),
                    contentDescription = xLabText(R.string.realtime_prompt_reference_add),
                    modifier = Modifier.size(12.dp),
                )
            }
            if (isReferenceUploading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = Color.White,
                        strokeWidth = 1.5.dp,
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .padding(start = 8.dp)
                .size(28.dp)
                .clip(CircleShape)
                .background(Color(0xFFFF2E88))
                .graphicsLayer(alpha = if (canSubmit) 1f else 0.2f)
                .clickable(enabled = canSubmit) {
                    focusManager.clearFocus()
                    onSubmit()
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.realtime_prompt_submit),
                contentDescription = xLabText(R.string.realtime_prompt_submit),
                modifier = Modifier.size(width = 11.dp, height = 12.dp),
            )
        }
    }
}

@Composable
private fun AlbumGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        drawRoundRect(
            color = Color.White,
            style = Stroke(1.45.dp.toPx()),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()),
        )
        drawCircle(
            Color.White,
            radius = 1.45.dp.toPx(),
            center = Offset(size.width * 0.72f, size.height * 0.3f),
        )
        val mountains = Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.78f)
            lineTo(size.width * 0.38f, size.height * 0.5f)
            lineTo(size.width * 0.55f, size.height * 0.67f)
            lineTo(size.width * 0.68f, size.height * 0.54f)
            lineTo(size.width * 0.9f, size.height * 0.78f)
        }
        drawPath(
            mountains,
            Color.White,
            style = Stroke(1.45.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}
