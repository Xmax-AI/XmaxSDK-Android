//
//  XLabApp.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.XmaxEnvironment
import com.xmax.xlab.modules.xlfeed.XLabFeedAction
import com.xmax.xlab.modules.xlfeed.FeedScreen
import com.xmax.xlab.modules.xlrealtime.RealtimeScreen
import com.xmax.xlab.modules.xlrealtime.RealtimeSource
import com.xmax.xlab.modules.xlrealtime.RealtimeTrajectoryStyle
import com.xmax.xlab.modules.xlstorage.StorageScreen

private enum class XLabDestination {
    FEED,
    REALTIME,
    STORAGE,
    FRAME_ALIGNMENT,
}

private enum class RealtimeMediaKind {
    VIDEO,
    EXTERNAL_VIDEO,
    IMAGE,
}

@Composable
public fun XLabApp() {
    val context = LocalContext.current
    val apiKeyStore = remember { ApiKeyStore(context) }
    val languageStore = remember { XLabLanguageStore(context) }
    val realtimeModelStore = remember { RealtimeModelStore(context) }
    var apiKey by remember { mutableStateOf(apiKeyStore.load()) }
    var language by remember { mutableStateOf(languageStore.load()) }
    var selectedModel by remember { mutableStateOf(realtimeModelStore.load()) }
    var selectedProvider by remember { mutableStateOf<RtcProvider?>(realtimeModelStore.loadProvider()) }
    val environment = xLabEnvironment(language)
    val feedScrollState = rememberScrollState()
    var destination by rememberSaveable { mutableStateOf(XLabDestination.FEED) }
    var realtimeSourceKind by rememberSaveable { mutableStateOf(RealtimeMediaKind.VIDEO) }
    var realtimeMediaUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMediaKind by rememberSaveable { mutableStateOf<RealtimeMediaKind?>(null) }
    var realtimeTrajectoryStyle by rememberSaveable {
        mutableStateOf(RealtimeTrajectoryStyle.SDK_DEFAULT)
    }
    val apiKeyRequiredMessage = xLabStringResource(R.string.feed_api_required, language)
    val apiKeyLinkErrorMessage = xLabStringResource(R.string.feed_api_link_error, language)

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val selectedKind = pendingMediaKind
        pendingMediaKind = null
        if (uri != null && selectedKind != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            realtimeSourceKind = selectedKind
            realtimeMediaUri = uri.toString()
            destination = XLabDestination.REALTIME
        }
    }

    BackHandler(enabled = destination != XLabDestination.FEED) {
        destination = XLabDestination.FEED
    }

    AnimatedContent(
        targetState = destination,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val easing = FastOutSlowInEasing
            if (targetState != XLabDestination.FEED) {
                (slideInHorizontally(tween(340, easing = easing)) { width -> width } +
                    fadeIn(tween(durationMillis = 180, delayMillis = 80))) togetherWith
                    (slideOutHorizontally(tween(340, easing = easing)) { width -> -width / 5 } +
                        fadeOut(tween(180)))
            } else {
                (slideInHorizontally(tween(340, easing = easing)) { width -> -width / 5 } +
                    fadeIn(tween(durationMillis = 180, delayMillis = 80))) togetherWith
                    (slideOutHorizontally(tween(340, easing = easing)) { width -> width } +
                        fadeOut(tween(180)))
            }.using(SizeTransform(clip = true))
        },
        label = "XLab navigation",
    ) { currentDestination ->
        when (currentDestination) {
            XLabDestination.FEED -> FeedScreen(
                apiKey = apiKey,
                language = language,
                selectedModel = selectedModel,
                selectedProvider = selectedProvider,
                scrollState = feedScrollState,
                isVisible = destination == XLabDestination.FEED,
                onApiKeyChange = {
                    apiKey = it
                    apiKeyStore.save(it)
                },
                onLanguageChange = {
                    language = it
                    languageStore.save(it)
                },
                onModelChange = {
                    selectedModel = it
                    realtimeModelStore.save(it)
                },
                onProviderChange = {
                    selectedProvider = it
                    realtimeModelStore.saveProvider(it)
                },
                onAction = action@{ action ->
                    if (action != XLabFeedAction.API_KEYS && apiKey.isBlank()) {
                        Toast.makeText(context, apiKeyRequiredMessage, Toast.LENGTH_SHORT).show()
                        return@action
                    }
                    when (action) {
                        XLabFeedAction.API_KEYS -> {
                            openApiKeyApplicationPage(
                                context = context,
                                environment = environment,
                                errorMessage = apiKeyLinkErrorMessage,
                            )
                        }
                        XLabFeedAction.CAMERA -> {
                            realtimeTrajectoryStyle = RealtimeTrajectoryStyle.SDK_DEFAULT
                            realtimeMediaUri = null
                            destination = XLabDestination.REALTIME
                        }
                        XLabFeedAction.VIDEO,
                        XLabFeedAction.EXTERNAL_VIDEO -> {
                            realtimeTrajectoryStyle = RealtimeTrajectoryStyle.SDK_DEFAULT
                            pendingMediaKind = if (action == XLabFeedAction.EXTERNAL_VIDEO) {
                                RealtimeMediaKind.EXTERNAL_VIDEO
                            } else {
                                RealtimeMediaKind.VIDEO
                            }
                            mediaPicker.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.VideoOnly,
                                ),
                            )
                        }
                        XLabFeedAction.IMAGE -> {
                            realtimeTrajectoryStyle = RealtimeTrajectoryStyle.SDK_DEFAULT
                            pendingMediaKind = RealtimeMediaKind.IMAGE
                            mediaPicker.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        }
                        XLabFeedAction.TRAJECTORY -> {
                            realtimeTrajectoryStyle = RealtimeTrajectoryStyle.XLAB_CUSTOM
                            pendingMediaKind = RealtimeMediaKind.IMAGE
                            mediaPicker.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        }
                        XLabFeedAction.STORAGE -> destination = XLabDestination.STORAGE
                        XLabFeedAction.FRAME_ALIGNMENT -> destination = XLabDestination.FRAME_ALIGNMENT
                    }
                },
            )
            XLabDestination.REALTIME -> CompositionLocalProvider(LocalXLabLanguage provides language) {
                RealtimeScreen(
                    apiKey = apiKey,
                    environment = environment,
                    model = selectedModel,
                    provider = selectedProvider,
                    source = realtimeMediaUri?.let { uriValue ->
                        when (realtimeSourceKind) {
                            RealtimeMediaKind.VIDEO -> RealtimeSource.Video(Uri.parse(uriValue))
                            RealtimeMediaKind.EXTERNAL_VIDEO -> RealtimeSource.ExternalVideo(Uri.parse(uriValue))
                            RealtimeMediaKind.IMAGE -> RealtimeSource.Image(Uri.parse(uriValue))
                        }
                    } ?: RealtimeSource.Camera,
                    trajectoryStyle = realtimeTrajectoryStyle,
                    onBack = { destination = XLabDestination.FEED },
                )
            }
            XLabDestination.STORAGE -> CompositionLocalProvider(LocalXLabLanguage provides language) {
                StorageScreen(
                    apiKey = apiKey,
                    environment = environment,
                    onBack = { destination = XLabDestination.FEED },
                )
            }
            XLabDestination.FRAME_ALIGNMENT -> CompositionLocalProvider(LocalXLabLanguage provides language) {
                RealtimeScreen(
                    apiKey = apiKey,
                    environment = environment,
                    model = selectedModel,
                    source = RealtimeSource.Camera,
                    provider = RtcProvider.AGORA,
                    alignFrames = true,
                    onBack = { destination = XLabDestination.FEED },
                )
            }
        }
    }
}

private fun openApiKeyApplicationPage(
    context: Context,
    environment: XmaxEnvironment,
    errorMessage: String,
) {
    val address = when (environment) {
        XmaxEnvironment.CHINA -> XMAX_CHINA_API_KEYS_URL
        XmaxEnvironment.GLOBAL -> XMAX_GLOBAL_API_KEYS_URL
    }
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(address))
    runCatching { context.startActivity(intent) }
        .onFailure {
            Toast.makeText(context, errorMessage, Toast.LENGTH_SHORT).show()
        }
}

private const val XMAX_CHINA_API_KEYS_URL = "https://platform.xmaxai.com/api-keys"
private const val XMAX_GLOBAL_API_KEYS_URL = "https://platform.xmax.ai/api-keys"
