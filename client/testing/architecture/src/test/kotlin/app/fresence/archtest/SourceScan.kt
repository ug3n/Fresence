package app.fresence.archtest

internal object SourceScan {
    private val LITERAL_OR_COMMENT = Regex(""""{3}[\s\S]*?"{3}|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])'|//[^\n]*|/\*[\s\S]*?\*/""")
    private val POOLED = Regex(
        """(?<![\w.])(?:ClipPlayer|FFmpegFrameGrabber|FFmpegFrameRecorder|MediaMetadataRetriever)\(""" +
            """|\bExoPlayer\.Builder\(|\bMediaCodec\.create\w+\(|\b(?:Skia)?Image\.makeFromEncoded\(""",
    )
    private val WHEN_KEYWORD = Regex("""\bwhen\b""")
    private val TYPE_NAME = Regex("""\b[A-Z]\w*""")
    private val SEALED = Regex("""\bsealed\s+(?:(?:fun|data)\s+)?(?:class|interface)\s+(\w+)""")
    private val DECLARATION = Regex("""\b(?:class|object|interface)\s+(\w+)""")
    private const val COMPOSITION = 'C'
    private const val WHEN = 'W'
    private const val EVENT = 'E'
    private val CONTROL_WORDS = setOf("if", "else", "when", "for", "while", "do", "try", "catch", "finally")
    private val NOT_COMPOSITION = setOf("LaunchedEffect", "SideEffect", "DisposableEffect", "BackHandler", "LayerBackHandler", "Canvas")
    private val INLINE_COMPOSITION = setOf("key", "let", "run", "apply", "also", "with", "forEach", "forEachIndexed", "repeat", "item", "items", "itemsIndexed")
    private val COMPOSITION_SLOTS = setOf(
        "content", "title", "text", "icon", "label", "placeholder", "leadingIcon", "trailingIcon", "supportingContent", "overlineContent",
        "headlineContent", "leadingContent", "trailingContent",
    )
    private val DECLARED_STATE = Regex("""\b(?:var|val)\s+(\w+)\b[^=\n]*?(by|=)\s*[^\n]*?\bmutable\w*StateOf\b""")
    private val STATE_PARAMETER = Regex("""\b(\w+)\s*:\s*MutableState<""")
    private val WRITE = Regex("""^\s*(\w+)(\.value)?\s*[-+*/]?=(?!=)""")
    private val TEMPLATE = Regex("""(?<!\\)\$\{[^{}"]*\}""")
    private val IMPORT = Regex("""(?m)^import [^\n]*""")
    private val WAIT = Regex("""\bThread\.sleep\b|(?<!\w)(?<!fun )delay(?=\s*\()""")
    val REAL_CLOCK = Regex("""Clock\.System|System\.currentTimeMillis|System\.nanoTime|TimeSource\.Monotonic|Instant\.now""")
    private val REAL_CLOCK_IN_TESTS = Regex(
        """(?:${REAL_CLOCK.pattern})(?!\.ValueTimeMark)|\bSystemClock\b|\b(?:Local(?:Date|DateTime|Time)|ZonedDateTime|OffsetDateTime)\.now\b|""" +
            """(?<![\w.])(?<!fun )measure(?:Time|TimedValue|TimeMillis|NanoTime)\b""",
    )
    private val EFFECT = Regex("""(?<![@\w])(?:LaunchedEffect|DisposableEffect|SideEffect)(?=\s*[({])""")
    private val LAUNCHED_EFFECT = Regex("""(?<![@\w])LaunchedEffect(?=\s*[({])""")
    private val FUNCTION = Regex("""(?<![\w.@])fun(?!\s+interface\b)(?=[\s<])""")
    private val CONSTRUCTOR = Regex(
        """(?<![\w.:])class\s+(\w+)(?:\s*<[^>(){}]*>)?(?:\s+(?:(?:private|internal|protected)\s+)?(?:@\w+\s+)?constructor)?\s*(?=\()""",
    )
    private val COMPOSABLE_HEAD = Regex("""@Composable(?:\s+(?:@\w+(?:\([^()]*\))?|private|internal|public|inline|override))*\s*$""")
    private val REFERENCE = Regex("""(?<![\w.?>)\]}])(?<!\.(?:let|also|map|forEach|filter|any|all)\()::(\w+)\b""")
    private val ARRAY_TYPE = Regex("""\b(?:Byte|Short|Int|Long|Float|Double|Boolean|Char)Array\b|\bArray(?=<)""")
    private val ANIMATED = Regex("""\bval (\w+) by (?:animate\w+AsState|shown(?:Float|Color))\b""")
    private val DECODE = Regex("""\b(decodeToImageBitmap|readByteArray)(?=\()""")
    private val BACKGROUND = Regex("""\bwithContext\b""")
    private val SCHEME_COPY = Regex("""\.(copy)\((?=\s*(?:on|inverse)?(?:[Pp]rimary|[Ss]econdary|[Tt]ertiary|[Ss]urface|outline)\w* = )""")
    private val REMEMBER = Regex("""\bremember\b(?=\s*[({])""")
    private val TYPE_ARGUMENTS = Regex("""<[^<>]*>""")

