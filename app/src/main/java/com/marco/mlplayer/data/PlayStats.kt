package com.marco.mlplayer.data

import android.content.Context
import com.marco.mlplayer.util.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Quante volte e quando si è ascoltato ogni brano (solo sul telefono), per le liste automatiche. */
class PlayStats(context: Context) {
    class Entry(val count: Int, val last: Long)

    private val file = File(context.filesDir, "playstats.json")
    private val map = ConcurrentHashMap<String, Entry>()
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "ascolti").apply { priority = Thread.MIN_PRIORITY } }

    val isEmpty: Boolean get() = map.isEmpty()

    /** Da chiamare fuori dal thread dell'interfaccia. */
    fun load() {
        try {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            for (k in o.keys()) {
                val a = o.getJSONArray(k)
                map.putIfAbsent(k, Entry(a.getInt(0), a.getLong(1)))
            }
        } catch (e: Exception) {
            AppLog.w("Libreria", "Ascolti non leggibili", e)
        }
    }

    fun add(id: String) {
        map[id] = Entry((map[id]?.count ?: 0) + 1, System.currentTimeMillis())
        io.execute {
            try {
                val o = JSONObject()
                for ((k, v) in map) o.put(k, JSONArray().put(v.count).put(v.last))
                val tmp = File(file.path + ".tmp")
                tmp.writeText(o.toString())
                tmp.renameTo(file)
            } catch (e: Exception) {
                AppLog.w("Libreria", "Ascolti non salvati", e)
            }
        }
    }

    fun recent(tracks: List<Track>, max: Int): List<Track> =
        tracks.mapNotNull { t -> map[t.id]?.let { t to it.last } }.sortedByDescending { it.second }.take(max).map { it.first }

    fun mostPlayed(tracks: List<Track>, max: Int): List<Track> =
        tracks.mapNotNull { t -> map[t.id]?.let { t to it } }
            .sortedWith(compareByDescending<Pair<Track, Entry>> { it.second.count }.thenByDescending { it.second.last })
            .take(max).map { it.first }
}
