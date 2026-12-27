package app.fresence.archtest

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.container.KoScope
import com.lemonappdev.konsist.api.declaration.KoClassDeclaration
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

private object Scopes {
    private val byModule: Map<String, KoScope> by lazy {
        listOf("design", "media", "card", "screens", "androidApp", "desktopApp").associateWith { module ->
            Konsist.scopeFromExternalDirectory(File(moduleDir(module), "src").canonicalPath)
                .also { check(it.files.isNotEmpty()) { "no Kotlin sources in module $module" } }
        }
    }

    private fun scope(vararg modules: String): KoScope = modules
        .map { byModule.getValue(it) }
        .reduce { all, next -> all + next }

    // Read as text: only the text rules look at these modules, and a Konsist parse of them costs seconds.
    private val engine by lazy {
        listOf("model", "core", "demo").flatMap { ktFiles(File(moduleDir(it), "src")) }.map { it.canonicalPath to it.readText() }
    }

    val ui by lazy { scope("design", "media", "card", "screens") }
    val all by lazy { engine + client.files.map { it.path to it.text } }
    val dispatcherModules by lazy { scope("card", "screens", "androidApp") }
    val client by lazy { scope("design", "media", "card", "screens", "androidApp", "desktopApp") }
}

class ArchRulesTest {
    private val uiScope get() = Scopes.ui
    private val clientScope get() = Scopes.client

    private fun ratchet(rule: String, violations: List<String>, ceiling: Int, fix: String) {
        println("arch_rule rule=$rule violations=${violations.size} ceiling=$ceiling")
        violations.forEach { println("arch_violation rule=$rule at=$it") }
        assertTrue(violations.size <= ceiling, "$rule: ${violations.size} violations, ceiling $ceiling; $fix: $violations")
    }

    private fun KoClassDeclaration.at() = "$path:${location.substringAfterLast(':')} $name"

    private fun classesNamed(scope: KoScope, suffix: String) = scope.classes().filter { it.name.endsWith(suffix) && !it.isTestSource() }

    private fun KoClassDeclaration.isTestSource() = path.contains("/src/") && path.substringAfter("/src/").substringBefore('/').endsWith("Test")

    @Test
    fun uiLayersDoNotImportTheCore() {
        val violations = uiScope.files
            .flatMap { file -> file.imports.filter { it.name.startsWith("app.fresence.client.") }.map { "${file.path} ${it.name}" } }
        ratchet("ui_layers_do_not_import_the_core", violations, LAYER_IMPORTS_CEILING, "take the type through :model")
    }

    @Test
    fun featurePackagesDoNotImportAHigherLayer() {
        val mainFiles = uiScope.files.filter { isInModule(it.path, "screens") && isMainSource(it.path) }
        val shellSymbols = mainFiles
            .filter { it.packagee?.name == SHELL_PACKAGE && it.name + ".kt" in SHELL_FILES }
            .flatMap { file ->
                val types = file.classes(includeNested = false) + file.interfaces(includeNested = false) + file.objects(includeNested = false)
                types.map { it.name } + file.functions(includeNested = false).map { it.name } + file.properties(includeNested = false).map { it.name }
            }
            .toSet()
        val violations = mainFiles.flatMap { file ->
            val own = layerOf(file.packagee?.name) ?: return@flatMap emptyList()
            file.imports.filter { imported -> importedLayer(imported.name, shellSymbols).let { it != null && it > own } }.map { "${file.path} ${it.name}" }
        }
        ratchet("feature_packages_do_not_import_a_higher_layer", violations, FEATURE_LAYER_CEILING, "move the symbol to a lower layer or the root package")
    }

    private fun layerOf(pkg: String?): Int? =
        pkg?.takeIf { it.startsWith("$UI_ROOT.") }?.removePrefix("$UI_ROOT.")?.substringBefore('.')?.let(FEATURE_LAYERS::get)

    private fun importedLayer(name: String, shellSymbols: Set<String>): Int? {
        if (!name.startsWith("$UI_ROOT.")) return null
        if (name.startsWith("$SHELL_PACKAGE.")) return if (name.removePrefix("$SHELL_PACKAGE.").substringBefore('.') in shellSymbols) SHELL_LAYER else null
        val first = name.removePrefix("$UI_ROOT.").substringBefore('.')
        return if (first in shellSymbols) SHELL_LAYER else FEATURE_LAYERS[first]
    }

    @Test
    fun everyViewModelHoldsOneUiStateFlow() {
        val violations = classesNamed(uiScope, "ViewModel").filter { it.name != "UiViewModel" }.filter { viewModel ->
            viewModel.properties().count { property ->
                property.type?.let { it.name == "StateFlow" && it.text.contains("UiState") } == true
            } != 1
        }.map { it.at() }
        ratchet("view_model_holds_one_ui_state_flow", violations, 0, "expose one StateFlow of the UiState")
    }

