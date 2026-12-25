package app.fresence.platform.collect

import fresence.content.v1.GameArt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val ICON = "https://play-lh.googleusercontent.com/-b6afYVP9kkzaFgDT3bZpGy2ugh1AjzCiXS0o9aZw7bIZ5rCb3Bp8YAwIxyMjUGLjl1pD6ZFGxeKKGlXBw950g"
private const val FEATURE = "https://play-lh.googleusercontent.com/eSnzBFx_WUNpLejMz2SoEnI80rjpGz0B9dNRpbi0w8ZWxrpe6_qEZs9D3rAyfJuch-rkHqeANogKVlMyks3MXsk"
private const val RECOMMENDED = "https://play-lh.googleusercontent.com/z0rspJKftanEI7MA4WOdypbaaHfeKy4UjoawRGKf4Ys3v6LrrcleZWOfms7XK-J33Oqyfm3DlFd4Z_eKWafVFg"

private val listing = """
    <meta property="og:title" content="Subway Surfers - Apps on Google Play">
    <meta property="og:image" content="$ICON=s0-br30">
    [null,2,[1080,2212],[null,null,"https://play-lh.googleusercontent.com/t0eJqWkGnQXIkNoQF7lN9g"]]
    "SYBO Games","1,000,000,000+",null,"",null,null,null,null,[null,2,[500,1024],[null,null,"$FEATURE"],null,[53,52,51,255]]
    [null,2,[500,1024],[null,null,"$RECOMMENDED"],null,[254,222,41,255]]
""".trimIndent()

class PlayStoreArtTest {
    @Test
    fun `icon is the cover and the listing's own feature graphic is the header`() {
        assertEquals(GameArt(cover = "$ICON=s512", header_ = "$FEATURE=w1024-h500"), parsePlayListing(listing))
    }

    @Test
    fun `page without store images has no art`() {
        assertNull(parsePlayListing("<html><head><title>Not Found</title></head></html>"))
    }
}
