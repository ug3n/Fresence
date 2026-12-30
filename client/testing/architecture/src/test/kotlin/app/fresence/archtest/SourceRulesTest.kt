package app.fresence.archtest

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceRulesTest {
    @Test
    fun everyHapticEventIsPlayedSomewhere() {
        val declaration = File(moduleDir("design"), "src/commonMain/kotlin/app/fresence/uikit/Haptics.kt")
        val entries = declaration.readText().substringAfter("enum class Haptic(").substringBefore("\n}")
        val names = Regex("""^ {4}([A-Z_]+)\(""", RegexOption.MULTILINE).findAll(entries).map { it.groupValues[1] }.toList()
        assertTrue(names.size > 10, "the entries of Haptic were not found in $declaration")
        val used = (mainSourceFiles() - declaration).flatMap { file ->
            Regex("""\bHaptic\.([A-Z_]+)\b""").findAll(codeLines(file).joinToString("\n")).map { it.groupValues[1] }
        }.toSet()
        assertEquals(emptyList(), names - used, "nothing plays the event: play it where the user needs the answer, or delete it from Haptic")
    }

    @Test
    fun everyCardResolvedWithReadingsSaysWhichLooksAreBehind() {
        val shipped = mainSourceFiles().filterNot { moduleOf(it) == "demo" }
        val calls = shipped.flatMap { file -> callsOf(codeLines(file).joinToString("\n"), "resolveCard").map { file.name to it } }
        assertEquals(emptyList(), listOf("RoomState.kt", "CardOnShow.kt", "WidgetModel.kt") - calls.map { it.first }.toSet())
        val silent = calls.filter { (_, call) -> !call.startsWith("fun ") && "emptyMap()" !in call && "behind = " !in call }
        assertEquals(emptyList(), silent, "this viewer would keep a look that contradicts the readings: pass `behind` of the same card")
    }

    private fun callsOf(text: String, name: String): List<String> = Regex("""(fun )?\b$name\(""").findAll(text).map { match ->
        var depth = 0
        var end = match.range.last
        do {
            depth += when (text[end]) {
                '(' -> 1
                ')' -> -1
                else -> 0
            }
            end++
        } while (depth > 0 && end < text.length)
        text.substring(match.range.first, end)
    }.toList()

    @Test
    fun rule01ClientHasNoLocksOrAtomics() {
        val found = lineMatches(
            newCode() + ktFiles(devreportDir),
            lockOrConcurrentState,
            allowed = { it.name in devreportLocks || it.name in coroutineMutexes || it.name in connectionLocks },
        )
        val cell = lineMatchesText(newCode() + ktFiles(devreportDir), stateFlowCellSetter, allowed = { it.name in stateFlowCells })
        assertRules(
            "rule 1: no locks, atomics or concurrent collections in client.*, model and devreport, change state through StateFlow.update" to found,
            "rule 1: a property setter that writes a MutableStateFlow is a mutable cell, hold state in a flow changed by update" to cell,
        )
    }

    @Test
    fun rule01AllowlistsShrink() {
        val locked = ktFiles(devreportDir).filter { it.name in devreportLocks }
        assertEquals(devreportLocks.size, locked.size, "a listed file moved or went: remove it from devreportLocks")
        val unlocked = locked.filter { lineMatches(listOf(it), lockOrConcurrentState).isEmpty() }
        assertEquals(emptyList(), unlocked, "the file no longer locks, remove it from devreportLocks")
        val connected = ktFiles(clientDir).filter { it.name in connectionLocks }
        assertEquals(connectionLocks.size, connected.size, "a listed file moved or went: remove it from connectionLocks")
        val unconnected = connected.filter { lineMatches(listOf(it), lockOrConcurrentState).isEmpty() }
        assertEquals(emptyList(), unconnected, "the file no longer locks, remove it from connectionLocks")
        val mutexed = ktFiles(clientDir).filter { it.name in coroutineMutexes }
        assertEquals(coroutineMutexes.size, mutexed.size, "a listed file moved or went: remove it from coroutineMutexes")
        val unmutexed = mutexed.filter { lineMatches(listOf(it), lockOrConcurrentState).isEmpty() }
        assertEquals(emptyList(), unmutexed, "the file no longer locks, remove it from coroutineMutexes")
        val cells = ktFiles(clientDir).filter { it.name in stateFlowCells }
        assertEquals(stateFlowCells.size, cells.size, "a listed file moved or went: remove it from stateFlowCells")
        val gone = cells.filter { lineMatchesText(listOf(it), stateFlowCellSetter).isEmpty() }
        assertEquals(emptyList(), gone, "the file no longer has the cell, remove it from stateFlowCells")
    }

    @Test
    fun rule02DispatchersOnlyInCoreDispatchers() {
        val found = lineMatches(newCode(), Regex("""(?<![A-Za-z])Dispatchers\."""), allowed = { it.name == "CoreDispatchers.kt" })
        assertEquals(emptyList(), found, "rule 2: take dispatchers from CoreEnv, Dispatchers. lives in client/CoreDispatchers.kt")
    }

    @Test
    fun rule03ClocksOnlyInCoreClock() {
        val found = lineMatches(newCode(), SourceScan.REAL_CLOCK, allowed = { it.name == "CoreClock.kt" })
        assertEquals(emptyList(), found, "rule 3: take time from CoreEnv.clock, system clocks live in client/CoreClock.kt")
    }

    @Test
    fun rule03TestsOfEveryModuleReadNoRealClock() {
        assertRules(
            "rule 3: no real clock in tests, pass a CoreClock or Clock on virtual time (testScheduler under runTest with " +
                "testDispatcher() of SeededDispatcher.kt) or a fixed Instant" to testClocks.over(),
        )
    }

    @Test
    fun rule03TestClockPinsOnlyShrink() {
        assertEquals(emptyList(), testClocks.under(), "rule 3: the use is gone, lower or delete its pin in testClocksToday")
    }

    @Test
    fun rule04NoRunBlockingInMainSources() {
        val runBlocking = Regex("""\brunBlocking\b""")
        val found = lineMatches(mainSourceFiles(), runBlocking, allowed = { file ->
            (legacyRunBlocking + platformBlockingCallbacks).any { file.unixPath().endsWith(it) }
        })
        assertRules(
            "rule 4: no runBlocking in main sources, suspend or launch in the owner's scope" to found,
            "rule 4: no runBlocking in client tests, only Harness may block" to lineMatches(ktFiles(clientTestDir), runBlocking),
        )
    }

    @Test
    fun rule04LegacyRunBlockingListShrinks() {
        val listed = mainSourceFiles().filter { file -> legacyRunBlocking.any { file.unixPath().endsWith(it) } }
        assertEquals(legacyRunBlocking.size, listed.size, "a listed file moved or went: remove it from legacyRunBlocking")
        val stale = listed.filterNot { file -> lineMatches(listOf(file), Regex("""\brunBlocking\b""")).any { "import " !in it } }
        assertEquals(emptyList(), stale, "rule 4: the file no longer blocks, remove it from legacyRunBlocking")
    }

    @Test
    fun rule05ClientTestsWaitWithoutSleeping() {
        val sleeps = lineMatches(ktFiles(clientTestDir), Regex("""Thread\.sleep"""))
        val delays = ktFiles(clientTestDir).flatMap { file ->
            val lines = codeLines(file)
            val scenario = lines.any { "Harness" in it }
            lines.indices.filter { "delay(" in lines[it] }
                .filterNot { i -> !scenario && lines.subList(0, i).any { "runTest" in it } }
                .map { "${file.path}:${it + 1}: ${lines[it].trim()}" }
        }
        assertRules(
            "rule 5: no Thread.sleep in tests, advance virtual time or awaitModel" to sleeps,
            "rule 5: delay( only inside runTest of unit tests, scenario tests wait with awaitModel" to delays,
        )
    }

    @Test
    fun rule05TestsOfEveryModuleWaitWithoutSleeping() {
        assertRules(
            "rule 5: no Thread.sleep or bare delay in tests, wait for the state itself, or run under runTest with " +
                "testDispatcher() of SeededDispatcher.kt and advance virtual time (mainClock in a Compose test)" to testWaits.over(),
        )
    }

    @Test
    fun rule05TestWaitPinsOnlyShrink() {
        assertEquals(emptyList(), testWaits.under(), "rule 5: the use is gone, lower or delete its pin in testWaitsToday")
    }

    @Test
    fun rule06OwnersTakeTheScopeFromCoreEnv() {
        val found = lineMatches(ktFiles(clientDir), Regex("""\bGlobalScope\b|\bCoroutineScope\("""))
        assertEquals(emptyList(), found, "rule 6: no GlobalScope or CoroutineScope( in client.*, launch in CoreEnv.scope")
    }

    @Test
    fun rule07MutableStateIsPrivateAndStateIsAStateFlow() {
        val mutable = Regex("""\b(val|var)\s+\w+.*(\bMutable(StateFlow|SharedFlow|List|Map|Set)\b|\bmutable(List|Map|Set)Of\b)""")
        val exposed = ktFiles(clientDir).flatMap { file ->
            var topLevel = ""
            codeLines(file).mapIndexedNotNull { i, line ->
                if (line.isNotBlank() && !line[0].isWhitespace() && line[0] !in "})") topLevel = line
                val inFunction = Regex("""\bfun\b""").containsMatchIn(topLevel) && !Regex("""\b(class|object|interface)\b""").containsMatchIn(topLevel)
                val member = indentation(line) <= MEMBER_INDENT && !inFunction
                "${file.path}:${i + 1}: ${line.trim()}".takeIf { member && mutable.containsMatchIn(line) && "private" !in line }
            }
        }
        val notStateFlow = lineMatches(ktFiles(clientDir), Regex("""^\s{0,$MEMBER_INDENT}(override\s+)?val\s+state\b(?!.*StateFlow<)"""))
        assertRules(
            "rule 7: a Mutable* property is private, expose StateFlow" to exposed,
            "rule 7: state is declared as StateFlow<...>" to notStateFlow,
        )
    }

    @Test
    fun rule08NoOwnerExtensionsOutsideTheOwnerFile() {
        val owners = ownerNames.joinToString("|")
        val extension = Regex("""^(?:(?:private|internal|public|inline|suspend|operator|infix)\s+)*fun\s+(?:<[^>]*>\s*)?($owners)\.\w+""")
        val found = ktFiles(clientDir).flatMap { file ->
            val text = file.readText()
            codeLines(file).mapIndexedNotNull { i, line ->
                val owner = extension.find(line)?.groupValues?.get(1) ?: return@mapIndexedNotNull null
                val ownFile = file.name == "$owner.kt"
                val wireType = Regex("""import (?!app\.fresence\.client)[\w.]+\.$owner\b""").containsMatchIn(text)
                "${file.path}:${i + 1}: ${line.trim()}".takeUnless { ownFile || wireType }
            }
        }
        assertEquals(emptyList(), found, "rule 8: no extension on an owner outside its file, split into a collaborator class the owner holds")
    }

    @Test
    fun rule09CancellationIsNeverSwallowed() {
        val suspending = ktFiles(clientDir).flatMap { file ->
            val lines = codeLines(file)
            lines.indices.filter { "runCatching" in lines[it] }
                .filter { i -> lines.subList(0, i + 1).lastOrNull { Regex("""\bfun\b""").containsMatchIn(it) }?.contains("suspend") == true }
                .map { "${file.path}:${it + 1}: ${lines[it].trim()}" }
        }
        val broad = Regex("""catch\s*\(\s*\w+\s*:\s*(Exception|Throwable)\s*\)""")
        val swallowing = ktFiles(clientDir).flatMap { file ->
            val lines = codeLines(file)
            lines.indices.filter { broad.containsMatchIn(lines[it]) }
                .filterNot { i -> lines.subList(0, i).any { "CancellationException" in it } }
                .filterNot { i -> lines.getOrNull(i + 1)?.contains(Regex("""[cC]oroutineContext(\(\))?\.ensureActive\(\)""")) == true }
                .map { "${file.path}:${it + 1}: ${lines[it].trim()}" }
        }
        assertRules(
            "rule 9: no runCatching in suspend code, it swallows CancellationException; use catchNonCancel" to suspending,
            "rule 9: a broad catch needs a CancellationException rethrow before it or ensureActive() after, or use catchNonCancel" to swallowing,
        )
    }

    @Test
    fun rule10LogEventsAndTextsAreLatin() {
        val call = Regex("""\blog\??\.(?:info|warn|error|debug)\(\s*([^,)\n]*)""")
        val event = Regex("""^"[a-z]+(_[a-z0-9]+)+"$""")
        val bad = ktFiles(clientDir).flatMap { file ->
            val text = codeLines(file).joinToString("\n")
            call.findAll(text).map { it.groupValues[1].trim() }.filterNot { event.matches(it) }.map { "${file.path}: log event $it" }.toList()
        }
        assertRules(
            "rule 10: the first argument of a log call is a literal domain_what_happened" to bad,
            "rule 10: no Cyrillic in client.* and app.fresence.model" to lineMatches(newCode(), Regex("[\u0400-\u04FF]")),
        )
    }

    @Test
    fun rule11AgentAndOwnersHaveNoDefaultBodies() {
        val body = Regex("""\bfun\b.*\)\s*(:\s*[\w<>?,. ]+)?\s*(\{|=\s)|\bget\(\)|\bset\(""")
        val default = Regex("""\bfun\b[^)]*=""")
        assertRules(
            "rule 11: Agent declares no default body" to lineMatches(listOf(agentFile), body),
            "rule 11: no default parameter values on Agent and owner functions" to
                lineMatches(listOf(agentFile) + ownerFiles(), default).filterNot { "private" in it || "internal" in it },
        )
    }

    @Test
    fun rule12OwnersTakeIdsAsValueClasses() {
        val rawId = Regex("""\bfun\b.*\(.*\b(room|account|device|media)\w*\s*:\s*(ByteArray|ByteString|String)\b""")
        val found = lineMatches(listOf(agentFile) + ownerFiles(), rawId).filterNot { "private" in it || "internal" in it }
        assertEquals(emptyList(), found, "rule 12: ids are AccountId, DeviceId, RoomId, MediaId, not raw bytes or strings")
    }

    @Test
    fun compositorsAreNamedOnlyUnderTheDesktopLinuxPackage() {
        val compositor = Regex("""(?i:hypr|\bniri|\bkwin|swaymsg|swaysock|wlroots)|\bSway\b""")
        val found = lineMatches(mainSourceFiles(), compositor, allowed = { "/desktop/linux/" in it.unixPath() })
        assertRules("extension points: ask app.fresence.desktop.linux.compositor, a compositor is named only in its own file there" to found)
    }

    @Test
    fun theDesktopAppAsksForItsOsOnlyInHostOs() {
        val osCheck = Regex("""\bisWindows\b|"os\.name"""")
        val found = lineMatches(
            filesOfSets("desktopApp") { !isTestSet(it) },
            osCheck,
            allowed = { it.unixPath().endsWith("/desktop/os/HostOs.kt") },
        )
        assertRules("extension points: ask app.fresence.desktop.os.HostOs or osCapabilities, only HostOs.kt reads the OS name" to found)
    }

    @Test
    fun rule13JsonOnlyInTheCatalog() {
        val json = Regex("""^import kotlinx\.serialization\.json""")
        val externalJson = { file: File -> listOf("/client/catalog/", "/client/tiles/").any { file.unixPath().contains(it) } }
        assertRules(
            "rule 13: kotlinx.serialization.json only in client/catalog for chess.com and feedback, client/tiles for tile.js" to
                lineMatches(ktFiles(clientDir), json, allowed = externalJson),
        )
    }

    @Test
    fun rule14UiTestsDrawPixelsOnlyForACapture() {
        val libraryRunner = Regex("""^import androidx\.compose\.ui\.test\.((v2\.)?run\w*ComposeUiTest|captureToImage)$""")
        val memberCapture = Regex("""\b(Skiko|Desktop)ComposeUiTest\.\(|fun (Skiko|Desktop)ComposeUiTest\.""")
        val construction = Regex("""\b(Skiko|Desktop)ComposeUiTest\(""")
        val nodeCapture = Regex("""\bcaptureToImage\b""")
        val testReceiver = Regex("""\b(Skiko|Desktop)ComposeUiTest\b""")
        val files = ktFiles(*pixelTestDirs)
        val desktopFiles = ktFiles(*desktopPixelTestDirs)
        assertRules(
            "rule 14: UI tests run through the runners and captureToImage in FrameProbe.kt, which draw a frame's pixels only for a capture" to
                lineMatches(files + desktopFiles, libraryRunner),
            "rule 14: a Skiko or Desktop test receiver brings the library's member captureToImage, which reads the blank surface" to
                lineMatches(files, memberCapture, allowed = { it.name == "FrameProbe.kt" }),
            "rule 14: a test built by hand runs its block withoutPixels" to
                lineMatches(files + desktopFiles, construction, allowed = { "withoutPixels {" in it.readText() }),
            "rule 14: desktopApp snapshots capture through captureWindow, a test receiver's member captureToImage reads the blank surface" to
                lineMatches(desktopFiles, nodeCapture, allowed = { "/src/test/" in it.unixPath() && !testReceiver.containsMatchIn(it.readText()) }),
        )
    }

    @Test
    fun rule15CoreUsesTheJvmOnlyInPlatformPackages() {
        val found = ktFiles(coreMainDir).filter { file ->
            val path = file.relativeTo(coreMainDir).invariantSeparatorsPath
            path !in jvmBoundToday && platformPackages.none(path::startsWith) && usesTheJvm(file)
        }
        assertEquals(emptyList(), found, "rule 15: :core heads to KMP, use kotlin.time, okio or an interface implemented in rpc, store or crypto")
    }

    @Test
    fun rule15JvmBoundListShrinks() {
        val stale = jvmBoundToday.filterNot { path -> File(coreMainDir, path).let { it.isFile && usesTheJvm(it) } }
        assertEquals(emptyList(), stale, "rule 15: the file moved, went or no longer uses the JVM: update or remove it in jvmBoundToday")
    }

    @Test
    fun rule16LaunchedEffectsDeliverAndWriteNothing() {
        assertRules(
            "rule 16: no send, publish, post or file write inside a LaunchedEffect, the state owner does it when its own " +
                "state changes; a helper composable is no owner" to effectDeliveries.over(),
        )
    }

    @Test
    fun rule16EffectDeliveryPinsOnlyShrink() {
        assertEquals(emptyList(), effectDeliveries.under(), "rule 16: the use is gone, lower or delete its pin in effectDeliveriesToday")
    }

    @Test
    fun rule16FindsADeliveryAndAWriteInsideAnEffect() {
        val source = """
            @Composable
            fun BoxScope.Composer(owner: Owner) {
                LaunchedEffect(owner.draft) {
                    delay(1)
                    owner.publish(owner.draft)
                    file.writeText("publish()")
                    pile.send(PileEvent.Opened) // send()
                }
                Button(onClick = { owner.send() }) {}
                LaunchedEffect(Unit) { if (ready) return@LaunchedEffect else sendNow() }
                SideEffect { owner.publish() }
            }
        """.trimIndent()
        assertEquals(
            listOf(5 to "Composer.publish", 6 to "Composer.writeText", 10 to "Composer.sendNow"),
            SourceScan.effectDeliveries(source).map { it.line to it.name },
        )
        val pinned = PinnedUses(listOf(ModuleSource("ui", "A.kt", source)), SourceScan::effectDeliveries, mapOf("ui" to "A.kt: Composer.publish=1"))
        assertEquals(listOf("A.kt:6", "A.kt:10"), pinned.over().map { it.substringBefore(": ") })
    }

    @Test
    fun rule18ComposablesPassNoReferenceToALocalFunction() {
        val found = mainSourceFiles().flatMap { file ->
            SourceScan.localReferences(file.readText()).map { "${file.unixPath()}:${it.line} ::${it.name}" }
        }
        assertRules("18: references to one local function are equal whatever they captured, pass a lambda" to found)
    }

    @Test
    fun rule18FindsAReferenceToALocalFunctionOnly() {
        val source = """
            fun top() = Unit

            @Composable
            private fun Page(room: Room) {
                fun send() = room.send()
                Button(onClick = ::send)
                Button(onClick = { send() })
                Button(onClick = ::top)
                Button(onClick = room::send)
                room.photo?.let(::send)
            }
        """.trimIndent()
        assertEquals(listOf(SourceScan.Use(6, "send")), SourceScan.localReferences(source))
    }

    @Test
    fun rule17CoreNamesNoJvmOnlySqliteException() {
        assertRules(
            "rule 17: the Android artifact of androidx.sqlite has no SQLiteException, a catch of it matches nothing there, " +
                "catch RuntimeException" to lineMatches(coreShippedFiles(), jvmOnlySqliteException),
        )
    }

    @Test
    fun rule17FindsAnImportAndAQualifiedCatch() {
        listOf(
            "import androidx.sqlite.SQLiteException",
            "import androidx.sqlite.SQLiteException as Damaged",
            "import androidx.sqlite.*",
            "} catch (e: androidx.sqlite.SQLiteException) {",
        ).forEach { assertTrue(jvmOnlySqliteException.containsMatchIn(it), it) }
        assertFalse(jvmOnlySqliteException.containsMatchIn("import androidx.sqlite.SQLiteConnection"))
    }
}

private const val MEMBER_INDENT = 4

private val clientDir = File(moduleDir("core"), "src/main/kotlin/app/fresence/client")
private val modelDir = File(moduleDir("model"), "src/commonMain/kotlin/app/fresence/model")
private val clientTestDir = File(moduleDir("core"), "src/test/kotlin/app/fresence/client")
private val pixelTestDirs =
    arrayOf(
        File(moduleDir("screens"), "src/jvmTest/kotlin"),
        File(moduleDir("media"), "src/jvmTest/kotlin"),
        File(moduleDir("design"), "src/frameProbe/kotlin"),
        File(moduleDir("design"), "src/jvmTest/kotlin"),
        File(moduleDir("card"), "src/jvmTest/kotlin"),
    )
private val desktopPixelTestDirs =
    arrayOf(
        File(moduleDir("desktopApp"), "src/audit/kotlin"),
        File(moduleDir("desktopApp"), "src/snapshot/kotlin"),
        File(moduleDir("desktopApp"), "src/test/kotlin"),
    )
private val agentFile = File(modelDir, "Agent.kt")
private val devreportDir = File(moduleDir("core"), "src/main/kotlin/app/fresence/devreport")
private val ownerNames = listOf("Identity", "Rooms", "Delivery", "Publisher", "Media", "Catalog", "Core")

private val coreMainDir = File(moduleDir("core"), "src/main/kotlin/app/fresence")
private val platformPackages = listOf("client/rpc/", "client/store/", "client/crypto/")
private val jvmReference = Regex("""(?<![\w.])(java|javax|okhttp3|org\.bouncycastle)\.\w""")

private fun usesTheJvm(file: File) = jvmReference.containsMatchIn(SourceScan.blank(file.readText()))

private val jvmOnlySqliteException = Regex("""\bandroidx\.sqlite\.(SQLiteException\b|\*)""")

private fun coreShippedFiles(): List<File> = ktFiles(*sourceSets("core").filterNot { isTestSet(it.name) }.toTypedArray())

private val jvmBoundToday = setOf(
    "client/Core.kt",
    "client/CoreGraph.kt",
    "client/catalog/Air.kt",
    "client/catalog/Catalog.kt",
    "client/catalog/Chess.kt",
    "client/catalog/Covers.kt",
    "client/catalog/Feedback.kt",
    "client/catalog/Flights.kt",
    "client/catalog/Weather.kt",
    "client/collect/Health.kt",
    "client/collect/History.kt",
    "client/collect/OwnPublicSources.kt",
    "client/collect/Steps.kt",
    "client/delivery/UnversionedRows.kt",
    "client/delivery/feed/Avatars.kt",
    "client/identity/Provisioning.kt",
    "client/identity/RegistrationProof.kt",
    "client/integrations/KeyProviders.kt",
    "client/media/Media.kt",
    "client/media/Tus.kt",
    "client/refresh/FlightTimeline.kt",
    "client/rooms/RoomRules.kt",
    "client/selfupdate/ReleaseUpdater.kt",
    "client/server/ServerFile.kt",
    "devreport/ConnectTunnel.kt",
    "devreport/ReportBundle.kt",
    "devreport/ReportEvents.kt",
    "devreport/ReportOutbox.kt",
)

private val lockOrConcurrentState = Regex(
    """[Ss]ynchronized|@Volatile|\bMutex\b|\bwithLock\b|java\.util\.concurrent\.atomic|\bAtomic(Int|Long|Boolean|Reference|Array)\b|""" +
        """\bConcurrent\w+|\bCopyOnWrite\w+|\b\w+Blocking(Queue|Deque)\b|\bReentrant\w*Lock\b|\b(Read|Write)?Lock\b|""" +
        """\bStampedLock\b|\bSemaphore\b|\bCountDownLatch\b|\bCyclicBarrier\b|\bPhaser\b|\bExchanger\b""",
)

private val stateFlowCellSetter = Regex("""set\(\w+\)\s*\{\s*\w+\.value\s*=\s*\w+\s*\}""")

// EventRing is written from touch callbacks that cannot suspend and ReportOutbox holds its lock across a network post:
// a StateFlow.update cannot replace either without a redesign.
private val devreportLocks = setOf("ReportEvents.kt", "ReportOutbox.kt")

// MlsStore blocks its callers on the database file and SQLite keeps no queue for them, so they take turns on a lock.
private val connectionLocks = setOf("MlsStore.kt")

// SyncStore.update is suspending and serialises edits with a coroutine Mutex: a StateFlow.update cannot hold a read-modify-write across a suspension.
// The same holds for ContentWriter (one post at a time, network call inside), AccountData (edit and sync write through it) and HeldChains (one fetch per refresh).
// Serial runs one section at a time across network calls and detects a section entered from inside another one through the held mutex.
private val coroutineMutexes = setOf("SyncStore.kt", "Content.kt", "AccountData.kt", "HeldChains.kt", "Serial.kt")

private val stateFlowCells = emptySet<String>()

// A widget preview composition and DesktopCore.close() cannot suspend, so they block with runBlocking.
private val legacyRunBlocking = listOf(
    "apps/android/src/main/kotlin/app/fresence/widget/WidgetImages.kt",
    "apps/desktop/src/main/kotlin/app/fresence/desktop/DesktopCore.kt",
)

// FCM keeps the process alive only while onMessageReceived runs, so the bounded wake sync blocks its worker thread.
// An activity, service or receiver reads the first Core synchronously while the application still builds it on the IO dispatcher.
private val platformBlockingCallbacks = listOf(
    "apps/android/src/main/kotlin/app/fresence/service/FresenceMessagingService.kt",
    "engine/core/src/main/kotlin/app/fresence/client/CoreSlot.kt",
)

private val testSupportSets = setOf("snapshot", "audit", "frameProbe", "twitchy", "caseFixtures", "fakes")

internal fun isTestSet(name: String) = name.contains("test", ignoreCase = true) || name in testSupportSets

private fun filesOfSets(module: String, sets: (String) -> Boolean): List<File> =
    sourceSets(module).filter { sets(it.name) }.flatMap { set -> set.walk().filter { it.extension == "kt" }.toList() }

internal fun moduleSources(sets: (String) -> Boolean): List<ModuleSource> = moduleNames
    .flatMap { module -> filesOfSets(module, sets).map { ModuleSource(module, it.unixPath(), it.readText()) } }
    .also { check(it.isNotEmpty()) { "no module has a source set to scan" } }

private val testSources by lazy { moduleSources(::isTestSet) }

private val effectDeliveries by lazy { PinnedUses(moduleSources { !isTestSet(it) }, SourceScan::effectDeliveries, effectDeliveriesToday) }

// Deliveries and file writes a LaunchedEffect may still make until it moves to a state owner. A count only falls.
private val effectDeliveriesToday = mapOf(
    "screens" to """
        StickerViewer.kt: StickerViewer.saveOrder=1
    """,
    "design" to "FrameMarks.kt: LogProgress.write=2",
    "webDemo" to "PackPreview.kt: CardOnly.postCard=1",
)

private val testClocks by lazy { PinnedUses(testSources, SourceScan::testClockReads, testClocksToday) }

// rule05ClientTestsWaitWithoutSleeping holds the client tests of :core without pins.
private val testWaits by lazy {
    val notClientTests = testSources.filterNot { it.path.startsWith(clientTestDir.unixPath() + "/") }
    PinnedUses(notClientTests, SourceScan::testWaits, testWaitsToday)
}

// Uses that may stay until their test changes. A count only falls.
private val testClocksToday = mapOf(
    "androidApp" to "NotifierTest.kt: Clock.System=6",
    "architecture" to """
        StructureRulesTest.kt: LocalDate.now=2
        UiRatchetsTest.kt: LocalDate.now=1
    """,
    "card" to "MediaTilesTest.kt: TimeSource.Monotonic=1",
    "core" to """
        BackoffTest.kt: measureTime=1
        CatalogWorld.kt: SystemClock=2
        HttpTest.kt: TimeSource.Monotonic=1
        MediaScenarioTest.kt: SystemClock=2
        NextHarness.kt: SystemClock=1 System.nanoTime=4
        PublicSourceScenarioTest.kt: SystemClock=1
        PublisherScenarioTest.kt: Clock.System=1
        PushScenarioTest.kt: measureTime=3 TimeSource.Monotonic=1
        PushStandTest.kt: Instant.now=1 System.currentTimeMillis=1 TimeSource.Monotonic=3
        RoomsKeyPackageExpiryScenarioTest.kt: TimeSource.Monotonic=1
        RoomsModelChaosTest.kt: TimeSource.Monotonic=1
        RoomsScenarioTest.kt: SystemClock=2
        TestEnv.kt: SystemClock=2 TimeSource.Monotonic=5
        TraceTest.kt: SystemClock=1
    """,
    "desktopApp" to """
        AnimatedImageTest.kt: System.currentTimeMillis=2
        ClipSeekReportTest.kt: System.nanoTime=2
        MediaIntakeTest.kt: Clock.System=3
        MprisSourceTest.kt: SystemClock=1
        RunCommandTest.kt: TimeSource.Monotonic=2
        ScreenSizesTest.kt: Clock.System=1
        StatusNotifierTrayTest.kt: System.nanoTime=2
        SteamGamesTest.kt: Clock.System=2
        SystemMetricsTest.kt: Clock.System=1
    """,
    "media" to "FakeClipEngine.kt: System.nanoTime=2",
    "screens" to """
        AvatarTest.kt: System.nanoTime=1
        BatterySwapTest.kt: System.nanoTime=2
        FirstAccountTest.kt: TimeSource.Monotonic=1
    """,
)

private val testWaitsToday = mapOf(
    "core" to "NextHarness.kt: Thread.sleep=3",
    "desktopApp" to """
        AnimatedImageTest.kt: Thread.sleep=1
        ApiSocketTest.kt: delay=1
        ClipFrameTest.kt: delay=2
        CommandValuesTest.kt: delay=2 Thread.sleep=1
        DesktopReadingsTest.kt: delay=1
        DesktopUpdateTest.kt: delay=1
        HelperTest.kt: delay=5 Thread.sleep=1
        MediaSnapshotTest.kt: Thread.sleep=1
        MprisSourceTest.kt: delay=5
        NetworkSourceTest.kt: delay=2
        RunCommandTest.kt: Thread.sleep=1
        SlowFramesTest.kt: Thread.sleep=1
        StatusNotifierTrayTest.kt: Thread.sleep=1
        SteamGamesTest.kt: delay=1
    """,
    "screens" to """
        CardFixtures.kt: Thread.sleep=1
        ClipOpenTest.kt: Thread.sleep=3
        ClipOverlayLeaveTest.kt: delay=1
        FirstAccountTest.kt: delay=2
        GameTileRestFramesTest.kt: delay=1
        MainClockParkTest.kt: delay=2
        SeriesPlayerTest.kt: delay=1
        StageSwapTest.kt: Thread.sleep=1
        UiViewModelTest.kt: delay=1
    """,
    "design" to """
        FrameChecksTest.kt: delay=1
        FrameProbeTest.kt: delay=1
    """,
)

internal fun assertRules(vararg checks: Pair<String, List<String>>) {
    val failed = checks.filter { it.second.isNotEmpty() }
    assertTrue(failed.isEmpty(), failed.joinToString("\n") { (rule, lines) -> rule + lines.joinToString("") { "\n  $it" } })
}

private fun File.unixPath() = path.replace('\\', '/')

private fun indentation(line: String) = line.length - line.trimStart().length

private fun newCode(): List<File> = ktFiles(clientDir, modelDir)

private fun ownerFiles(): List<File> = ktFiles(clientDir).filter { it.nameWithoutExtension in ownerNames }

internal fun mainSourceFiles(): List<File> = moduleNames
    .flatMap { module -> filesOfSets(module) { it == "main" || it.endsWith("Main") } }
    .also { check(it.isNotEmpty()) { "no main sources to scan" } }

// Comment lines are blanked so prose mentioning a banned name does not trip a rule; line numbers stay.
private fun codeLines(file: File): List<String> = file.readLines().map { line ->
    val trimmed = line.trim()
    if (trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) "" else line
}

internal fun lineMatches(files: List<File>, rule: Regex, allowed: (File) -> Boolean = { false }): List<String> = files.filterNot(allowed).flatMap { file ->
    codeLines(file).mapIndexedNotNull { i, line -> "${file.path}:${i + 1}: ${line.trim()}".takeIf { rule.containsMatchIn(line) } }
}

private fun lineMatchesText(files: List<File>, rule: Regex, allowed: (File) -> Boolean = { false }): List<String> = files.filterNot(allowed).flatMap { file ->
    val text = codeLines(file).joinToString("\n")
    rule.findAll(text).map { "${file.path}:${text.take(it.range.first).count { c -> c == '\n' } + 1}: ${it.value.replace(Regex("\\s+"), " ")}" }.toList()
}