    // send(SomeEvent.X) is a state machine's input, not a delivery.
    private val DELIVERY_OR_WRITE = Regex(
        """\b(?!send\(\s*\w*Event\.)(?:(?:send|publish|post|write|save|delete)(?:[A-Z]\w*)?|""" +
            """appendText|appendBytes|outputStream|bufferedWriter|printWriter|FileOutputStream|""" +
            """copyTo|copyRecursively|renameTo|createNewFile|mkdirs?)(?=\s*[({])""",
    )

    private val SHEET_CALL = Regex("""(?<!fun )\bFresenceSheet\s*(?=[({])""")
    private val OWN_WINDOW = Regex("""(?<![\w.])(?:FresenceSheet|FresenceDialog|DatePickerDialog|AlertDialog|BasicAlertDialog|Dialog)\s*(?=[({])""")
    private val TEXT_FIELD = Regex("""\b(?:OutlinedTextField|TextField|BasicTextField)\s*\(""")
    private val CALL_OR_REFERENCE = Regex("""\b(\w+)\s*(?:<[^<>(){}]*>)?\s*(?=[({])|::(\w+)""")
    private val SLOT_PARAMETER = Regex("""\b(\w+)\s*:\s*\(?\s*@Composable\b""")
    private val PRIVATE = Regex("""\bprivate\b""")

    private data class Body(val path: String, val span: IntRange, val private: Boolean)

    private class Content(val hasField: Boolean, val calls: Set<String>)

    data class Sheet(val path: String, val line: Int, val function: String, val followsKeyboard: Boolean, val hasField: Boolean)

    fun sheets(sources: Map<String, String>): List<Sheet> {
        val index = SheetIndex(sources)
        return index.texts.flatMap { (path, text) ->
            SHEET_CALL.findAll(text).map { match ->
                val call = callExtent(text, match.range)
                val arguments = text.substring(match.range.last + 1).let { if (it.startsWith('(')) it.substring(0, matching(it, 0)) else "" }
                Sheet(
                    path = path,
                    line = lineOf(text, match.range.first),
                    function = index.ownerOf(path, match.range.first),
                    followsKeyboard = "withKeyboard = true" in arguments,
                    hasField = index.hasField(path, call),
                )
            }.toList()
        }
    }

    private class SheetIndex(sources: Map<String, String>) {
        val texts = sources.mapValues { blank(it.value) }
        private val functions = texts.mapValues { functionSpans(it.value).toList() }
        private val byName = functions
            .flatMap { (path, functions) -> functions.map { it.name.substringAfterLast('.') to (path to it) } }
            .filterNot { OWN_WINDOW.matches("${it.first}(") }
            .groupBy({ it.first }, { it.second })
        private val composables = mutableMapOf<String, List<Body>>()
        private val contents = mutableMapOf<Pair<String, IntRange>, Content>()

        private fun composables(name: String): List<Body> = composables.getOrPut(name) {
            byName[name].orEmpty().mapNotNull { composing(it.first, it.second) }
        }

