package com.github.unhappychoice.circleci.v2.request

import com.github.unhappychoice.circleci.LosslessParametersAdapterFactory
import com.github.unhappychoice.circleci.Redacted
import com.github.unhappychoice.circleci.redactedToString
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

@JsonAdapter(TriggerRequestAdapterFactory::class)
data class CreateTriggerRequest(
    @SerializedName("event_source")
    val eventSource: EventSource,
    @SerializedName("event_preset")
    val eventPreset: String? = null,
    @SerializedName("checkout_ref")
    val checkoutRef: String? = null,
    @SerializedName("config_ref")
    val configRef: String? = null,
    @SerializedName("event_name")
    val eventName: String? = null,
    val disabled: Boolean? = null,
    @JsonAdapter(LosslessParametersAdapterFactory::class)
    @Redacted val parameters: Map<String, Any>? = null
) {
    override fun toString() = redactedToString(this)

    init {
        requireValidTrigger()
    }

    internal fun requireValidTrigger() {
        val provider = requireNotNull(eventSource) { "Specify event_source" }.provider
        require(provider == "schedule" || parameters == null) { "Only schedule triggers support parameters" }
        when (provider) {
            "webhook", "schedule" -> {
                require(eventPreset == null) { "Omit event_preset for $provider triggers" }
                require(!eventName.isNullOrBlank()) { "Specify event_name for $provider triggers" }
                require(!checkoutRef.isNullOrBlank()) { "Specify checkout_ref for $provider triggers" }
                require(!configRef.isNullOrBlank()) { "Specify config_ref for $provider triggers" }
            }
            "github_oauth" -> {
                require(eventPreset == "all-pushes" || eventPreset == "only-build-prs") {
                    "Specify all-pushes or only-build-prs as event_preset for github_oauth triggers"
                }
                require(eventName == null) { "Omit event_name for github_oauth triggers" }
                require(checkoutRef == null && configRef == null) { "Omit checkout_ref and config_ref for github_oauth triggers" }
                require(disabled == null) { "Omit disabled for github_oauth triggers" }
            }
            else -> {
                // EventSource only allows github_app and github_server beyond the cases above.
                require(eventName == null) { "Omit event_name for $provider triggers" }
                require(isSupportedTriggerPreset(eventPreset)) { "Unsupported event_preset for $provider triggers" }
            }
        }
    }

    @JsonAdapter(TriggerRequestAdapterFactory::class)
    data class EventSource(
        val provider: String,
        val repo: Repo? = null,
        val webhook: Webhook? = null,
        val schedule: Schedule? = null
    ) {
        init {
            requireValidSource()
        }

        internal fun requireValidSource() {
            requireNotNull(provider) { "Specify provider" }
            require(provider == "webhook" || webhook == null) { "Only webhook triggers support webhook settings" }
            require(provider == "schedule" || schedule == null) { "Only schedule triggers support schedule settings" }
            when (provider) {
                "github_app", "github_server", "github_oauth" ->
                    require(!repo?.externalId.isNullOrBlank()) { "Specify repo.external_id for $provider triggers" }
                "webhook", "schedule" -> require(repo == null) { "Omit repo for $provider triggers" }
                else -> throw IllegalArgumentException("Unsupported trigger provider")
            }
            if (provider == "schedule") {
                require(schedule != null) { "Specify schedule settings for schedule triggers" }
            }
        }

        data class Repo(
            @SerializedName("external_id")
            val externalId: String
        )

        data class Webhook(val sender: String? = null)

        @JsonAdapter(TriggerRequestAdapterFactory::class)
        data class Schedule(
            @SerializedName("cron_expression")
            val cronExpression: String? = null,
            @SerializedName("attribution_actor")
            val attributionActor: String? = null
        ) {
            init {
                requireValidAttributionActor()
            }

            internal fun requireValidAttributionActor() {
                require(attributionActor == null || attributionActor == "current" || attributionActor == "system") {
                    "Unsupported attribution_actor"
                }
            }
        }
    }
}

internal fun isSupportedTriggerPreset(preset: String?) = preset == null || preset in githubPresets

private val githubPresets = setOf(
    "all-pushes", "only-tags", "default-branch-pushes", "only-build-prs", "only-open-prs",
    "only-labeled-prs", "only-merged-prs", "only-ready-for-review-prs", "only-build-pushes-to-non-draft-prs",
    "only-merged-or-closed-prs", "pr-comment-equals-run-ci", "non-draft-pr-opened", "pushes-to-merge-queues"
)
