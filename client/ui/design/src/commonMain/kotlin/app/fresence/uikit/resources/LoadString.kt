package app.fresence.uikit.resources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringArrayResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getStringArray

// The resource cache hands its lock to a suspended load, and stringResource blocks the UI thread on the same lock: a load that has to
// resume on the UI thread would never release it. Unconfined resumes it on the thread that let the lock go.
suspend fun loadString(resource: StringResource): String = withContext(Dispatchers.Unconfined) { getString(resource) }

suspend fun loadString(resource: StringResource, vararg args: Any): String = withContext(Dispatchers.Unconfined) { getString(resource, *args) }

suspend fun loadPluralString(resource: PluralStringResource, quantity: Int): String =
    withContext(Dispatchers.Unconfined) { getPluralString(resource, quantity) }

suspend fun loadStringArray(resource: StringArrayResource): List<String> = withContext(Dispatchers.Unconfined) { getStringArray(resource) }
