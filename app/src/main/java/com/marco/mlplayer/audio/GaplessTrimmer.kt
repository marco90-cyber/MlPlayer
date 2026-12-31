package com.marco.mlplayer.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Toglie dal PCM il silenzio aggiunto dai codec (ritardo all'inizio e riempimento alla fine di MP3 e AAC),
 * così due brani attaccati restano attaccati. Va fatto PRIMA del DSP: il ricampionatore cambia il numero
 * di campioni e con l'uscita float Media3 non taglia nulla.
 *
 * Gli ultimi [padding] frame restano sempre in attesa: se arriva altro audio escono, se il brano finisce
 * vengono scartati.
 */
class GaplessTrimmer {
    private var frameBytes = 4
    private var skipBytes = 0
    private var holdMax = 0
    private var hold = ByteArray(0)
    private var held = 0
    private var fed = false

    /** Frame tolti dall'inizio del brano fino a ora. */
    var skippedFrames = 0
        private set

    /** Frame in attesa prima dell'ultima chiamata a [process]: servono a calcolare l'orario di ciò che esce. */
    var heldBefore = 0
        private set

    fun configure(delay: Int, padding: Int, bytesPerFrame: Int) {
        frameBytes = bytesPerFrame.coerceAtLeast(1)
        skipBytes = delay.coerceIn(0, MAX_FRAMES) * frameBytes
        holdMax = padding.coerceIn(0, MAX_FRAMES) * frameBytes
        if (hold.size < holdMax) hold = ByteArray(holdMax)
        held = 0
        skippedFrames = 0
        heldBefore = 0
        fed = false
    }

    /** Salto nel brano: quello in attesa non serve più; il taglio iniziale vale solo se non era ancora cominciato. */
    fun flush() {
        held = 0
        heldBefore = 0
        if (fed) skipBytes = 0
        skippedFrames = 0
    }

    /** Fine del brano: il riempimento in attesa si butta. */
    fun finish() {
        held = 0
    }

    /** Consuma tutto [input] e ritorna l'audio da suonare (può essere vuoto). Senza tagli ritorna [input]. */
    fun process(input: ByteBuffer): ByteBuffer {
        fed = true
        heldBefore = held / frameBytes
        if (skipBytes > 0) {
            val n = minOf(skipBytes, input.remaining())
            input.position(input.position() + n)
            skipBytes -= n
            skippedFrames += n / frameBytes
        }
        if (holdMax == 0) return input
        val emit = (held + input.remaining() - holdMax).coerceAtLeast(0)
        val out = ByteBuffer.allocateDirect(emit).order(ByteOrder.nativeOrder())
        val fromHold = minOf(emit, held)
        out.put(hold, 0, fromHold)
        System.arraycopy(hold, fromHold, hold, 0, held - fromHold)
        held -= fromHold
        val fromInput = emit - fromHold
        if (fromInput > 0) {
            val part = input.duplicate()
            part.limit(part.position() + fromInput)
            out.put(part)
            input.position(input.position() + fromInput)
        }
        val rest = input.remaining()
        input.get(hold, held, rest)
        held += rest
        out.flip()
        return out
    }

    private companion object {
        /** Oltre questo (circa mezzo secondo) il valore scritto nel file non è credibile. */
        const val MAX_FRAMES = 24_000
    }
}
