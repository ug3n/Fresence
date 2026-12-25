package app.fresence.card.cat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SCENE_FILE = "Scene.kt"
private const val FORMAT_FILE = "CatScene.kt"

class CatActListTest {
    @Test
    fun everySceneFileHasItsAct() {
        val files = File("src/commonMain/kotlin/app/fresence/card/cat").list().orEmpty().filter { it.endsWith(SCENE_FILE) && it != FORMAT_FILE }
        assertEquals(files.map { it.removeSuffix(SCENE_FILE).uppercase() }.toSet(), CatAct.entries.map { it.name }.toSet())
    }
}
