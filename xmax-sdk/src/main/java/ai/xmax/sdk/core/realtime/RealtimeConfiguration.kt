//
//  RealtimeConfiguration.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

/**
 * The model, RTC provider, and adaptive quality settings for a realtime manager.
 *
 * Without valid history, adaptive connections start at L2. When adaptation is disabled, each connection starts at L1
 * without reading or updating quality history. Manual changes remain available.
 *
 * @property model The built-in model whose settings are used locally.
 * @property isAdaptiveQualityEnabled Whether uplink and downlink quality levels adapt automatically.
 * @property provider The requested RTC provider; null lets the service select it for each new session.
 * @property requestedModelId The original identifier sent to the server when opening a session.
 */
@ConsistentCopyVisibility
public data class RealtimeConfiguration private constructor(
    public val model: RealtimeModel,
    public val isAdaptiveQualityEnabled: Boolean,
    public val provider: RtcProvider?,
    internal val requestedModelId: String,
) {
    init {
        if (requestedModelId.isBlank()) {
            throw XmaxError(XmaxErrorCode.INVALID_CONFIGURATION, "Model ID must not be blank")
        }
    }

    /**
     * Creates a configuration for a built-in model.
     *
     * @param model The built-in model to request; defaults to X2.1.
     * @param isAdaptiveQualityEnabled Whether to adapt quality automatically; defaults to true.
     * @param provider The requested RTC provider; null lets the service select it.
     */
    @JvmOverloads
    public constructor(
        model: RealtimeModel = RealtimeModel.X2_1,
        isAdaptiveQualityEnabled: Boolean = true,
        provider: RtcProvider? = null,
    ) : this(model, isAdaptiveQualityEnabled, provider, model.id)

    /**
     * Creates a configuration using a model identifier supplied by the app.
     *
     * @param model The identifier sent to the service. Unknown identifiers use X2.1 media settings locally.
     * @param isAdaptiveQualityEnabled Whether to adapt quality automatically; defaults to true.
     * @param provider The requested RTC provider; null lets the service select it.
     * @throws XmaxError If [model] is blank.
     */
    @JvmOverloads
    public constructor(
        model: String,
        isAdaptiveQualityEnabled: Boolean = true,
        provider: RtcProvider? = null,
    ) : this(
        RealtimeModel.entries.firstOrNull { it.id == model } ?: RealtimeModel.X2_1,
        isAdaptiveQualityEnabled,
        provider,
        model,
    )

    /**
     * Whether the requested model uses RTC retries and HTTP relay for generation commands.
     */
    internal val redundantSignalingEnabled: Boolean
        get() = model.id == requestedModelId && model.redundantSignalingEnabled

    /**
     * Copies this configuration, preserving the requested model when omitted.
     *
     * @param model A built-in model to request, or null to retain the current identifier.
     * @param isAdaptiveQualityEnabled Whether to adapt quality automatically.
     * @param provider The requested RTC provider; null lets the service select it.
     * @return A configuration with the requested changes.
     */
    public fun copy(
        model: RealtimeModel? = null,
        isAdaptiveQualityEnabled: Boolean = this.isAdaptiveQualityEnabled,
        provider: RtcProvider? = this.provider,
    ): RealtimeConfiguration = RealtimeConfiguration(
        model = model ?: this.model,
        isAdaptiveQualityEnabled = isAdaptiveQualityEnabled,
        provider = provider,
        requestedModelId = model?.id ?: requestedModelId,
    )

    /**
     * Copies this configuration with a new model identifier.
     *
     * @param model The identifier sent to the service. Unknown identifiers use X2.1 media settings locally.
     * @param isAdaptiveQualityEnabled Whether to adapt quality automatically.
     * @param provider The requested RTC provider; null lets the service select it.
     * @return A configuration with the requested changes.
     * @throws XmaxError If [model] is blank.
     */
    public fun copy(
        model: String,
        isAdaptiveQualityEnabled: Boolean = this.isAdaptiveQualityEnabled,
        provider: RtcProvider? = this.provider,
    ): RealtimeConfiguration = RealtimeConfiguration(model, isAdaptiveQualityEnabled, provider)
}
