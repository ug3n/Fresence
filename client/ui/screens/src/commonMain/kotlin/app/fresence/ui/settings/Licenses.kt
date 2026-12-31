package app.fresence.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.fresence.card.resources.action_close
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.about_licenses
import app.fresence.ui.resources.licenses_source
import app.fresence.ui.resources.licenses_view
import app.fresence.ui.resources.licenses_website
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalColumnWidth
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.style.LibraryActionBadges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import app.fresence.card.resources.Res as CardRes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun LicensesScreen(platform: Platform, onBack: () -> Unit) {
    val libraries by produceState<Libs?>(null, platform) {
        value = platform.openSourceLicenses()?.let { json -> withContext(Dispatchers.Default) { Libs.Builder().withJson(json).build() } }
    }
    val actions = LibraryActionBadges(
        sponsorEnabled = false,
        source = stringResource(Res.string.licenses_source),
        website = stringResource(Res.string.licenses_website),
        viewLicense = stringResource(Res.string.licenses_view),
    )
    Scaffold(topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.about_licenses)) } }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LibrariesContainer(
                libraries,
                Modifier.widthIn(max = LocalColumnWidth.current).fillMaxWidth(),
                actionLabels = actions,
                licenseDialogConfirmText = stringResource(CardRes.string.action_close),
            )
        }
    }
}