        // Only a composable, a builder on a Scope or a holder of composable lambdas can put a field on screen.
        private fun composing(path: String, function: Spanned): Body? {
            val text = texts.getValue(path)
            var from = function.span.first
            while (from > 0 && text[from - 1] !in "{}=") from--
            val head = text.substring(from, function.span.first)
            val composes = "@Composable" in head || "@Composable" in text.substring(function.span) ||
                function.name.substringBeforeLast('.', "").endsWith("Scope")
            return if (composes) Body(path, function.span, PRIVATE.containsMatchIn(head)) else null
        }

        private fun enclosing(path: String, at: Int) = functions.getValue(path).filter { at in it.span }

        fun ownerOf(path: String, at: Int): String {
            val innermost = enclosing(path, at).minByOrNull { it.span.last - it.span.first }
            return innermost?.name?.substringAfterLast('.') ?: "top"
        }

        private fun visible(name: String, from: String): List<Body> {
            val all = composables(name)
            val own = all.filter { it.path == from }
            return if (own.any { it.private }) own else all.filterNot { it.private }
        }

        fun hasField(path: String, sheet: IntRange): Boolean {
            val seen = mutableSetOf<String>()
            val queue = ArrayDeque<Pair<String, IntRange>>()

            fun visit(path: String, range: IntRange) {
                queue.add(path to range)
                val body = texts.getValue(path).substring(range)
                enclosing(path, range.first).forEach { outer ->
                    val name = outer.name.substringAfterLast('.')
                    if (slotsUsed(path, outer, body) && seen.add("slot $path $name")) {
                        val private = composables(name).any { it.path == path && it.private }
                        callsOf(name).filter { !private || it.first == path }.forEach { visit(it.first, it.second) }
                    }
                }
            }
            visit(path, sheet)
            while (queue.isNotEmpty()) {
                val (at, range) = queue.removeFirst()
                val content = contents.getOrPut(at to range) { content(at, range) }
                if (content.hasField) return true
                content.calls.flatMap { visible(it, at) }
                    .filter { seen.add("${it.path} ${it.span.first}") }
                    .forEach { queue.add(it.path to it.span) }
            }
            return false
        }

        private fun content(path: String, range: IntRange): Content {
            val body = ownContent(texts.getValue(path), range)
            val calls = CALL_OR_REFERENCE.findAll(body).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toSet()
            return Content(TEXT_FIELD.containsMatchIn(body), calls)
        }

        private fun slotsUsed(path: String, function: Spanned, body: String): Boolean {
            val text = texts.getValue(path)
            return SLOT_PARAMETER.findAll(text.substring(function.open, matching(text, function.open)))
                .any { Regex("""(?<![\w.])${it.groupValues[1]}\b(?!\s*=[^=])""").containsMatchIn(body) }
        }

        private fun callsOf(name: String): List<Pair<String, IntRange>> {
            val call = Regex("""(?<!fun )\b$name\s*(?=[({])""")
            return texts.flatMap { (path, text) -> call.findAll(text).map { path to callExtent(text, it.range) }.toList() }
        }

        // The sheet call keeps itself; a window opened inside takes its fields with it.
        private fun ownContent(text: String, range: IntRange): String {
            val body = StringBuilder(text.substring(range))
            OWN_WINDOW.findAll(body.toString()).filter { it.range.first > 0 }.forEach { window ->
                val inner = callExtent(body, window.range)
                for (i in inner) if (body[i] != '\n') body.setCharAt(i, ' ')
            }
            return body.toString()
        }
    }

    private fun callExtent(text: CharSequence, name: IntRange): IntRange {
        var end = name.last
        var next = name.last + 1
        if (text.getOrNull(next) == '(') {
            end = matching(text, next)
            next = (end + 1 until text.length).firstOrNull { !text[it].isWhitespace() } ?: text.length
        }
        if (text.getOrNull(next) == '{') end = matching(text, next)
        return name.first..end
    }

    data class Use(val line: Int, val name: String)

    data class Declared(val name: String, val span: IntRange, val lines: Int, val effects: Int, val parameters: Int)

    fun blank(text: String): String = blankExcept(text, null)

