//
//  FeedScreen.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlfeed

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.XmaxSdk
import ai.xmax.sdk.XmaxClient
import ai.xmax.sdk.XmaxConfiguration
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xmax.xlab.BuildConfig
import com.xmax.xlab.R
import com.xmax.xlab.XLabLanguage
import com.xmax.xlab.xLabStringResource
import com.xmax.xlab.xLabEnvironment

internal enum class XLabFeedAction {
    API_KEYS,
    CAMERA,
    VIDEO,
    IMAGE,
    EXTERNAL_VIDEO,
    TRAJECTORY,
    STORAGE,
    FRAME_ALIGNMENT,
}

private val Mint = Color(0xFF8EF0C8)
private val VideoBlue = Color(0xFF78A9FF)
private val ImagePurple = Color(0xFFC9A3FF)
private val TrajectoryPink = Color(0xFFFF8FD8)
private val StorageOrange = Color(0xFFF5B86C)
private val PrimaryText = Color(0xFFF4F7FB)
private val SecondaryText = Color(0xFF8E9AA9)

private data class PipelineUiModel(
    val sequence: String,
    val modeId: String,
    val color: Color,
    @param:StringRes val titleResource: Int,
    @param:StringRes val subtitleResource: Int,
    val capability: String,
    val action: XLabFeedAction,
)

private data class FeatureUiModel(
    val categoryLabel: String,
    val watermark: String,
    val color: Color,
    val iconLabel: String,
    @param:StringRes val titleResource: Int,
    @param:StringRes val subtitleResource: Int,
    val tags: List<String>,
    val highlightedTag: String,
    val action: XLabFeedAction,
)

private val pipelines = listOf(
    PipelineUiModel(
        sequence = "01",
        modeId = "MODE_01 / CAMERA",
        color = Mint,
        titleResource = R.string.feed_camera_title,
        subtitleResource = R.string.feed_camera_subtitle,
        capability = "createLocalCameraStream(camera = …)",
        action = XLabFeedAction.CAMERA,
    ),
    PipelineUiModel(
        sequence = "02",
        modeId = "MODE_02 / VIDEO.FILE",
        color = VideoBlue,
        titleResource = R.string.feed_video_title,
        subtitleResource = R.string.feed_video_subtitle,
        capability = "createLocalVideoStream()",
        action = XLabFeedAction.VIDEO,
    ),
    PipelineUiModel(
        sequence = "03",
        modeId = "MODE_03 / IMAGE.FILE",
        color = ImagePurple,
        titleResource = R.string.feed_image_title,
        subtitleResource = R.string.feed_image_subtitle,
        capability = "createLocalImageStream()",
        action = XLabFeedAction.IMAGE,
    ),
)

private val features = listOf(
    FeatureUiModel(
        categoryLabel = "SDK MEDIA / EXTERNAL",
        watermark = "PCM",
        color = Mint,
        iconLabel = "EXTERNAL",
        titleResource = R.string.feed_external_title,
        subtitleResource = R.string.feed_external_subtitle,
        tags = listOf("EXTERNAL SOURCE", "VIDEO", "PCM AUDIO"),
        highlightedTag = "EXTERNAL SOURCE",
        action = XLabFeedAction.EXTERNAL_VIDEO,
    ),
    FeatureUiModel(
        categoryLabel = "SDK RENDERING / TRAJECTORY",
        watermark = "FX",
        color = TrajectoryPink,
        iconLabel = "RENDER",
        titleResource = R.string.feed_render_title,
        subtitleResource = R.string.feed_render_subtitle,
        tags = listOf("CANVAS", "MULTI-TOUCH", "CUSTOM EFFECT"),
        highlightedTag = "CUSTOM EFFECT",
        action = XLabFeedAction.TRAJECTORY,
    ),
    FeatureUiModel(
        categoryLabel = "SDK SERVICE / STORAGE",
        watermark = "URL",
        color = StorageOrange,
        iconLabel = "UPLOAD",
        titleResource = R.string.feed_storage_title,
        subtitleResource = R.string.feed_storage_subtitle,
        tags = listOf("IMAGE", "VIDEO", "REMOTE URL"),
        highlightedTag = "REMOTE URL",
        action = XLabFeedAction.STORAGE,
    ),
    FeatureUiModel(
        categoryLabel = "RTC / AGORA",
        watermark = "SEI",
        color = VideoBlue,
        iconLabel = "SYNC",
        titleResource = R.string.feed_frame_alignment_title,
        subtitleResource = R.string.feed_frame_alignment_subtitle,
        tags = listOf("taskId", "frameId"),
        highlightedTag = "frameId",
        action = XLabFeedAction.FRAME_ALIGNMENT,
    ),
)

