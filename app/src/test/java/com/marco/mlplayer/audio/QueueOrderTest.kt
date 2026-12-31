package com.marco.mlplayer.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueOrderTest {
    @Test
    fun `casuale comincia dal brano scelto e li contiene tutti`() {
        for (first in 0 until 20) {
            val o = QueueOrder.shuffled(20, first)
            assertEquals(first, o[0])
            assertTrue(QueueOrder.isValid(o, 20))
        }
        assertEquals(0, QueueOrder.shuffled(0, 0).size)
    }

    @Test
    fun `riproduci dopo entra subito dopo il brano attuale`() {
        // coda 0..4, ordine mescolato, suona il 3; due brani nuovi alle posizioni 4 e 5
        val o = QueueOrder.insert(intArrayOf(2, 3, 0, 4, 1), at = 4, count = 2, after = 3)
        assertArrayEquals(intArrayOf(2, 3, 4, 5, 0, 6, 1), o)
        assertTrue(QueueOrder.isValid(o, 7))
    }

    @Test
    fun `in fondo alla coda`() {
        assertArrayEquals(intArrayOf(1, 0, 2, 3), QueueOrder.insert(intArrayOf(1, 0), at = 2, count = 2, after = null))
    }

    @Test
    fun `sposta`() {
        assertArrayEquals(intArrayOf(1, 2, 0, 3), QueueOrder.move(intArrayOf(0, 1, 2, 3), 0, 2))
        assertArrayEquals(intArrayOf(3, 0, 1, 2), QueueOrder.move(intArrayOf(0, 1, 2, 3), 3, 0))
        assertArrayEquals(intArrayOf(0, 1), QueueOrder.move(intArrayOf(0, 1), 0, 5))
    }

    @Test
    fun `ordine non valido`() {
        assertFalse(QueueOrder.isValid(intArrayOf(0, 0, 1), 3))
        assertFalse(QueueOrder.isValid(intArrayOf(0, 1), 3))
        assertFalse(QueueOrder.isValid(intArrayOf(0, 3, 1), 3))
    }
}