    private fun blankComments(text: String): String = LITERAL_OR_COMMENT.replace(text) { match ->
        if (match.value.startsWith('/')) match.value.filter { it == '\n' } else match.value
    }

    // Every function and primary constructor. A function is named "Receiver.name" without type arguments.
    fun declared(source: String): List<Declared> {
        val text = blank(source)
        val code = blankComments(source).lines()
        fun declaration(name: String, start: Int, open: Int, end: Int): Declared {
            val written = code.subList(lineOf(text, start) - 1, lineOf(text, end)).count { it.isNotBlank() }
            val effects = EFFECT.findAll(text.substring(start, end + 1)).count()
            val parameters = parameterCount(text.substring(open + 1, matching(text, open)))
            return Declared(name, start..end, written, effects, parameters)
        }
        val functions = functionSpans(text).map { declaration(it.name, it.span.first, it.open, it.span.last) }
        val constructors = CONSTRUCTOR.findAll(text).map { match ->
            val open = match.range.last + 1
            declaration(match.groupValues[1], match.range.first, open, matching(text, open))
        }
        return (functions + constructors).toList()
    }

    private data class Spanned(val name: String, val span: IntRange, val open: Int)

    private fun functionSpans(text: String): Sequence<Spanned> = FUNCTION.findAll(text).mapNotNull { keyword ->
        val open = parameterList(text, keyword.range.last + 1) ?: return@mapNotNull null
        val name = declaredName(text.substring(keyword.range.last + 1, open)).ifEmpty { return@mapNotNull null }
        val lineStart = text.lastIndexOf('\n', keyword.range.first) + 1
        val indent = (lineStart until text.length).first { text[it] != ' ' } - lineStart
        Spanned(name, keyword.range.first..bodyEnd(text, matching(text, open), indent), open)
    }

    fun localReferences(source: String): List<Use> {
        if ("::" !in source || "@Composable" !in source) return emptyList()
        val text = blank(source)
        val functions = declared(source)
        val composables = functions.filter { COMPOSABLE_HEAD.containsMatchIn(text.substring(0, it.span.first)) }
        return composables.flatMap { outer ->
            val locals = functions.filter { it.span.first in outer.span && it.span.first != outer.span.first }.map { it.name }.toSet()
            REFERENCE.findAll(text.substring(outer.span)).filter { it.groupValues[1] in locals }
                .map { Use(lineOf(text, outer.span.first + it.range.first), it.groupValues[1]) }
        }.distinct()
    }

    // A use is named "function.variable" after a `val x by animate*AsState`, `shownFloat` or `shownColor` whose x is read in composition.
    fun animatedReadsInComposition(source: String): List<Use> {
        val text = blank(source)
        val functions = declared(source)
        return ANIMATED.findAll(text).toList().mapNotNull { match ->
            val name = match.groupValues[1]
            compositionRead(text, match.range.last + 1, name)?.let { Use(lineOf(text, it), "${ownerOf(functions, match.range.first)}.$name") }
        }
    }

    private fun compositionRead(text: String, from: Int, name: String): Int? {
        val reads = Regex("""(?<![\w.])$name\b(?!\s*=[^=])""").findAll(text, from).map { it.range.first }.toSet()
        val stack = ArrayDeque<Char>()
        for (i in from until text.length) {
            if (text[i] == '{') {
                val argument = text.substring(from, i).trimEnd().lastOrNull() in setOf('(', ',')
                val valueOnly = text.substring(i + 1, matching(text, i)).trim() == name
                stack.addLast(if (argument || valueOnly) EVENT else blockKind(text, i, stack.lastOrNull()))
            }
            if (text[i] == '}') stack.removeLastOrNull() ?: return null
            if (i in reads && stack.none { it == EVENT }) return i
        }
        return null
    }

    // A use is named "function.call".
    fun decodesOutsideABackgroundBlock(source: String): List<Use> = usesOutside(source, DECODE, BACKGROUND) { true }