@Composable
internal fun FeedScreen(
    apiKey: String,
    language: XLabLanguage,
    selectedModel: RealtimeModel,
    selectedProvider: RtcProvider?,
    scrollState: ScrollState,
    isVisible: Boolean = true,
    onApiKeyChange: (String) -> Unit,
    onLanguageChange: (XLabLanguage) -> Unit,
    onModelChange: (RealtimeModel) -> Unit,
    onProviderChange: (RtcProvider?) -> Unit,
    onAction: (XLabFeedAction) -> Unit,
) {
    val key = apiKey.trim()
    val environment = xLabEnvironment(language)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var creditBalance by remember(key, environment) { mutableStateOf(CreditBalanceState()) }
    LaunchedEffect(key, environment, lifecycle, isVisible) {
        if (key.isEmpty() || !isVisible) return@LaunchedEffect

        val client = XmaxClient(XmaxConfiguration(
            apiKey = key,
            environment = environment,
        ))
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            pollCreditBalance(
                initialBalance = creditBalance.balance,
                fetchBalance = { client.getCreditBalance().currentBalance },
                onUpdate = { creditBalance = it },
            )
        }
    }

    CompositionLocalProvider(LocalTextStyle provides TextStyle.Default) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF0C121B),
                            Color(0xFF070A0F),
                            Color(0xFF090D13),
                        ),
                        start = Offset.Zero,
                        end = Offset(850f, 1500f),
                    ),
                ),
        ) {
            AmbientGlow(
                color = Color(0xFF4B7BFF),
                size = 260.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 135.dp, y = (-55).dp),
            )
            AmbientGlow(
                color = Color(0xFF4DF0B5),
                size = 220.dp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-145).dp, y = 330.dp),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(start = 18.dp, top = 20.dp, end = 18.dp, bottom = 32.dp),
            ) {
                BrandHeader(
                    language = language,
                    onLanguageChange = onLanguageChange,
                )
                HeroCard(
                    language = language,
                    modifier = Modifier.padding(top = 34.dp),
                )
                RuntimeMetrics(
                    language = language,
                    modifier = Modifier.padding(top = 12.dp),
                )
                ModelRegistryCard(
                    apiKey = apiKey,
                    creditBalance = creditBalance,
                    language = language,
                    selectedModel = selectedModel,
                    selectedProvider = selectedProvider,
                    onApiKeyChange = onApiKeyChange,
                    onModelChange = onModelChange,
                    onProviderChange = onProviderChange,
                    onApiKeyLinkClick = { onAction(XLabFeedAction.API_KEYS) },
                    modifier = Modifier.padding(top = 14.dp),
                )

                SectionHeader(
                    title = xLabStringResource(R.string.feed_pipelines, language),
                    subtitle = xLabStringResource(R.string.feed_input, language),
                    modifier = Modifier.padding(top = 30.dp, bottom = 14.dp),
                )
                pipelines.forEachIndexed { index, pipeline ->
                    PipelineCard(
                        model = pipeline,
                        language = language,
                        onOpen = { onAction(pipeline.action) },
                        modifier = if (index == 0) Modifier else Modifier.padding(top = 14.dp),
                    )
                }

                SectionHeader(
                    title = xLabStringResource(R.string.feed_features, language),
                    subtitle = xLabStringResource(R.string.feed_examples, language),
                    modifier = Modifier.padding(top = 30.dp, bottom = 14.dp),
                )
                features.forEachIndexed { index, feature ->
                    FeatureCard(
                        model = feature,
                        language = language,
                        onOpen = { onAction(feature.action) },
                        modifier = if (index == 0) Modifier else Modifier.padding(top = 14.dp),
                    )
                }
                Footer(modifier = Modifier.padding(top = 10.dp))
            }
        }
    }
}