    @Test
    fun uiStatesAreImmutable() {
        val violations = classesNamed(uiScope, "UiState").filter { state -> state.properties().any { it.isVar } }.map { it.at() }
        ratchet("ui_state_is_immutable", violations, 0, "make the UiState properties val")
    }

    @Test
    fun viewModelsDoNotUseComposeState() {
        val violations = classesNamed(uiScope, "ViewModel").filter { it.text.contains("mutableStateOf") }.map { it.at() }
        ratchet("view_model_has_no_mutable_state_of", violations, 0, "keep the state in a MutableStateFlow")
    }

    @Test
    fun noHolderClasses() {
        val violations = classesNamed(clientScope, "Holder").map { it.at() }
        ratchet("no_holder_classes", violations, 0, "make it a UiViewModel")
    }

    @Test
    fun retainIsCalledOnlyInRunnerAndShell() {
        val violations = clientScope.files
            .filter { it.name !in RETAIN_OWNERS && Regex("""\bretain\(""").containsMatchIn(it.text) }
            .map { it.path }
        ratchet("retain_only_in_runner_and_shell", violations, 0, "go through viewModelOf")
    }

    @Test
    fun noScreenFliesMediaThroughSharedElements() {
        val violations = clientScope.files
            .filter { isMainSource(it.path) && SHARED_ELEMENT.containsMatchIn(SourceScan.blank(it.text)) }
            .map { it.path }
        ratchet("no_shared_elements", violations, 0, "fly media through rememberMediaViewing and mediaSlot")
    }

    @Test
    fun aPhaseHasNoBooleanFlagBesideIt() {
        val violations = uiScope.files
            .filter { file -> PHASE.containsMatchIn(file.text) && BOOLEAN_STATE.containsMatchIn(file.text) }
            .map { it.path }
        ratchet("no_boolean_flag_beside_a_phase", violations, PHASE_FLAG_CEILING, "carry the flag in the phase")
    }

    @Test
    fun uiAndCardDoNotCreateCoroutineScopes() {
        val violations = uiScope.files
            .filter { isInModule(it.path, "screens") || isInModule(it.path, "card") }
            .filter { !it.path.contains("Test/") && Regex("""(?<![\w.])CoroutineScope\(""").containsMatchIn(it.text) }
            .map { it.path }
        ratchet("ui_and_card_do_not_create_coroutine_scopes", violations, COROUTINE_SCOPE_CEILING, "use rememberCoroutineScope or a named owner")
    }

    @Test
    fun noElseBranchOverASealedType() {
        val sealed = SourceScan.sealedFamily(Scopes.all.map { it.second })
        val violations = uiScope.files.filter { isMainSource(it.path) }
            .flatMap { file -> SourceScan.elseOverSealed(file.text, sealed).map { "${file.path}:$it" } }
        ratchet("no_else_branch_over_a_sealed_type", violations, SEALED_ELSE_CEILING, "list every case so a new one fails to compile")
    }

    @Test
    fun noTopLevelVar() {
        val violations = uiScope.properties().filter { it.isTopLevel && it.isVar && isMainSource(it.path) }.map { "${it.path} ${it.name}" }
        ratchet("no_top_level_var", violations, 0, "hold the value in an owner")
    }

    @Test
    fun noMutableObjectState() {
        val violations = uiScope.objects().filter { isMainSource(it.path) }
            .flatMap { obj -> obj.properties(includeNested = false).filter { it.isVar }.map { "${it.path} ${obj.name}.${it.name}" } }
        ratchet("no_mutable_object_state", violations, MUTABLE_OBJECT_CEILING, "hold the value in an owner")
    }

    @Test
    fun noStateWriteInComposition() {
        val violations = uiScope.functions().filter { fn -> isMainSource(fn.path) && fn.annotations.any { it.name == "Composable" } }
            .flatMap { fn -> SourceScan.stateWritesInComposition(fn.text).map { "${fn.path} ${fn.name}+${it - 1}" } }
        ratchet("no_state_write_in_composition", violations, COMPOSITION_WRITE_CEILING, "write in an event handler or an effect")
    }

    @Test
    fun dispatchersComeFromANamedOwner() {
        val violations = Scopes.dispatcherModules.files.filter { isMainSource(it.path) && !it.name.endsWith("Dispatchers") }.flatMap { file ->
            val lines = SourceScan.blank(file.text).lines()
            lines.indices.filter { DISPATCHERS.containsMatchIn(lines[it]) }.map { "${file.path}:${it + 1}" }
        }
        ratchet("dispatchers_only_in_a_named_owner", violations, DISPATCHERS_CEILING, "take the dispatcher from a *Dispatchers owner")
    }