    // A use is named "function.copy": a new ColorScheme is never equal to the last one, so MaterialTheme reruns everything below it.
    fun schemeCopiesOutsideRemember(source: String): List<Use> {
        if ("@Composable" !in source) return emptyList()
        val text = blank(source)
        return usesOutside(source, SCHEME_COPY, REMEMBER) { COMPOSABLE_HEAD.containsMatchIn(text.substring(0, it.span.first)) }
    }

    /** The lines where [function] is called with the named [argument]. */
    fun callsWithArgument(source: String, function: String, argument: String): List<Int> {
        if (argument !in source) return emptyList()
        val text = blank(source)
        val named = Regex("""\b$argument\s*=""")
        return Regex("""\b$function\(""").findAll(text).filter { call ->
            var depth = 1
            val inside = text.substring(call.range.last + 1).takeWhile { char ->
                if (char == '(') {
                    depth++
                } else if (char == ')') {
                    depth--
                }
                depth > 0
            }
            named.containsMatchIn(inside)
        }.map { lineOf(text, it.range.first) }.toList()
    }

    private fun usesOutside(source: String, use: Regex, wrapper: Regex, within: (Declared) -> Boolean): List<Use> {
        val text = IMPORT.replace(blank(source)) { match -> " ".repeat(match.value.length) }
        val found = use.findAll(text).toList().ifEmpty { return emptyList() }
        val wrapped = wrapper.findAll(text).mapNotNull { trailingBlock(text, it.range.last + 1) }.toList()
        val functions = declared(source)
        return found.filter { match -> wrapped.none { match.range.first in it } && functions.innermost(match.range.first)?.let(within) != false }
            .map { Use(lineOf(text, it.range.first), "${ownerOf(functions, it.range.first)}.${it.groupValues[1]}") }
    }

    private fun List<Declared>.innermost(at: Int): Declared? = filter { at in it.span }.minByOrNull { it.span.last - it.span.first }

    private fun ownerOf(functions: List<Declared>, at: Int): String = functions.innermost(at)?.name?.substringAfterLast('.') ?: "top"

    // A use is named "function.array type".
    fun composableArrayParameters(source: String): List<Use> {
        if (!ARRAY_TYPE.containsMatchIn(source) || "@Composable" !in source) return emptyList()
        val text = blank(source)
        return declared(source).filter { COMPOSABLE_HEAD.containsMatchIn(text.substring(0, it.span.first)) }.mapNotNull { function ->
            val open = parameterList(text, function.span.first) ?: return@mapNotNull null
            ARRAY_TYPE.find(text.substring(open, matching(text, open)))?.let { Use(lineOf(text, function.span.first), "${function.name}.${it.value}") }
        }
    }

    fun declaredName(header: String): String {
        var plain = header
        while (TYPE_ARGUMENTS.containsMatchIn(plain)) plain = TYPE_ARGUMENTS.replace(plain, "")
        return plain.substringBefore(':').filterNot { it.isWhitespace() }
    }

    // A use is named "function.call" after the innermost function around the effect.
    fun effectDeliveries(source: String): List<Use> {
        if (!LAUNCHED_EFFECT.containsMatchIn(source)) return emptyList()
        val text = blank(source)
        val functions = declared(source)
        return LAUNCHED_EFFECT.findAll(text).toList().flatMap { effect ->
            val body = trailingBlock(text, effect.range.last + 1) ?: return@flatMap emptyList()
            DELIVERY_OR_WRITE.findAll(text.substring(body)).map { call ->
                val at = body.first + call.range.first
                Use(lineOf(text, at), "${ownerOf(functions, at)}.${call.value}")
            }.toList()
        }
    }

    private fun parameterList(text: String, from: Int): Int? {
        var i = from
        while (i < text.length) {
            when (text[i]) {
                '(' -> return i
                '<' -> i = matching(text, i)
                '{', '=' -> return null
            }
            i++
        }
        return null
    }

    private fun parameterCount(list: String): Int {
        var depth = 0
        var typeArguments = 0
        var count = 0
        var filled = false
        list.forEachIndexed { i, c ->
            if (c in "([{") depth++
            if (c in ")]}") depth--
            if (c == '<' && list.getOrNull(i - 1)?.isLetterOrDigit() == true) typeArguments++
            if (c == '>' && typeArguments > 0 && list[i - 1] != '-') typeArguments--
            if (c == ',' && depth == 0 && typeArguments == 0) {
                if (filled) count++
                filled = false
            } else if (!c.isWhitespace()) {
                filled = true
            }
        }
        return if (filled) count + 1 else count
    }

