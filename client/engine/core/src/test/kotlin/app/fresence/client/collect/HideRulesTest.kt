package app.fresence.client.collect

import app.fresence.client.vectorText
import app.fresence.protocol.HIDE_PACKS
import fresence.content.v1.HideSettings
import fresence.content.v1.Media
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val hideTitlesFixture = File("../../../protocol/tests/testdata/hide_titles.json")

@Serializable
private class HideTitles(val hidden: List<HiddenTitle>, val shown: List<ShownTitle>)

@Serializable
private class HiddenTitle(val pack: String, val text: String)

@Serializable
private class ShownTitle(val text: String)

private fun rules(vararg rules: String, packs: List<String> = emptyList(), off: List<String> = emptyList()) =
    hideRulesOf(HideSettings(rules = rules.toList(), packs = packs, pack_off = off))

class HideRulesTest {
    @Test
    fun packsMatchTheSharedFixture() {
        val fixture = Json { ignoreUnknownKeys = true }.decodeFromString<HideTitles>(hideTitlesFixture.readText())
        for (case in fixture.hidden) {
            assertTrue(case.pack in HIDE_PACKS, "fixture names unknown pack ${case.pack}")
            assertTrue(rules(packs = listOf(case.pack)).hides(case.text), "pack ${case.pack} does not hide ${case.text}")
        }
        val every = rules(packs = HIDE_PACKS.keys.sorted())
        for (case in fixture.shown) assertFalse(every.hides(case.text), "a pack hides ${case.text}, which must stay shown")
    }

    @Test
    fun rulesIgnoreCaseAndMatchWholeWordsUnlessWildcarded() {
        assertTrue(rules("Secret Project").hides("vim SECRET project/notes.md"))
        assertTrue(rules("вконтакте").hides("ВКонтакте | Лента"))
        assertTrue(rules("payroll").hides("payroll.xlsx - Excel"))
        assertFalse(rules("payroll").hides("mypayroll.xlsx"))
        assertTrue(rules("pay*").hides("payrolls"))
        assertTrue(rules("*roll").hides("mypayroll"))
    }

    @Test
    fun userRulesPacksAndSwitchedOffRulesCombine() {
        val combined = rules("payroll", packs = listOf("sussy", "no_such_pack"))
        assertTrue(combined.hides("payroll.xlsx"))
        assertTrue(combined.hides("Pornhub - Firefox"))
        assertFalse(combined.hides("Some song", null))
        val first = HIDE_PACKS.getValue("sussy").first()
        assertFalse(rules(packs = listOf("sussy"), off = listOf(first)).ruleTexts.contains(first))
    }

    @Test
    fun emptyRulesHideNothingAndAppsAreMatchedById() {
        assertFalse(rules("").hides("Pornhub - Firefox", ""))
        val apps = hideRulesOf(HideSettings(apps = listOf("com.spotify.music")))
        assertTrue(apps.hidesMedia(Media(player = "com.spotify.music", title = "Song")))
        assertFalse(apps.hidesMedia(Media(player = "", title = "Song")))
    }

    @Test
    fun rulesMatchTheGoVectors() {
        val differing = Json { ignoreUnknownKeys = true }.decodeFromString<List<HideVector>>(vectorText("hide_rules")).filter { v ->
            val settings = HideSettings(rules = v.config.hide, packs = v.config.hidePacks, pack_off = v.config.hidePackOff)
            hideRulesOf(settings).hides(*v.fields.toTypedArray()) != v.hides
        }
        assertEquals(emptyList(), differing.map { it.name })
    }
}

@Serializable
private class HideConfig(
    val hide: List<String> = emptyList(),
    @SerialName("hide_packs") val hidePacks: List<String> = emptyList(),
    @SerialName("hide_pack_off") val hidePackOff: List<String> = emptyList(),
)

@Serializable
private class HideVector(val name: String, val config: HideConfig, val fields: List<String>, val hides: Boolean)