    @Test
    fun stringsOutsideCompositionAreLoadedByLoadString() {
        val violations = clientScope.files.filter { isMainSource(it.path) && it.name != "LoadString" }.flatMap { file ->
            val lines = SourceScan.blank(file.text).lines()
            lines.indices.filter { RESOURCE_LOAD.containsMatchIn(lines[it]) }.map { "${file.path}:${it + 1}" }
        }
        ratchet("resource_string_loaded_past_load_string", violations, 0, "call loadString, a suspended getString can freeze the UI thread")
    }

    @Test
    fun playersDecodersImagesAndEncodersAreMadeOnlyByTheLeasePool() {
        val violations = clientScope.files.filter { isMainSource(it.path) && !it.name.startsWith("Leases") }
            .flatMap { file -> SourceScan.pooledConstructions(file.text).map { "${file.path}:$it" } }
        ratchet("pooled_types_constructed_outside_the_lease_pool", violations, 0, "acquire it from the lease pool")
    }

    @Test
    fun runCatchingDoesNotGrow() {
        val sites = Scopes.all.filter { isMainSource(it.first) }.flatMap { (path, source) ->
            val text = SourceScan.blank(source)
            RUN_CATCHING.findAll(text).map { "$path:${SourceScan.lineOf(text, it.range.first)}" }.toList()
        }
        ratchet("run_catching_outside_attempt", sites, RUN_CATCHING_CEILING, "use attempt or catchNonCancel")
    }

    private fun isInModule(path: String, module: String) = path.startsWith(File(moduleDir(module), "src").canonicalPath + File.separator)

    private fun isMainSource(path: String): Boolean {
        val sourceSet = path.substringAfter("/src/", "").substringBefore('/')
        return sourceSet.isNotEmpty() && !sourceSet.contains("test", ignoreCase = true) && sourceSet !in TOOLING_SOURCE_SETS
    }

    private fun plainFunctions() = uiScope.functions().filter { fn -> fn.annotations.none { it.name == "Composable" } && !fn.path.contains("Test/") }

    @Test
    fun plainFunctionsStayWithinTheLineLimit() {
        val violations = plainFunctions().filter { it.text.lines().size > PLAIN_FUNCTION_LINES }.map { "${it.path} ${it.name}" }
        ratchet("plain_function_over_40_lines", violations, PLAIN_LINES_CEILING, "split the function")
    }

    @Test
    fun plainFunctionsStayWithinTheParameterLimit() {
        val violations = plainFunctions().filter { it.parameters.size > PLAIN_FUNCTION_PARAMETERS }.map { "${it.path} ${it.name}" }
        ratchet("plain_function_over_8_parameters", violations, PLAIN_PARAMETERS_CEILING, "group the parameters into a type")
    }

    private companion object {
        val DISPATCHERS = Regex("""(?<![A-Za-z])Dispatchers\.""")
        val RESOURCE_LOAD = Regex("""\bcompose\.resources\.(getString|getPluralString|getStringArray)\b""")
        val TOOLING_SOURCE_SETS = setOf("frameProbe", "twitchy", "fakes", "snapshot", "render", "audit")
        val PHASE = Regex("""\b\w+Phase\b""")
        val BOOLEAN_STATE = Regex("""mutableStateOf(<Boolean>)?\((true|false)\)""")
        val RETAIN_OWNERS = setOf("Runner", "Shell")
        val SHARED_ELEMENT = Regex("""\b(sharedElement|sharedBounds|SharedTransitionLayout|SharedTransitionScope|rememberSharedContentState)\b""")
        const val PLAIN_FUNCTION_LINES = 40
        const val PLAIN_FUNCTION_PARAMETERS = 8
        val RUN_CATCHING = Regex("""(?<![\w.])runCatching\b""")
        const val RUN_CATCHING_CEILING = 65
        const val LAYER_IMPORTS_CEILING = 3
        const val FEATURE_LAYER_CEILING = 1
        const val UI_ROOT = "app.fresence.ui"
        const val SHELL_PACKAGE = "app.fresence.ui.app"
        const val SHELL_LAYER = 4
        val SHELL_FILES = setOf("AppGraph.kt", "Shell.kt", "PageStack.kt", "AppState.kt", "HomeRoute.kt")
        val FEATURE_LAYERS = mapOf(
            "model" to 0, "demo" to 0,
            "room" to 1, "rooms" to 1, "media" to 1, "connection" to 1, "status" to 1, "season" to 1, "onboarding" to 1,
            "settings" to 2, "energy" to 2, "security" to 2, "story" to 2,
            "editor" to 3,
        )
        const val PHASE_FLAG_CEILING = 17
        const val COROUTINE_SCOPE_CEILING = 5
        const val SEALED_ELSE_CEILING = 49
        const val MUTABLE_OBJECT_CEILING = 3
        const val COMPOSITION_WRITE_CEILING = 7
        const val DISPATCHERS_CEILING = 50
        const val PLAIN_LINES_CEILING = 27
        const val PLAIN_PARAMETERS_CEILING = 10
    }
}