    private fun trailingBlock(text: String, from: Int): IntRange? {
        fun skipSpace(at: Int) = (at until text.length).firstOrNull { !text[it].isWhitespace() }
        var i = skipSpace(from) ?: return null
        if (text[i] == '(') i = skipSpace(matching(text, i) + 1) ?: return null
        return if (text[i] == '{') i..matching(text, i) else null
    }

    private fun bodyEnd(text: String, parametersEnd: Int, indent: Int): Int {
        var depth = 0
        for (i in parametersEnd + 1 until text.length) {
            val c = text[i]
            if (depth == 0 && c == '{') return matching(text, i)
            if (depth == 0 && c == '=') return expressionEnd(text, i, indent)
            if (depth == 0 && c == '\n') break
            if (c == '(') depth++
            if (c == ')') depth--
        }
        return parametersEnd
    }

    private fun expressionEnd(text: String, from: Int, indent: Int): Int {
        var depth = 0
        var last = from
        for (i in from until text.length) {
            val c = text[i]
            if (c in "([{") depth++
            if (c in ")]}" && --depth < 0) return last
            if (c == '\n' && depth == 0 && endsBefore(text, i + 1, indent)) return last
            if (!c.isWhitespace()) last = i
        }
        return last
    }

    private fun endsBefore(text: String, from: Int, indent: Int): Boolean {
        var i = from
        var column = 0
        while (i < text.length && text[i].isWhitespace()) {
            column = if (text[i] == '\n') 0 else column + 1
            i++
        }
        return i == text.length || column < indent || column == indent && text[i] !in ")]}"
    }

    private fun blankExcept(text: String, code: Regex?): String = LITERAL_OR_COMMENT.replace(text) { match ->
        val kept = if (code != null && match.value.startsWith('"')) code.findAll(match.value).map { it.range }.toList() else emptyList()
        match.value.mapIndexed { i, c -> if (c == '\n' || kept.any { i in it }) c else ' ' }.joinToString("")
    }

    fun lineOf(text: String, index: Int): Int = text.substring(0, index).count { it == '\n' } + 1

    // A delay counts as virtual time below a line that names runTest, unless the file drives the Harness. An import is no such line.
    fun testWaits(source: String): List<Use> {
        if (!WAIT.containsMatchIn(source)) return emptyList()
        val code = testCode(source)
        val runTest = if ("Harness" in code) -1 else code.lineSequence().indexOfFirst { "runTest" in it }
        return uses(code, WAIT).filterNot { it.name == "delay" && runTest >= 0 && it.line > runTest + 1 }
    }

    fun testClockReads(source: String): List<Use> =
        if (REAL_CLOCK_IN_TESTS.containsMatchIn(source)) uses(testCode(source), REAL_CLOCK_IN_TESTS) else emptyList()

    private fun testCode(source: String) = IMPORT.replace(blankExcept(source, TEMPLATE), "")

    private fun uses(text: String, rule: Regex) = rule.findAll(text).map { Use(lineOf(text, it.range.first), it.value) }.toList()

    fun pooledConstructions(source: String): List<Int> {
        val text = blank(source)
        return POOLED.findAll(text).map { lineOf(text, it.range.first) }.toList()
    }

    private fun matching(text: CharSequence, open: Int): Int {
        val close = when (text[open]) {
            '{' -> '}'
            '(' -> ')'
            '<' -> '>'
            else -> ']'
        }
        var depth = 0
        for (i in open until text.length) {
            if (text[i] == text[open]) depth++
            if (text[i] == close && --depth == 0) return i
        }
        return text.length - 1
    }

