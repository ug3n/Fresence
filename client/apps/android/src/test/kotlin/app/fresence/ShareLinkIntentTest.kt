package app.fresence

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShareLinkIntentTest {
    @Test
    fun manifestVerifiesTheShareLinkHostAndPath() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val filters = Regex("""<intent-filter([^>]*)>(.*?)</intent-filter>""", RegexOption.DOT_MATCHES_ALL).findAll(manifest).toList()
        val share = filters.single { """android:scheme="https"""" in it.groupValues[2] }
        assertTrue("""android:autoVerify="true"""" in share.groupValues[1])
        assertTrue("""android:host="fresence.ug3n.com"""" in share.groupValues[2])
        assertTrue("""android:path="/join"""" in share.groupValues[2])
        assertTrue("android.intent.category.BROWSABLE" in share.groupValues[2])
        assertTrue(filters.any { """android:scheme="fresence"""" in it.groupValues[2] })
    }

    @Test
    fun photosCanBeSharedToTheEnabledShareActivity() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val activity = Regex("""<activity\s[^>]*android:name="\.PhotoShareActivity".*?</activity>""", RegexOption.DOT_MATCHES_ALL)
            .find(manifest)?.value.orEmpty()
        assertTrue("android.intent.action.SEND" in activity)
        assertTrue("""android:mimeType="image/*"""" in activity)
        assertFalse("""android:enabled="false"""" in activity)
    }
}
