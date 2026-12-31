package com.marco.mlplayer.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GaplessTrimmerTest {
    /** Un brano mono a 16 bit con i valori [from]..[to], a pezzi di [chunk] campioni. */
    private fun feed(t: GaplessTrimmer, from: Int, to: Int, chunk: Int): List<Int> {
        val out = ArrayList<Int>()
        for (part in (from..to).chunked(chunk)) {
            val b = ByteBuffer.allocateDirect(part.size * 2).order(ByteOrder.nativeOrder())
            part.forEach { b.putShort(it.toShort()) }
            b.flip()
            val r = t.process(b).order(ByteOrder.nativeOrder())
            while (r.remaining() >= 2) out += r.short.toInt()
            assertEquals(0, b.remaining())
        }
        return out
    }

    @Test
    fun `toglie inizio e fine con ogni dimensione dei pezzi`() {
        for (chunk in listOf(1, 3, 7, 10, 64, 1000)) {
            val t = GaplessTrimmer()
            t.configure(delay = 10, padding = 25, bytesPerFrame = 2)
            val out = feed(t, 1, 200, chunk)
            t.finish()
            assertArrayEquals("pezzi di $chunk", (11..175).toList().toIntArray(), out.toIntArray())
        }
    }

    @Test
    fun `due brani attaccati senza buchi`() {
        val t = GaplessTrimmer()
        t.configure(5, 8, 2)
        val a = feed(t, 1, 100, 9)
        t.configure(5, 8, 2)   // il cambio brano butta il riempimento del primo
        val b = feed(t, 201, 300, 9)
        assertArrayEquals(((6..92) + (206..292)).toIntArray(), (a + b).toIntArray())
    }

    @Test
    fun `senza tagli passa lo stesso buffer`() {
        val t = GaplessTrimmer()
        t.configure(0, 0, 4)
        val b = ByteBuffer.allocateDirect(64)
        assertSame(b, t.process(b))
    }

    @Test
    fun `dopo un salto non taglia l'inizio`() {
        val t = GaplessTrimmer()
        t.configure(50, 4, 2)
        feed(t, 1, 20, 20)
        t.flush()
        val out = feed(t, 101, 120, 20)
        assertArrayEquals((101..116).toList().toIntArray(), out.toIntArray())
    }

    @Test
    fun `l'orario torna contando saltati e in attesa`() {
        val t = GaplessTrimmer()
        t.configure(10, 6, 2)
        assertEquals(0, t.skippedFrames)
        feed(t, 1, 20, 20)
        assertEquals(10, t.skippedFrames)
        feed(t, 21, 40, 20)
        // il primo campione uscito ora è il 15: 21 - 6 in attesa
        assertEquals(6, t.heldBefore)
    }
}