@Composable
private fun AmbientGlow(color: Color, size: Dp, modifier: Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .blur(70.dp)
            .background(color.copy(alpha = 0.14f), CircleShape),
    )
}

@Composable
private fun BrandHeader(
    language: XLabLanguage,
    onLanguageChange: (XLabLanguage) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            XmaxMark()
            Column(modifier = Modifier.padding(start = 11.dp)) {
                Text(
                    text = "XMAXSDK",
                    color = Color(0xFFF2F4F7),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.8.sp,
                )
                Text(
                    text = "EXAMPLE / ANDROID",
                    modifier = Modifier.padding(top = 3.dp),
                    color = Color.White.copy(alpha = 0.38f),
                    fontSize = 8.sp,
                    letterSpacing = 1.sp,
                )
            }
        }
        ConsoleTag(label = "v${XmaxSdk.VERSION.substringBefore('-')}")
        LanguageButton(
            language = language,
            onLanguageChange = onLanguageChange,
        )
    }
}

@Composable
private fun LanguageButton(
    language: XLabLanguage,
    onLanguageChange: (XLabLanguage) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val menuTitle = xLabStringResource(R.string.language_menu, language)

    Box {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clickable(onClick = { expanded = true })
                .semantics {
                    contentDescription = menuTitle
                },
            contentAlignment = Alignment.Center,
        ) {
            GlobeGlyph(
                color = Mint,
                modifier = Modifier.size(20.dp),
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            XLabLanguage.entries.forEach { option ->
                val title = when (option) {
                    XLabLanguage.SYSTEM -> xLabStringResource(R.string.language_system, language)
                    XLabLanguage.SIMPLIFIED_CHINESE -> {
                        xLabStringResource(R.string.language_simplified_chinese, language)
                    }
                    XLabLanguage.ENGLISH -> xLabStringResource(R.string.language_english, language)
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            text = title,
                            color = PrimaryText,
                            fontSize = 14.sp,
                        )
                    },
                    trailingIcon = {
                        if (option == language) {
                            Text(
                                text = "✓",
                                color = Mint,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onLanguageChange(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun GlobeGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
        val inset = 2.dp.toPx()
        val globeSize = androidx.compose.ui.geometry.Size(
            width = size.width - inset * 2,
            height = size.height - inset * 2,
        )
        drawOval(
            color = color,
            topLeft = Offset(inset, inset),
            size = globeSize,
            style = stroke,
        )
        drawOval(
            color = color,
            topLeft = Offset(size.width * 0.32f, inset),
            size = androidx.compose.ui.geometry.Size(size.width * 0.36f, globeSize.height),
            style = stroke,
        )
        drawLine(
            color = color,
            start = Offset(inset, size.height / 2f),
            end = Offset(size.width - inset, size.height / 2f),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun XmaxMark() {
    Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(25.dp)
                .rotate(45f)
                .background(
                    Brush.linearGradient(listOf(Mint, Color(0xFF6495FF))),
                    RoundedCornerShape(8.dp),
                ),
        )
        Text(
            text = "X",
            color = Color(0xFF07110D),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ConsoleTag(
    label: String,
    color: Color = Mint,
    background: Color = Mint.copy(alpha = 0.086f),
) {
    Box(
        modifier = Modifier
            .height(26.dp)
            .background(background, RoundedCornerShape(13.dp))
            .border(1.dp, Color.White.copy(alpha = 0.19f), RoundedCornerShape(13.dp))
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun HeroCard(
    language: XLabLanguage,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(24.dp, RoundedCornerShape(20.dp), ambientColor = Color.Black)
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.linearGradient(listOf(Color(0xE0141D28), Color(0xD00C1118))),
            )
            .border(1.dp, Color.White.copy(alpha = 0.125f), RoundedCornerShape(20.dp)),
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .align(Alignment.BottomEnd)
                .offset(x = 36.dp, y = 42.dp)
                .blur(28.dp)
                .background(Color(0xFF6895FF).copy(alpha = 0.08f), CircleShape),
        )
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(22.dp)
                        .height(2.dp)
                        .background(Mint, RoundedCornerShape(1.dp)),
                )
                Text(
                    text = "XMAX PLAYGROUND",
                    modifier = Modifier.padding(start = 7.dp),
                    color = Mint,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                )
            }
            Text(
                text = xLabStringResource(R.string.feed_hero_title, language),
                modifier = Modifier.padding(top = 18.dp),
                color = Color(0xFFF5F7FB),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
            )
            Text(
                text = xLabStringResource(R.string.feed_hero_subtitle, language),
                modifier = Modifier.padding(top = 12.dp),
                color = Color(0xFF91A0B2),
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun RuntimeMetrics(
    language: XLabLanguage,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RuntimeMetric(
            xLabStringResource(R.string.feed_runtime, language),
            "Android",
            Modifier.weight(1f),
        )
        RuntimeMetric(
            xLabStringResource(R.string.feed_os, language),
            "${BuildConfig.MIN_SDK}+",
            Modifier.weight(1f),
        )
        RuntimeMetric(
            xLabStringResource(R.string.feed_latest_model, language),
            RealtimeModel.entries.last().displayName,
            Modifier.weight(1f),
        )
    }
}

@Composable
private fun RuntimeMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .height(66.dp)
            .background(Color(0xB30E141C), RoundedCornerShape(13.dp))
            .border(1.dp, Color.White.copy(alpha = 0.094f), RoundedCornerShape(13.dp))
            .padding(start = 12.dp, top = 12.dp, end = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.38f),
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
        )
        Text(
            text = value,
            modifier = Modifier.padding(top = 7.dp),
            color = Color(0xFFE8EDF5),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ModelRegistryCard(
    apiKey: String,
    creditBalance: CreditBalanceState,
    language: XLabLanguage,
    selectedModel: RealtimeModel,
    selectedProvider: RtcProvider?,
    onApiKeyChange: (String) -> Unit,
    onModelChange: (RealtimeModel) -> Unit,
    onProviderChange: (RtcProvider?) -> Unit,
    onApiKeyLinkClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var apiKeyVisible by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(18.dp, RoundedCornerShape(17.dp), ambientColor = Color.Black)
            .background(
                Brush.linearGradient(listOf(Color(0xE8121B19), Color(0xE80D1218))),
                RoundedCornerShape(17.dp),
            )
            .border(1.dp, Mint.copy(alpha = 0.145f), RoundedCornerShape(17.dp))
            .padding(18.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = xLabStringResource(R.string.feed_model_title, language),
                color = Color(0xFFE9EDF3),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = xLabStringResource(
                    R.string.feed_model_count,
                    language,
                    RealtimeModel.entries.size,
                ),
                color = Color.White.copy(alpha = 0.44f),
                fontSize = 8.sp,
                letterSpacing = 0.8.sp,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp)
                .background(Color(0x42080C12), RoundedCornerShape(12.dp))
                .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(12.dp))
                .padding(start = 10.dp, top = 10.dp, end = 10.dp, bottom = 11.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "API KEY",
                    color = Color(0xFF7E8A9A),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp,
                )
                Spacer(Modifier.weight(1f))
                CreditBalancePill(
                    state = creditBalance,
                    language = language,
                )
            }
            ApiKeyField(
                value = apiKey,
                onValueChange = onApiKeyChange,
                isVisible = apiKeyVisible,
                onToggleVisibility = { apiKeyVisible = !apiKeyVisible },
                visibilityContentDescription = xLabStringResource(
                    if (apiKeyVisible) R.string.feed_api_hide else R.string.feed_api_show,
                    language,
                ),
                language = language,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(modifier = Modifier.padding(top = 7.dp)) {
                Text(
                    text = xLabStringResource(R.string.feed_api_prompt, language),
                    color = Color(0xFF607080).copy(alpha = 0.56f),
                    fontSize = 9.sp,
                )
                Text(
                    text = xLabStringResource(R.string.feed_api_link, language),
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .clickable(onClick = onApiKeyLinkClick),
                    color = Mint.copy(alpha = 0.63f),
                    fontSize = 9.sp,
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
            color = Color.White.copy(alpha = 0.094f),
        )
        RealtimeModel.entries.forEachIndexed { index, model ->
            ModelRow(
                model = model,
                selected = model == selectedModel,
                selectedLabel = xLabStringResource(R.string.feed_selected, language),
                onClick = { onModelChange(model) },
                modifier = if (index == 0) Modifier else Modifier.padding(top = 4.dp),
            )
        }
        RtcProviderMenu(
            language = language,
            selectedProvider = selectedProvider,
            onProviderChange = onProviderChange,
        )
    }
}

@Composable
private fun RtcProviderMenu(
    language: XLabLanguage,
    selectedProvider: RtcProvider?,
    onProviderChange: (RtcProvider?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val autoLabel = xLabStringResource(R.string.feed_rtc_provider_auto, language)
    fun label(provider: RtcProvider?): String = when (provider) {
        null -> autoLabel
        RtcProvider.AGORA -> "Agora"
        RtcProvider.VERTC -> "VeRTC"
        RtcProvider.TRTC -> "TRTC"
    }

    Box(modifier = Modifier.padding(top = 8.dp)) {
        Text(
            text = xLabStringResource(R.string.feed_rtc_provider, language, label(selectedProvider)),
            modifier = Modifier
                .clickable { expanded = true }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            color = Mint,
            fontSize = 12.sp,
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = Color(0xFF1C1C1E),
        ) {
            (listOf(null) + RtcProvider.entries).forEach { provider ->
                DropdownMenuItem(
                    text = { Text(label(provider), color = Color.White) },
                    onClick = {
                        onProviderChange(provider)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun CreditBalancePill(
    state: CreditBalanceState,
    language: XLabLanguage,
) {
    val label = xLabStringResource(R.string.feed_credits, language)
    val failed = xLabStringResource(R.string.feed_credits_refresh_failed, language)
    val unavailable = xLabStringResource(R.string.feed_credits_unavailable, language)
    val value = if (state.balance == null && state.refreshFailed) unavailable else formatCreditBalance(state.balance)
    val description = if (state.refreshFailed) "$label: $value. $failed" else "$label: $value"

    Row(
        modifier = Modifier
            .background(Mint.copy(alpha = 0.07f), RoundedCornerShape(50))
            .border(1.dp, Mint.copy(alpha = 0.14f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            color = SecondaryText,
            fontSize = 10.sp,
        )
        if (state.isLoading && state.balance == null) {
            CircularProgressIndicator(
                modifier = Modifier.size(10.dp),
                color = Mint,
                strokeWidth = 1.dp,
            )
        } else {
            Text(
                text = value,
                color = if (state.refreshFailed) StorageOrange else Mint,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ModelRow(
    model: RealtimeModel,
    selected: Boolean,
    selectedLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(
                if (selected) Mint.copy(alpha = 0.063f) else Color.White.copy(alpha = 0.025f),
                RoundedCornerShape(10.dp),
            )
            .then(
                if (selected) {
                    Modifier.border(1.dp, Mint.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("◆", color = Mint, fontSize = 7.sp)
        Column(modifier = Modifier.padding(start = 10.dp)) {
            Text(
                text = model.displayName,
                color = Color(0xFFF0F2F5),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "RealtimeModel.${model.name}",
                modifier = Modifier.padding(top = 3.dp),
                color = Color.White.copy(alpha = 0.44f),
                fontSize = 8.sp,
            )
        }
        Spacer(Modifier.weight(1f))
        if (selected) {
            ConsoleTag(label = selectedLabel)
        }
    }
}

@Composable
private fun ApiKeyField(
    value: String,
    onValueChange: (String) -> Unit,
    isVisible: Boolean,
    onToggleVisibility: () -> Unit,
    visibilityContentDescription: String,
    language: XLabLanguage,
    modifier: Modifier = Modifier,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(Color(0x66080C12), RoundedCornerShape(10.dp))
            .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(10.dp)),
        textStyle = TextStyle(color = Color(0xFFD6DEE9), fontSize = 10.sp),
        singleLine = true,
        visualTransformation = if (isVisible) VisualTransformation.None else PasswordVisualTransformation(),
        cursorBrush = Brush.verticalGradient(listOf(Mint, Mint)),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            text = xLabStringResource(R.string.feed_api_placeholder, language),
                            color = Color(0xFF607080).copy(alpha = 0.31f),
                            fontSize = 10.sp,
                        )
                    }
                    innerTextField()
                }
                VisibilityGlyph(
                    isVisible = isVisible,
                    modifier = Modifier
                        .size(28.dp)
                        .clickable(onClick = onToggleVisibility)
                        .semantics {
                            contentDescription = visibilityContentDescription
                        }
                        .padding(2.dp),
                )
            }
        },
    )
}

@Composable
private fun VisibilityGlyph(isVisible: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val color = Color(0xFFB8C3D1)
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val eyeRect = Rect(
            left = size.width * 0.1f,
            top = size.height * 0.27f,
            right = size.width * 0.9f,
            bottom = size.height * 0.73f,
        )
        drawOval(color = color, topLeft = eyeRect.topLeft, size = eyeRect.size, style = stroke)
        if (isVisible) {
            drawCircle(color = color, radius = size.minDimension * 0.11f, style = stroke)
        } else {
            drawLine(
                color = color,
                start = Offset(size.width * 0.14f, size.height * 0.14f),
                end = Offset(size.width * 0.86f, size.height * 0.86f),
                strokeWidth = 1.8.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = Color(0xFFC6D0DD),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.1.sp,
        )
        Text(
            text = subtitle,
            modifier = Modifier.padding(top = 5.dp),
            color = Color(0xFF667384),
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun PipelineCard(
    model: PipelineUiModel,
    language: XLabLanguage,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(20.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(listOf(Color(0xF0141B25), Color(0xF00C1118))),
            )
            .border(1.dp, Color.White.copy(alpha = 0.133f), RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen),
    ) {
        Box(
            modifier = Modifier
                .size(112.dp)
                .align(Alignment.TopEnd)
                .offset(x = 38.dp, y = (-46).dp)
                .background(model.color.copy(alpha = 0.1f), CircleShape),
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(70.dp)
                .align(Alignment.CenterStart)
                .background(
                    model.color,
                    RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp),
                ),
        )
        Text(
            text = model.sequence,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 5.dp, end = 17.dp),
            color = Color.White.copy(alpha = 0.031f),
            fontSize = 54.sp,
            fontWeight = FontWeight.Bold,
        )
        Column(modifier = Modifier.padding(start = 18.dp, top = 17.dp, end = 18.dp, bottom = 17.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .shadow(7.dp, CircleShape, ambientColor = model.color)
                        .background(model.color, CircleShape),
                )
                Text(
                    text = model.modeId,
                    modifier = Modifier.padding(start = 8.dp),
                    color = Color(0xFF9AA7B7),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                )
                Spacer(Modifier.weight(1f))
                StatusPill(
                    label = xLabStringResource(R.string.feed_ready, language),
                    color = model.color,
                    withDot = true,
                )
            }
            Text(
                text = xLabStringResource(model.titleResource, language),
                modifier = Modifier.padding(top = 17.dp),
                color = PrimaryText,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = xLabStringResource(model.subtitleResource, language),
                modifier = Modifier.padding(top = 7.dp),
                color = SecondaryText,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 2,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .background(Color(0x66080C12), RoundedCornerShape(10.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.086f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 11.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = model.capability,
                        color = Color(0xFFB8C3D1),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .padding(start = 10.dp)
                        .width(82.dp)
                        .height(36.dp)
                        .shadow(10.dp, RoundedCornerShape(10.dp), ambientColor = Color.Black)
                        .background(model.color, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = xLabStringResource(R.string.feed_run, language),
                        color = Color(0xFF08110E),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPill(label: String, color: Color, withDot: Boolean = false) {
    Row(
        modifier = Modifier
            .height(25.dp)
            .background(Color.White.copy(alpha = 0.047f), RoundedCornerShape(13.dp))
            .border(1.dp, Color.White.copy(alpha = 0.094f), RoundedCornerShape(13.dp))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (withDot) {
            Text("●", color = color, fontSize = 7.sp)
        }
        Text(
            text = label,
            color = color,
            fontSize = if (withDot) 9.sp else 8.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.7.sp,
        )
    }
}

@Composable
private fun FeatureCard(
    model: FeatureUiModel,
    language: XLabLanguage,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(20.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to Color(0xF01C1813),
                        0.72f to Color(0xF00D1117),
                        1f to Color(0xF0151210),
                    ),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.133f), RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen),
    ) {
        Box(
            modifier = Modifier
                .size(126.dp)
                .align(Alignment.TopEnd)
                .offset(x = 40.dp, y = (-52).dp)
                .background(model.color.copy(alpha = 0.09f), CircleShape),
        )
        Text(
            text = model.watermark,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = (-16).dp, y = 9.dp),
            color = Color.White.copy(alpha = 0.031f),
            fontSize = 45.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-2).sp,
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(54.dp)
                .align(Alignment.CenterStart)
                .background(
                    model.color,
                    RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp),
                ),
        )

        Column(modifier = Modifier.padding(start = 18.dp, top = 16.dp, end = 18.dp, bottom = 16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .shadow(7.dp, CircleShape, ambientColor = model.color)
                        .background(model.color, CircleShape),
                )
                Text(
                    text = model.categoryLabel,
                    modifier = Modifier.padding(start = 8.dp),
                    color = Color(0xFFA99A8A),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                )
                Spacer(Modifier.weight(1f))
                StatusPill(
                    label = xLabStringResource(R.string.feed_available, language),
                    color = model.color,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FeatureIcon(model = model)
                Column(modifier = Modifier.weight(1f).padding(start = 13.dp)) {
                    Text(
                        text = xLabStringResource(model.titleResource, language),
                        color = PrimaryText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = xLabStringResource(model.subtitleResource, language),
                        modifier = Modifier.padding(top = 5.dp),
                        color = Color(0xFF81786F),
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .padding(start = 10.dp)
                        .width(58.dp)
                        .height(34.dp)
                        .shadow(10.dp, RoundedCornerShape(10.dp), ambientColor = Color.Black)
                        .background(model.color, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = xLabStringResource(R.string.feed_open, language),
                        color = Color(0xFF08110E),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                model.tags.forEach { tag ->
                    FeatureTag(
                        label = tag,
                        color = model.color,
                        highlighted = tag == model.highlightedTag,
                    )
                }
            }
        }
    }
}

@Composable
private fun FeatureIcon(model: FeatureUiModel) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .background(
                Brush.linearGradient(listOf(model.color.copy(alpha = 0.28f), Color(0xFF101B17))),
                RoundedCornerShape(14.dp),
            )
            .border(1.dp, model.color.copy(alpha = 0.5f), RoundedCornerShape(14.dp)),
    ) {
        val glyphModifier = Modifier
            .size(width = 24.dp, height = 22.dp)
            .align(Alignment.TopCenter)
            .offset(y = 7.dp)
        when (model.action) {
            XLabFeedAction.EXTERNAL_VIDEO -> ExternalCaptureGlyph(model.color, glyphModifier)
            XLabFeedAction.TRAJECTORY -> {
                TrajectoryGlyph(color = model.color, modifier = glyphModifier)
            }
            XLabFeedAction.STORAGE -> StorageGlyph(modifier = glyphModifier)
            XLabFeedAction.FRAME_ALIGNMENT -> FrameAlignmentGlyph(model.color, glyphModifier)
            else -> Unit
        }
        Text(
            text = model.iconLabel,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = 30.dp),
            color = model.color,
            fontSize = 6.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            lineHeight = 7.sp,
        )
    }
}

@Composable
private fun FrameAlignmentGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val radius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.1f, size.height * 0.14f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.8f, size.height * 0.72f),
            cornerRadius = radius,
            style = stroke,
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.55f, size.height * 0.5f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.23f, size.height * 0.22f),
            cornerRadius = radius,
            style = stroke,
        )
    }
}

@Composable
private fun ExternalCaptureGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.08f, size.height * 0.22f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.55f, size.height * 0.56f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()),
            style = stroke,
        )
        drawPath(
            path = Path().apply {
                moveTo(size.width * 0.65f, size.height * 0.4f)
                lineTo(size.width * 0.92f, size.height * 0.22f)
                lineTo(size.width * 0.92f, size.height * 0.78f)
                lineTo(size.width * 0.65f, size.height * 0.6f)
                close()
            },
            color = color,
            style = stroke,
        )
    }
}

@Composable
private fun TrajectoryGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val scale = minOf(size.width, size.height) / 64f
        val origin = Offset(
            x = (size.width - 64f * scale) / 2f,
            y = (size.height - 64f * scale) / 2f,
        )
        fun point(x: Float, y: Float): Offset = origin + Offset(x * scale, y * scale)

        val path = Path().apply {
            val start = point(10f, 48f)
            moveTo(start.x, start.y)
            val control1 = point(15f, 34f)
            val control2 = point(23f, 43f)
            val middle = point(29f, 29f)
            cubicTo(
                control1.x,
                control1.y,
                control2.x,
                control2.y,
                middle.x,
                middle.y,
            )
            val control3 = point(34f, 17f)
            val control4 = point(42f, 13f)
            val end = point(52f, 18f)
            cubicTo(
                control3.x,
                control3.y,
                control4.x,
                control4.y,
                end.x,
                end.y,
            )
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = 6f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawCircle(color = color, radius = 5f * scale, center = point(10f, 48f))
        drawCircle(
            color = Color(0xFF211322),
            radius = 8f * scale,
            center = point(52f, 18f),
        )
        drawCircle(
            color = color,
            radius = 8f * scale,
            center = point(52f, 18f),
            style = Stroke(width = 5f * scale),
        )
        drawCircle(color = color, radius = 2.5f * scale, center = point(52f, 18f))
        drawLine(
            color = color,
            start = point(39f, 8f),
            end = point(42f, 4f),
            strokeWidth = 3f * scale,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = point(58f, 31f),
            end = point(61f, 35f),
            strokeWidth = 3f * scale,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun StorageGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val scale = minOf(size.width, size.height) / 64f
        val origin = Offset(
            x = (size.width - 64f * scale) / 2f,
            y = (size.height - 64f * scale) / 2f,
        )
        fun point(x: Float, y: Float): Offset = origin + Offset(x * scale, y * scale)

        val arrow = Path().apply {
            val points = listOf(
                point(32f, 11f),
                point(51f, 29.5f),
                point(45.5f, 35f),
                point(36f, 25.5f),
                point(36f, 53f),
                point(28f, 53f),
                point(28f, 25.5f),
                point(18.5f, 35f),
                point(13f, 29.5f),
            )
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        drawPath(path = arrow, color = Color(0xFFF8C47F))
    }
}

@Composable
private fun FeatureTag(label: String, color: Color, highlighted: Boolean) {
    Box(
        modifier = Modifier
            .height(24.dp)
            .background(
                if (highlighted) Color.White.copy(alpha = 0.07f) else Color(0x65080C12),
                RoundedCornerShape(8.dp),
            )
            .border(1.dp, Color.White.copy(alpha = 0.094f), RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (highlighted) color else Color(0xFFA89A8B),
            fontSize = 7.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

@Composable
private fun Footer(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HorizontalDivider(
            modifier = Modifier.width(36.dp),
            color = Color.White.copy(alpha = 0.094f),
        )
        Text(
            text = "Copyright © 2026 XMAX.AI PTE. LTD. All rights reserved.",
            modifier = Modifier.padding(top = 18.dp),
            color = Color.White.copy(alpha = 0.31f),
            fontSize = 9.sp,
            textAlign = TextAlign.Center,
        )
        Text(
            text = "sdk@xmax.ai",
            modifier = Modifier.padding(top = 7.dp),
            color = Mint.copy(alpha = 0.41f),
            fontSize = 9.sp,
            letterSpacing = 0.4.sp,
            textAlign = TextAlign.Center,
        )
    }
}
