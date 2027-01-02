package com.sara.assistant.connectors

/**
 * AIRA Brain 2.0 — PART 03: Unified Platform-Neutral Connector & Social Media Brain Contracts.
 */
enum class ConnectionStatus(val label: String) {
    CONNECTED("CONNECTED"),
    NOT_CONNECTED("NOT_CONNECTED"),
    AUTHORIZATION_REQUIRED("AUTHORIZATION_REQUIRED"),
    PERMISSION_REQUIRED("PERMISSION_REQUIRED"),
    APP_REVIEW_REQUIRED("APP_REVIEW_REQUIRED"),
    TOKEN_EXPIRED("TOKEN_EXPIRED"),
    NOT_SUPPORTED("NOT_SUPPORTED"),
    TEMPORARILY_UNAVAILABLE("TEMPORARILY_UNAVAILABLE"),
    NOT_CONFIGURED("NOT_CONFIGURED")
}

enum class ConnectorProvider(val label: String) {
    GOOGLE("Google Account"),
    YOUTUBE("YouTube"),
    FACEBOOK("Facebook Pages"),
    INSTAGRAM("Instagram"),
    TIKTOK("TikTok"),
    WORKSTATION_LOCAL("Local Workstation"),
    WORKSTATION_REMOTE("Remote Cloud Workstation"),
    RESEARCH_GROUNDING("Google Search Grounding")
}

data class ConnectedAccount(
    val provider: ConnectorProvider,
    val status: ConnectionStatus,
    val accountName: String = "",
    val accountId: String = "",
    val grantedScopes: List<String> = emptyList(),
    val missingScopes: List<String> = emptyList(),
    val note: String = "",
    val lastValidatedAt: Long = 0L
)

data class ConnectorResult(
    val ok: Boolean,
    val provider: ConnectorProvider,
    val status: ConnectionStatus,
    val message: String,
    val data: String = ""
)

data class SocialMediaContent(
    val title: String,
    val description: String,
    val hashtags: List<String> = emptyList(),
    val mediaPath: String = "",
    val isVideo: Boolean = true,
    val privacy: String = "private"
)

data class PlatformPublishPlan(
    val provider: ConnectorProvider,
    val ready: Boolean,
    val caption: String,
    val blocker: String = ""
)

data class PlatformPublishResult(
    val provider: ConnectorProvider,
    val ok: Boolean,
    val status: ConnectionStatus,
    val detail: String
)

/** Prepares independent multi-platform publishing plans without faking combined success. */
object SocialMediaOrchestrator {
    fun preparePlan(
        content: SocialMediaContent,
        accounts: List<ConnectedAccount>,
        targets: List<ConnectorProvider>
    ): List<PlatformPublishPlan> {
        val byProv = accounts.associateBy { it.provider }
        return targets.map { prov ->
            val acc = byProv[prov]
            val tags = content.hashtags.take(
                when (prov) {
                    ConnectorProvider.YOUTUBE -> 15
                    ConnectorProvider.INSTAGRAM -> 20
                    ConnectorProvider.TIKTOK -> 8
                    else -> 10
                }
            ).joinToString(" ") { if (it.startsWith("#")) it else "#$it" }
            val caption = listOf(content.title.trim(), content.description.trim(), tags)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
                .take(
                    when (prov) {
                        ConnectorProvider.TIKTOK -> 2200
                        ConnectorProvider.INSTAGRAM -> 2200
                        ConnectorProvider.YOUTUBE -> 5000
                        else -> 3000
                    }
                )
            val blocker = when {
                acc == null -> "Account entry missing"
                acc.status == ConnectionStatus.APP_REVIEW_REQUIRED && prov == ConnectorProvider.TIKTOK ->
                    "TikTok Direct Post requires App Review; Draft Upload available when authorized."
                acc.status != ConnectionStatus.CONNECTED ->
                    "${prov.label} is ${acc.status.label}. Connect in Connections Hub first."
                content.title.isBlank() && content.description.isBlank() ->
                    "Title or description is empty"
                prov == ConnectorProvider.INSTAGRAM && content.mediaPath.isBlank() ->
                    "Instagram publishing requires a valid image/video media URL or file"
                else -> ""
            }
            PlatformPublishPlan(
                provider = prov,
                ready = blocker.isEmpty(),
                caption = caption,
                blocker = blocker
            )
        }
    }

    fun formatPlanText(plans: List<PlatformPublishPlan>): String =
        plans.joinToString("\n") { p ->
            if (p.ready) "• ${p.provider.label}: READY (approval required before publishing)"
            else "• ${p.provider.label}: BLOCKED — ${p.blocker}"
        }
}
