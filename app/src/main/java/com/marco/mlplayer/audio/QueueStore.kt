package com.marco.mlplayer.audio

import android.content.Context
import com.marco.mlplayer.util.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** La coda salvata su disco: riaprendo l'app si riparte dal brano e dal punto in cui si era. */
class QueueStore(context: Context) {
    class Saved(val ids: List<String>, val order: IntArray, val currentId: String, val positionMs: Long)

    private val file = File(context.filesDir, "queue.json")
    // preferenze a parte: la posizione si scrive spesso e il file resta piccolo
    private val sp = context.getSharedPreferences("mlplayer_queue", Context.MODE_PRIVATE)
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "coda").apply { priority = Thread.MIN_PRIORITY } }

    fun saveQueue(ids: List<String>, order: IntArray) {
        io.execute {
            try {
                val o = JSONObject().put("ids", JSONArray(ids)).put("order", JSONArray(order.toList()))
                val tmp = File(file.path + ".tmp")
                tmp.writeText(o.toString())
                tmp.renameTo(file)
            } catch (e: Exception) {
                AppLog.w("Audio", "Coda non salvata", e)
            }
        }
    }

    fun savePosition(id: String, positionMs: Long) {
        sp.edit().putString("id", id).putLong("pos", positionMs.coerceAtLeast(0L)).apply()
    }

    /** Da chiamare fuori dal thread dell'interfaccia. */
    fun load(): Saved? = try {
        val id = sp.getString("id", null)
        if (id == null || !file.exists()) null else {
            val o = JSONObject(file.readText())
            val ids = o.getJSONArray("ids").let { a -> List(a.length()) { a.getString(it) } }
            val order = o.getJSONArray("order").let { a -> IntArray(a.length()) { a.getInt(it) } }
            Saved(ids, order, id, sp.getLong("pos", 0L))
        }
    } catch (e: Exception) {
        AppLog.w("Audio", "Coda salvata non leggibile", e)
        null
    }
}
