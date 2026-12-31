package com.marco.mlplayer.audio

import kotlin.random.Random

/** Conti sull'ordine di «Casuale»: una lista di posizioni della coda nell'ordine in cui suonano. */
object QueueOrder {

    /** Ordine a caso che comincia da [first]: così si sentono tutti i brani, non solo quelli capitati dopo. */
    fun shuffled(size: Int, first: Int, random: Random = Random.Default): IntArray {
        if (size <= 0) return IntArray(0)
        val start = first.coerceIn(0, size - 1)
        val rest = (0 until size).filter { it != start }.shuffled(random)
        return (listOf(start) + rest).toIntArray()
    }

    /**
     * [count] brani nuovi entrano nella coda alla posizione [at]. Nell'ordine di riproduzione vanno
     * subito dopo il brano [after] (posizione di prima dell'inserimento), oppure in fondo se è null.
     */
    fun insert(order: IntArray, at: Int, count: Int, after: Int?): IntArray {
        val moved = order.map { if (it >= at) it + count else it }.toMutableList()
        val place = if (after == null) -1 else order.indexOf(after)
        val new = (at until at + count).toList()
        if (place < 0) moved.addAll(new) else moved.addAll(place + 1, new)
        return moved.toIntArray()
    }

    fun move(order: IntArray, from: Int, to: Int): IntArray {
        if (from !in order.indices || to !in order.indices) return order
        val l = order.toMutableList()
        l.add(to, l.removeAt(from))
        return l.toIntArray()
    }

    /** True se [order] contiene ogni posizione da 0 a [size]-1 una volta sola. */
    fun isValid(order: IntArray, size: Int): Boolean =
        order.size == size && order.toHashSet().size == size && order.all { it in 0 until size }
}
