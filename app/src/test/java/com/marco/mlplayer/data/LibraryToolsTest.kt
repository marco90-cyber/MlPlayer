package com.marco.mlplayer.data

import com.marco.mlplayer.util.longDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryToolsTest {
    private fun track(title: String, artist: String, album: String = "A", year: Int = 0, added: Long = 0, no: Int = 0) = Track(
        id = title, uri = title, title = title, artist = artist, album = album, albumArtist = "", genre = "",
        durationMs = 1000, trackNo = no, discNo = 0, year = year, sampleRate = 44100, bits = 16, bitrateKbps = 0,
        ext = "flac", size = 0, modified = 0, albumKey = album, added = added,
    )

    private val tracks = listOf(
        track("Adagio", "Zucchero", "Oro", 1990, 5, 2),
        track("Perché no", "Battisti", "Donna", 1978, 9, 1),
        track("Il mio canto libero", "Battisti", "Canto", 1972, 1, 1),
    )
    private val index = LibraryIndex(tracks, listOf(Album("o", "Oro", "Zucchero", tracks.take(1))), listOf(Artist("Battisti", emptyList())))

    @Test
    fun `cerca senza accenti e in qualunque ordine`() {
        assertEquals("Perché no", index.search("PERCHE").tracks.single().title)
        assertEquals("Il mio canto libero", index.search("battisti canto lib").tracks.single().title)
        assertEquals(1, index.search("batt").artists.size)
        assertEquals("Oro", index.search("oro zucch").albums.single().title)
        assertTrue(index.search("   ").isEmpty)
        assertTrue(index.search("xyz").isEmpty)
    }

    @Test
    fun `prima i titoli che cominciano come la ricerca`() {
        val l = listOf(track("Un amore", "X"), track("Amore mio", "Y"), track("Altro", "Amore"))
        assertEquals(listOf("Amore mio", "Un amore", "Altro"), LibraryIndex(l, emptyList(), emptyList()).search("amore").tracks.map { it.title })
    }

    @Test
    fun `ordinamenti`() {
        assertEquals(listOf("Battisti", "Battisti", "Zucchero"), SongSort.Artist.apply(tracks).map { it.artist })
        assertEquals("Perché no", SongSort.Added.apply(tracks).first().title)
        assertEquals("Adagio", SongSort.Year.apply(tracks).first().title)
        assertEquals(SongSort.Title, SongSort.of(99))
    }

    @Test
    fun `lettere e durate`() {
        assertEquals("E", indexLetter("È l'ora"))
        assertEquals("#", indexLetter("99 Luftballons"))
        assertEquals("#", indexLetter(""))
        assertEquals("1 min", longDuration(5_000))
        assertEquals("48 min", longDuration(48 * 60_000L))
        assertEquals("3 h 05 min", longDuration(185 * 60_000L))
    }
}
