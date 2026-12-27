package app.fresence.client.collect

import app.fresence.client.vectorText
import fresence.content.v1.HideSettings
import fresence.content.v1.Media
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun rules(vararg rules: String) = hideRulesOf(HideSettings(rules = rules.toList()))

class HideRulesTest {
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
    fun emptyRulesHideNothingAndAppsAreMatchedById() {
        assertFalse(rules("").hides("Pornhub - Firefox", ""))
        val apps = hideRulesOf(HideSettings(apps = listOf("com.spotify.music")))
        assertTrue(apps.hidesMedia(Media(player = "com.spotify.music", title = "Song")))
        assertFalse(apps.hidesMedia(Media(player = "", title = "Song")))
    }

    @Test
    fun rulesMatchTheGoVectors() {
        val differing = Json { ignoreUnknownKeys = true }.decodeFromString<List<HideVector>>(vectorText("hide_rules")).filter { v ->
            hideRulesOf(HideSettings(rules = v.config.hide)).hides(*v.fields.toTypedArray()) != v.hides
        }
        assertEquals(emptyList(), differing.map { it.name })
    }
}

@Serializable
private class HideConfig(val hide: List<String> = emptyList())

@Serializable
private class HideVector(val name: String, val config: HideConfig, val fields: List<String>, val hides: Boolean)
