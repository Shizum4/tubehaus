package app.tubehaus.android

import app.tubehaus.engine.parse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneYouTubeAccountTest {
    @Test
    fun acceptsPlaylistIdAndVerifiedProviderLinks() {
        val id = "PL1234567890abcdef"
        assertEquals(id, parsePlaylistId(id))
        assertEquals(id, parsePlaylistId("https://music.youtube.com/playlist?list=$id"))
        assertNull(parsePlaylistId("https://music.youtube.com.example.com/playlist?list=$id"))
        assertNull(parsePlaylistId("http://music.youtube.com/playlist?list=$id"))
        assertNull(parsePlaylistId("https://music.youtube.com/playlist?list=LM"))
    }

    @Test
    fun onlyVerifiedNonLiveMusicMayBeSent() {
        assertTrue(verifiedMusicVideo(parse("""{"microformat":{"playerMicroformatRenderer":{"category":"Music"}}}""")))
        assertFalse(verifiedMusicVideo(parse("""{"microformat":{"playerMicroformatRenderer":{"category":"Gaming"}}}""")))
        assertFalse(verifiedMusicVideo(parse("""{"microformat":{"playerMicroformatRenderer":{"category":"Music","liveBroadcastDetails":{"isLiveNow":true}}}}""")))
        assertFalse(verifiedMusicVideo(parse("{}")))
    }
}