    fun sealedFamily(sources: List<String>): Set<String> {
        val texts = sources.map(::blank)
        val sealed = texts.flatMap { text -> SEALED.findAll(text).map { it.groupValues[1] }.toList() }.toMutableSet()
        val parents = texts.flatMap { text -> DECLARATION.findAll(text).map { it.groupValues[1] to parentNames(text, it.range.last + 1) }.toList() }
        do {
            val grown = parents.filter { (name, supers) -> name !in sealed && supers.any { it in sealed } }.map { it.first }
            sealed += grown
        } while (grown.isNotEmpty())
        return sealed
    }

    private fun parentNames(text: String, from: Int): Set<String> {
        var i = from
        while (i < text.length && text[i] == ' ') i++
        if (i < text.length && text[i] == '<') i = matching(text, i) + 1
        if (i < text.length && text[i] == '(') i = matching(text, i) + 1
        while (i < text.length && text[i] == ' ') i++
        if (i >= text.length || text[i] != ':') return emptySet()
        val end = (i until text.length).firstOrNull { text[it] == '{' || text[it] == '\n' } ?: text.length
        return TYPE_NAME.findAll(text.substring(i, end)).map { it.value }.toSet()
    }

    fun elseOverSealed(source: String, sealed: Set<String>): List<Int> {
        val text = blank(source)
        return WHEN_KEYWORD.findAll(text).mapNotNull { keyword ->
            var i = keyword.range.last + 1
            while (i < text.length && text[i].isWhitespace()) i++
            if (i < text.length && text[i] == '(') i = matching(text, i) + 1
            while (i < text.length && text[i].isWhitespace()) i++
            if (i >= text.length || text[i] != '{') return@mapNotNull null
            val heads = branchHeads(text, i + 1, matching(text, i))
            val overSealed = heads.any { head -> TYPE_NAME.findAll(head).any { it.value in sealed } }
            if (overSealed && heads.any { it.trim() == "else" }) lineOf(text, keyword.range.first) else null
        }.toList()
    }

    private fun branchHeads(text: String, from: Int, to: Int): List<String> {
        val heads = mutableListOf<String>()
        var start = from
        var i = from
        var depth = 0
        while (i < to) {
            val c = text[i]
            if (c in "({[") depth++
            if (c in ")}]") depth--
            if (depth == 0 && text.startsWith("->", i)) {
                heads += text.substring(start, i)
                i = skipBranch(text, i + 2, to)
                start = i
            } else {
                i++
            }
        }
        return heads
    }

    private fun skipBranch(text: String, from: Int, to: Int): Int {
        var i = from
        while (i < to && text[i].isWhitespace() && text[i] != '\n') i++
        if (i < to && text[i] == '{') return matching(text, i) + 1
        var depth = 0
        while (i < to && (text[i] != '\n' || depth > 0)) {
            if (text[i] in "({[") depth++
            if (text[i] in ")}]") depth--
            i++
        }
        return i
    }

    fun stateWritesInComposition(function: String): List<Int> {
        val text = blank(function)
        val bodyStart = bodyStart(text) ?: return emptyList()
        val declared = DECLARED_STATE.findAll(text).map { it.groupValues[1] to (it.groupValues[2] == "by") }.toList()
        val delegated = declared.filter { it.second }.map { it.first }.toSet()
        val boxed = declared.filter { !it.second }.map { it.first }.toSet() +
            STATE_PARAMETER.findAll(text.substring(0, bodyStart)).map { it.groupValues[1] }
        val stack = ArrayDeque<Char>()
        val found = mutableListOf<Int>()
        val parensAtOpen = ArrayDeque<Int>()
        var parens = 0
        var lineStart = true
        for (i in bodyStart + 1 until text.length) {
            val c = text[i]
            if (lineStart && !c.isWhitespace()) {
                lineStart = false
                val statement = parens == (parensAtOpen.lastOrNull() ?: 0)
                if (statement && stack.none { it == EVENT } && writes(text, i, delegated, boxed)) found += lineOf(text, i)
            }
            if (c == '\n') lineStart = true
            if (c == '(') parens++
            if (c == ')') parens--
            if (c == '{') {
                stack.addLast(blockKind(text, i, stack.lastOrNull()))
                parensAtOpen.addLast(parens)
            }
            if (c == '}') {
                if (stack.isEmpty()) break
                stack.removeLast()
                parensAtOpen.removeLast()
            }
        }
        return found
    }

