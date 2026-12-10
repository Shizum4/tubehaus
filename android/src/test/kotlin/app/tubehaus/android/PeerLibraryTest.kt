package app.tubehaus.android

import app.tubehaus.data.Library
import app.tubehaus.data.Meta
import app.tubehaus.data.PeerLibrary
import app.tubehaus.data.capture
import app.tubehaus.data.merge
import app.tubehaus.data.toLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerLibraryTest {
    @Test
    fun deletionSurvivesReconnectWithAStaleCopyAndNewEditsTravelBothWays() {
        val song = Meta("liked", at = 1)
        val previous = Library(likes = listOf(song))
        val snapshot: PeerLibrary = emptyMap()
        val original = snapshot.capture(previous)
        val deleted = original.capture(Library())
        val offline = original.capture(previous.copy(wl = listOf(Meta("saved", at = 2))))
        val merged = deleted.merge(offline)
        assertEquals(merged, offline.merge(deleted))
        assertEquals(merged, merged.merge(merged))
        val synced = merged.toLibrary(previous)
        assertTrue(synced.likes.isEmpty())
        assertEquals(listOf("saved"), synced.wl.map { it.id })
    }
}
