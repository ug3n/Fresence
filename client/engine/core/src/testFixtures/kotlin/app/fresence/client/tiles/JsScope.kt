package app.fresence.client.tiles

import io.roastedroot.quickjs4j.core.Builtins
import io.roastedroot.quickjs4j.core.Engine
import io.roastedroot.quickjs4j.core.HostFunction

/** One scope on the engine of the tiles, without their sandbox: globals stay from one evaluation to the next. */
class JsScope(measure: (String, String) -> Float = { _, _ -> 0f }) : AutoCloseable {
    private var asked = ""
    private var told = ""
    private val engine = Engine.builder()
        .withJsonCodec(SharedEngine.Texts)
        .addBuiltins(
            Builtins.builder("host")
                .add(HostFunction("ask", emptyList(), String::class.java) { asked })
                .addStringToVoid("put") { told = it }
                .add(
                    HostFunction("measure", List(2) { String::class.java }, Double::class.javaObjectType) { (text, face) ->
                        measure(text as String, face as String).toDouble()
                    },
                )
                .build(),
        )
        .build()
    private val next: Int

    init {
        engine.exec(
            engine.compile(
                "globalThis.__measure = (text, face) => host.measure(text, face);\n" +
                    "globalThis.__next = () => host.put(String((0, eval)(host.ask())));",
            ),
        )
        next = engine.compile("__next();")
    }

    inline fun <reified T> evaluate(code: String): T {
        val value = text(code)
        return (if (T::class == Boolean::class) value.toBoolean() else value) as T
    }

    fun text(code: String): String {
        asked = code
        engine.exec(next)
        return told
    }

    override fun close() = engine.close()
}