    private fun writes(text: String, at: Int, delegated: Set<String>, boxed: Set<String>): Boolean {
        val line = text.substring(at, text.indexOf('\n', at).let { if (it < 0) text.length else it })
        val write = WRITE.find(line) ?: return false
        return if (write.groupValues[2].isEmpty()) write.groupValues[1] in delegated else write.groupValues[1] in boxed
    }

    private fun bodyStart(text: String): Int? {
        var parens = 0
        for (i in text.indices) {
            when {
                text[i] == '(' -> parens++
                text[i] == ')' -> parens--
                parens == 0 && text[i] == '{' -> return i
                parens == 0 && text[i] == '=' && text.getOrNull(i + 1) != '=' && text.getOrNull(i - 1) != '=' -> return null
            }
        }
        return null
    }

    private fun blockKind(text: String, brace: Int, parent: Char?): Char {
        var i = brace - 1
        while (i >= 0 && text[i].isWhitespace()) i--
        if (i < 0) return COMPOSITION
        return when {
            text[i] == ')' -> {
                var depth = 0
                while (i >= 0) {
                    if (text[i] == ')') depth++
                    if (text[i] == '(' && --depth == 0) break
                    i--
                }
                calleeBefore(text, i - 1)?.let(::calleeKind) ?: COMPOSITION
            }
            text[i] == '>' && text.getOrNull(i - 1) == '-' -> if (parent == WHEN) COMPOSITION else EVENT
            text[i] == '=' -> if (calleeBefore(text, i - 1) in COMPOSITION_SLOTS) COMPOSITION else EVENT
            text[i].isLetterOrDigit() || text[i] == '_' -> calleeBefore(text, i)?.let(::calleeKind) ?: COMPOSITION
            else -> COMPOSITION
        }
    }

    private fun calleeBefore(text: String, end: Int): String? {
        var i = end
        while (i >= 0 && text[i].isWhitespace()) i--
        val last = i
        while (i >= 0 && (text[i].isLetterOrDigit() || text[i] == '_')) i--
        return if (last > i) text.substring(i + 1, last + 1) else null
    }

    private fun calleeKind(name: String): Char = when {
        name == "when" -> WHEN
        name in CONTROL_WORDS || name in INLINE_COMPOSITION -> COMPOSITION
        name in NOT_COMPOSITION || name.endsWith("Effect") || name.endsWith("Handler") -> EVENT
        name.first().isUpperCase() -> COMPOSITION
        else -> EVENT
    }
}

internal data class ModuleSource(val module: String, val path: String, val text: String)

// A pin is "File.kt: use=count use=count": the uses of one file of a module that are allowed to stay.
internal class PinnedUses(sources: List<ModuleSource>, scan: (String) -> List<SourceScan.Use>, pins: Map<String, String>) {
    private val found: Map<String, List<String>> = sources.flatMap { source ->
        val lines by lazy { source.text.lines() }
        scan(source.text).map { use ->
            "${source.module}/${source.path.substringAfterLast('/')} ${use.name}" to "${source.path}:${use.line}: ${lines[use.line - 1].trim()}"
        }
    }.groupBy({ it.first }, { it.second })

    private val pinned: Map<String, Int> = pins.flatMap { (module, files) ->
        files.lines().filter { it.isNotBlank() }.flatMap { line ->
            val file = line.substringBefore(':').trim()
            line.substringAfter(':').trim().split(' ').map { "$module/$file ${it.substringBefore('=')}" to it.substringAfter('=').toInt() }
        }
    }.toMap()

    fun over(): List<String> = found.filter { (key, sites) -> sites.size > (pinned[key] ?: 0) }
        .flatMap { (key, sites) -> sites.map { "$it [$key: ${sites.size} found, ${pinned[key] ?: 0} pinned]" } }

    fun under(): List<String> = pinned.filter { (key, count) -> (found[key]?.size ?: 0) < count }
        .map { (key, count) -> "$key: $count pinned, ${found[key]?.size ?: 0} found" }
}
