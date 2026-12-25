package app.fresence.ui.settings

import app.fresence.model.IQAIR
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.integrations_air_hint
import org.jetbrains.compose.resources.StringResource

class IntegrationProvider(val id: String, val name: String, val icon: String, val hint: StringResource, val keyUrl: String)

val IntegrationProviders = listOf(
    IntegrationProvider(IQAIR, "IQAir", "air", Res.string.integrations_air_hint, "https://www.iqair.com/dashboard/api"),
)

fun integrationProvider(id: String): IntegrationProvider? = IntegrationProviders.firstOrNull { it.id == id }

fun providerName(id: String): String = integrationProvider(id)?.name ?: id
