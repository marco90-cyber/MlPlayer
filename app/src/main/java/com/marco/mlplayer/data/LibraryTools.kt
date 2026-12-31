package com.marco.mlplayer.data

import java.text.Normalizer

private val MARKS = Regex("\\p{M}+")

/** Minuscole e senza accenti: "Perché" si trova anche scrivendo "perche". */
fun foldText(s: String): String =
    MARKS.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "").trim()

/** Lettera per lo scorrimento veloce: A-Z oppure # per numeri e simboli. */
fun indexLetter(s: String): String {
    val c = foldText(s).firstOrNull() ?: return "#"
    return if (c.isLetter()) c.uppercase() else "#"
}

enum class SongSort(val label: String) {
    Title("Titolo"), Artist("Artista"), Album("Album"), Added("Aggiunti di recente"),
    Year("Anno (dal più nuovo)"), Duration("Durata (dal più lungo)");

    fun apply(tracks: List<Track>): List<Track> = when (this) {
        Title -> tracks   // la libreria è già in ordine di titolo
        Artist -> tracks.sortedByFolded { it.artist }
        Album -> tracks.sortedWith(compareBy({ it.discNo }, { it.trackNo })).sortedByFolded { it.album }
        Added -> tracks.sortedByDescending { it.added }
        Year -> tracks.sortedByDescending { it.year }
        Duration -> tracks.sortedByDescending { it.durationMs }
    }

    /** Il testo da cui prendere la lettera nello scorrimento veloce (null = nessuna lettera). */
    fun letterOf(t: Track): String? = when (this) {
        Title -> t.title
        Artist -> t.artist
        Album -> t.album
        else -> null
    }

    companion object {
        fun of(i: Int) = entries.getOrElse(i) { Title }
    }
}

enum class AlbumSort(val label: String) {
    Title("Titolo"), Artist("Artista"), Added("Aggiunti di recente"), Year("Anno (dal più nuovo)");

    fun apply(albums: List<Album>): List<Album> = when (this) {
        Title -> albums
        Artist -> albums.sortedByFolded { it.artist }
        Added -> albums.sortedByDescending { a -> a.tracks.maxOf { it.added } }
        Year -> albums.sortedByDescending { a -> a.tracks.maxOf { it.year } }
    }

    fun letterOf(a: Album): String? = when (this) {
        Title -> a.title
        Artist -> a.artist
        else -> null
    }

    companion object {
        fun of(i: Int) = entries.getOrElse(i) { Title }
    }
}

/** Ordina per testo senza accenti, calcolandolo una volta sola per elemento. */
private fun <T> List<T>.sortedByFolded(key: (T) -> String): List<T> =
    map { it to foldText(key(it)) }.sortedBy { it.second }.map { it.first }

/** Ricerca nella libreria: ogni parola scritta deve comparire, in qualunque ordine. */
class LibraryIndex(tracks: List<Track>, albums: List<Album>, artists: List<Artist>) {
    private class Row<T>(val item: T, val name: String, val all: String)

    private val tracks = tracks.map { Row(it, foldText(it.title), foldText("${it.title} ${it.artist} ${it.album}")) }
    private val albums = albums.map { Row(it, foldText(it.title), foldText("${it.title} ${it.artist}")) }
    private val artists = artists.map { val n = foldText(it.name); Row(it, n, n) }

    class Results(val artists: List<Artist>, val albums: List<Album>, val tracks: List<Track>) {
        val isEmpty: Boolean get() = artists.isEmpty() && albums.isEmpty() && tracks.isEmpty()
    }

    fun search(query: String): Results {
        val q = foldText(query)
        val words = q.split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return Results(emptyList(), emptyList(), emptyList())
        return Results(find(artists, q, words, 5), find(albums, q, words, 8), find(tracks, q, words, 200))
    }

    /** Prima i nomi che cominciano con quello che si è scritto, poi quelli che lo contengono, poi gli altri. */
    private fun <T> find(rows: List<Row<T>>, q: String, words: List<String>, max: Int): List<T> =
        rows.filter { r -> words.all { it in r.all } }
            .sortedBy { r -> if (r.name.startsWith(q)) 0 else if (q in r.name) 1 else 2 }
            .take(max).map { it.item }
}
