package app.fresence.ui.settings

import app.fresence.model.IQAIR
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.integrations_air_hint
import app.fresence.ui.resources.integrations_air_rejected
import app.fresence.ui.resources.integrations_air_step_create
import app.fresence.ui.resources.integrations_air_step_sign_in
import app.fresence.ui.resources.integrations_step_copy
import org.jetbrains.compose.resources.StringResource

class IntegrationProvider(
    val id: String,
    val name: String,
    val icon: String,
    val hint: StringResource,
    val keyUrl: String,
    val steps: List<StringResource>,
    val rejected: StringResource,
)

val IntegrationProviders = listOf(
    IntegrationProvider(
        IQAIR,
        "IQAir",
        "air",
        Res.string.integrations_air_hint,
        "https://dashboard.iqair.com/personal/api-keys",
        listOf(Res.string.integrations_air_step_sign_in, Res.string.integrations_air_step_create, Res.string.integrations_step_copy),
        Res.string.integrations_air_rejected,
    ),
)

fun integrationProvider(id: String): IntegrationProvider? = IntegrationProviders.firstOrNull { it.id == id }

fun providerName(id: String): String = integrationProvider(id)?.name ?: id
