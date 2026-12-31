package com.marco.mlplayer.audio

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import com.marco.mlplayer.automix.PlayableTrack
import com.marco.mlplayer.automix.analysis.AcousticSignatureExtractor
import com.marco.mlplayer.automix.analysis.AnalysisInput
import com.marco.mlplayer.automix.analysis.VocalSpan
import com.marco.mlplayer.automix.api.AutoMixPreferences
import com.marco.mlplayer.automix.engine.DualDeckTransportCoordinator
import com.marco.mlplayer.lyrics.LyricsProvider
import com.marco.mlplayer.lyrics.LyricsQuery
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.marco.mlplayer.data.Library
import com.marco.mlplayer.data.Settings
import com.marco.mlplayer.data.Track
import com.marco.mlplayer.util.AppLog
import com.marco.mlplayer.util.khz

/**
 * Motore audio condiviso da interfaccia e servizio in background.
 * ExoPlayer + equalizzatore DSP + uscita Hi-Res (float a 32 bit).
 */
class AudioEngine(
    private val app: Application,
    private val settings: Settings,
    private val library: Library,
) {
    val analyzer = Analyzer()

    /** Volume del timer di spegnimento: scende negli ultimi secondi (1 = normale). */
    private var sleepGain = 1f

    /** Ora (elapsedRealtime) in cui il timer ferma la musica, 0 = spento. */
    var sleepAt by mutableLongStateOf(0L)
        private set

    /** Il timer ferma la musica alla fine del brano in riproduzione. */
    var sleepAtTrackEnd by mutableStateOf(false)
        private set

    private val queueStore = QueueStore(app)

    /** Un lettore completo: AutoMix ne usa due e li scambia a metà passaggio. */
    private class Deck(
        val player: ExoPlayer,
        val processor: EqAudioProcessor,
        val sink: ProcessingAudioSink,
        val controls: FadingPlayer,
    )

    private lateinit var active: Deck
    private var standby: Deck? = null
    /** Il deck che sta sfumando dopo il passaggio di consegne. */
    private var fading: Deck? = null

    val eqProcessor: EqAudioProcessor get() = active.processor

    val outputMonitor = OutputMonitor(app)

    /** Uscite dirette (USB esclusiva, AudioTrack DIRECT, AAudio) e percorso del segnale. */
    val outputs = com.marco.mlplayer.audio.direct.DirectOutputs(app, settings)

    val player: ExoPlayer get() = active.player

    lateinit var eqSwitcher: DeviceEqSwitcher

    /** Player con le dissolvenze: lo usano i comandi dell'app e la sessione multimediale. */
    val controls: FadingPlayer get() = active.controls

    /** La sessione multimediale si sposta sul nuovo player quando AutoMix li scambia. */
    var onControlsChanged: ((Player) -> Unit)? = null

    private val playerListeners = ArrayList<Player.Listener>()

    private fun listen(l: Player.Listener) {
        playerListeners.add(l)
        player.addListener(l)
    }

    var currentTrack by mutableStateOf<Track?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var hiResNow by mutableStateOf(false)
        private set
    var audioInfo by mutableStateOf("")
        private set
    var queueIndex by mutableIntStateOf(0)
        private set
    var queueSize by mutableIntStateOf(0)
        private set
    var shuffleOn by mutableStateOf(settings.shuffle)
        private set
    var repeatMode by mutableIntStateOf(settings.repeatMode)
        private set
    var volume by mutableStateOf(settings.volume)
        private set

    /** Formato realmente aperto verso Android (AudioTrack), dichiarato da Media3. Vuoto = nessun dato. */
    var trackSampleRate by mutableIntStateOf(0)
        private set
    var trackEncoding by mutableStateOf("")
        private set
    var trackOffload by mutableStateOf(false)
        private set

    fun setAdaptiveOutput(on: Boolean) {
        settings.adaptiveOutput = on
    }

    /** AutoMix e le uscite dirette (o la ripetizione del brano) si escludono: accenderlo le spegne. */
    fun setAutoMix(on: Boolean) {
        if (on) {
            if (settings.directOutput) outputs.setDirectOutput(false)
            if (settings.usbExclusive) { settings.usbExclusive = false; outputs.usb.setWanted(false) }
            if (settings.bitPerfect) { settings.bitPerfect = false; outputs.usbBitPerfect.setEnabled(false) }
            if (player.repeatMode == Player.REPEAT_MODE_ONE) player.repeatMode = Player.REPEAT_MODE_OFF
        }
        settings.autoMix = on
        syncAutoMix()
    }

    private var queue by mutableStateOf<List<Track>>(emptyList())

    /** Cambia quando cambia l'ordine di riproduzione (coda modificata o «Casuale»). */
    var orderVersion by mutableIntStateOf(0)
        private set

    /** Posto del brano attuale nell'ordine in cui suonano (diverso da [queueIndex] con «Casuale»). */
    var playPosition by mutableIntStateOf(0)
        private set

    // ------------------------------------------------------------------ deck

    private fun createDeck(primary: Boolean): Deck {
        val processor = EqAudioProcessor(analyzer)
        processor.metering = primary
        processor.setSettings(settings.dsp)
        lateinit var sink: ProcessingAudioSink
        val factory = object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                val inner = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(true)
                    // con l'uscita float il cambio di tempo di AutoMix passa dall'AudioTrack
                    .setEnableAudioTrackPlaybackParams(true)
                    .build()
                // Il DSP gira prima del sink: il sink di Media3 salta i processori per il PCM 24/32 bit.
                return ProcessingAudioSink(inner, processor, outputMonitor, outputs, { settings.adaptiveOutput }) { settings.autoMix }
                    .also { sink = it }
            }
        }
        // FFmpeg (Jellyfin) solo per i formati che Android non sa decodificare (ALAC, APE, WavPack, DSD...)
        factory.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val exo = ExoPlayer.Builder(app, factory)
            // il focus audio e lo scollegamento delle cuffie li gestisce solo il deck attivo
            .setAudioAttributes(mediaAttributes, primary)
            .setHandleAudioBecomingNoisy(primary)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        exo.addAnalyticsListener(trackListener)
        val fader = FadingPlayer(exo, { settings.dsp.fades }) { settings.volume * sleepGain }
        if (primary) fader.refreshVolume() else exo.volume = 0f
        fader.onUserSeek = { coordinator.endTransition() }
        // il player costruisce il sink subito: serve per le prese di AutoMix
        return Deck(exo, processor, sink, fader)
    }

    private val mediaAttributes: AudioAttributes
        get() = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

    private val trackListener: AnalyticsListener by lazy {
        object : AnalyticsListener {
            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig,
            ) {
                trackSampleRate = audioTrackConfig.sampleRate
                trackEncoding = when (audioTrackConfig.encoding) {
                    C.ENCODING_PCM_16BIT -> "PCM 16 bit"
                    C.ENCODING_PCM_24BIT -> "PCM 24 bit"
                    C.ENCODING_PCM_32BIT -> "PCM 32 bit"
                    C.ENCODING_PCM_FLOAT -> "PCM float 32 bit"
                    else -> "codifica ${audioTrackConfig.encoding}"
                }
                trackOffload = audioTrackConfig.offload
                AppLog.i("Audio", "AudioTrack aperto: $trackSampleRate Hz, $trackEncoding, offload=$trackOffload")
            }
        }
    }

    // ------------------------------------------------------------------ AutoMix (motore di LastWave)

    private val autoMixPrefs = AutoMixPreferences()
    private val coordinator: DualDeckTransportCoordinator by lazy {
        DualDeckTransportCoordinator(autoMixPrefs, AcousticSignatureExtractor(app, ::vocalSpans)).also { c ->
            c.onPerformDeckSwap = { _, incoming -> swapDecks(incoming) }
            c.onTransitionComplete = {
                fading?.player?.run { stop(); clearMediaItems() }
                fading = null
            }
            c.analysisInput = { item ->
                item.localConfiguration?.uri?.let {
                    AnalysisInput(DefaultDataSource.Factory(app), DataSpec.Builder().setUri(it).build())
                }
            }
            c.deckSink = { exo -> listOfNotNull(active, standby, fading).firstOrNull { it.player === exo }?.sink?.takeIf { it.tapsAvailable }?.autoMixTaps }
        }
    }

    /** Situazione del passaggio, per l'etichetta e il popup del lettore. */
    val autoMixTelemetry get() = coordinator.telemetry

    val appContext: Context get() = app

    /** Brano della coda e sorgente con cui il popup di AutoMix ne disegna l'onda. */
    fun waveformSource(title: String, artist: String): Pair<MediaItem, androidx.media3.datasource.DataSource.Factory>? {
        val i = queue.indexOfFirst { it.title == title && it.artist == artist }
        if (i < 0 || i >= player.mediaItemCount) return null
        return player.getMediaItemAt(i) to DefaultDataSource.Factory(app)
    }

    private fun syncAutoMix() {
        autoMixPrefs.update(settings.autoMix, settings.autoMixSeconds, settings.autoMixBassSwap, settings.autoMixDj)
        mixHandler.removeCallbacks(mixTick)
        mixHandler.post(mixTick)
    }

    /** Le righe del testo sincronizzato: AutoMix evita di sovrapporre due voci. */
    private suspend fun vocalSpans(t: PlayableTrack, durationMs: Long): List<VocalSpan>? {
        val lyrics = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            LyricsProvider.Lrclib.fetch(LyricsQuery(t.title, t.artist, "", (durationMs / 1000).toInt(), sameDuration = true))
        } ?: return null
        if (!lyrics.synced) return null
        val lines = lyrics.lines.filter { it.text.isNotBlank() && it.start >= 0 }.sortedBy { it.start }
        return lines.mapIndexed { i, line ->
            val length = (line.end - line.start).takeIf { it > 0L }
                ?: lines.getOrNull(i + 1)?.let { (it.start - line.start).coerceIn(500L, 6_000L) }
                ?: 3_500L
            VocalSpan(line.start, line.start + length)
        }
    }

    private val mixHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val mixTick: Runnable = object : Runnable {
        override fun run() {
            val fine = mixStep()
            if (player.isPlaying || coordinator.isBlending) mixHandler.postDelayed(this, if (fine) 60L else 500L)
        }
    }

    /** Un giro di AutoMix: prepara il deck in attesa e passa la situazione al motore. True se serve un passo fitto. */
    private fun mixStep(): Boolean {
        autoMixPrefs.update(settings.autoMix, settings.autoMixSeconds, settings.autoMixBassSwap, settings.autoMixDj)
        coordinator.setBaseVolume(settings.volume * sleepGain)
        coordinator.updateHardwareBypassState(
            settings.directOutput || settings.usbExclusive || settings.bitPerfect || player.pauseAtEndOfMediaItems
        )
        if (!settings.autoMix) {
            if (!coordinator.isBlending) standby?.player?.run { if (mediaItemCount > 0) { stop(); clearMediaItems() } }
            return false
        }
        val p = player
        val nextIndex = p.nextMediaItemIndex
        val nextItem = if (nextIndex != C.INDEX_UNSET && nextIndex < p.mediaItemCount) p.getMediaItemAt(nextIndex) else null
        val duration = p.duration.takeIf { it > 0L } ?: 0L
        val position = p.currentPosition.coerceAtLeast(0L)
        if (!coordinator.isBlending && nextItem != null && duration > 0 && position >= ARM_AFTER_MS && p.repeatMode != Player.REPEAT_MODE_ONE) {
            arm(nextIndex, nextItem)
        }
        val laterIndex = if (nextItem == null) C.INDEX_UNSET
            else p.currentTimeline.getNextWindowIndex(nextIndex, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
        val hasLater = laterIndex != C.INDEX_UNSET && laterIndex < p.mediaItemCount
        coordinator.onTick(
            DualDeckTransportCoordinator.Tick(
                primary = p,
                standby = standby?.player,
                current = queue.getOrNull(p.currentMediaItemIndex)?.let(::playable),
                currentItem = p.currentMediaItem,
                next = queue.getOrNull(nextIndex)?.let(::playable),
                nextItem = nextItem,
                positionMs = position,
                durationMs = duration,
                later = if (hasLater) queue.getOrNull(laterIndex)?.let(::playable) else null,
                laterItem = if (hasLater) p.getMediaItemAt(laterIndex) else null,
            )
        )
        return coordinator.needsFineTicks(position)
    }

    private fun playable(t: Track) = PlayableTrack(
        title = t.title,
        artist = t.artist,
        artworkUrl = library.trackCoverFile(t)?.let { Uri.fromFile(it).toString() }.orEmpty(),
        durationMs = t.durationMs.takeIf { it > 0 },
    )

    /** Mette la coda sul deck in attesa, fermo sul brano successivo, così ha tempo di caricarlo. */
    private fun arm(nextIndex: Int, nextItem: MediaItem) {
        val deck = standby ?: createDeck(primary = false).also { standby = it }
        val s = deck.player
        if (s.mediaItemCount == player.mediaItemCount && s.currentMediaItemIndex == nextIndex &&
            s.currentMediaItem?.mediaId == nextItem.mediaId && s.playbackState != Player.STATE_IDLE
        ) return
        s.volume = 0f
        s.pause()
        s.playbackParameters = player.playbackParameters
        s.setMediaItems((0 until player.mediaItemCount).map(player::getMediaItemAt), nextIndex, 0L)
        s.prepare()
    }

    /** Il deck entrante diventa quello attivo: interfaccia, notifica e Android Auto lo seguono. */
    private fun swapDecks(incoming: ExoPlayer) {
        val new = standby?.takeIf { it.player === incoming } ?: return
        val old = active
        val o = old.player
        // stesso ordine di riproduzione, anche con «Casuale»
        val order = ArrayList<Int>()
        val timeline = o.currentTimeline
        var i = timeline.getFirstWindowIndex(o.shuffleModeEnabled)
        while (i != C.INDEX_UNSET) {
            order.add(i)
            i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, o.shuffleModeEnabled)
        }
        if (order.size == incoming.mediaItemCount && order.isNotEmpty()) {
            incoming.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), System.nanoTime()))
        }
        incoming.shuffleModeEnabled = o.shuffleModeEnabled
        incoming.repeatMode = o.repeatMode
        incoming.pauseAtEndOfMediaItems = o.pauseAtEndOfMediaItems
        o.pauseAtEndOfMediaItems = false
        val playing = o.playWhenReady
        playerListeners.forEach(o::removeListener)
        old.controls.resetFade()
        new.controls.resetFade()
        old.processor.metering = false
        new.processor.metering = true
        new.processor.listenVolume = old.processor.listenVolume
        o.repeatMode = Player.REPEAT_MODE_OFF
        o.shuffleModeEnabled = false
        o.setHandleAudioBecomingNoisy(false)
        o.setAudioAttributes(mediaAttributes, false)
        active = new
        standby = old
        fading = old
        incoming.setAudioAttributes(mediaAttributes, true)
        incoming.setHandleAudioBecomingNoisy(true)
        if (playing) incoming.play() else incoming.pause()
        playerListeners.forEach(incoming::addListener)
        onControlsChanged?.invoke(new.controls)
        // gli avvisi già passati sul nuovo player si ripetono a mano
        val item = incoming.currentMediaItem
        val tracks = incoming.currentTracks
        playerListeners.forEach {
            it.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            it.onTracksChanged(tracks)
            it.onIsPlayingChanged(incoming.isPlaying)
        }
    }

    /** Brani della coda, nell'ordine in cui sono stati messi. */
    val queueTracks: List<Track> get() = queue

    /** Posizioni della coda nell'ordine in cui suonano (per la schermata Coda). */
    fun playOrder(): IntArray {
        val n = player.mediaItemCount
        if (!player.shuffleModeEnabled) return IntArray(n) { it }
        val order = IntArray(n)
        val timeline = player.currentTimeline
        var i = timeline.getFirstWindowIndex(true)
        var k = 0
        while (i != C.INDEX_UNSET && k < n) {
            order[k++] = i
            i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
        }
        return if (k == n) order else IntArray(n) { it }
    }

    private fun setPlayOrder(order: IntArray) {
        if (!QueueOrder.isValid(order, player.mediaItemCount)) return
        player.setShuffleOrder(DefaultShuffleOrder(order, System.nanoTime()))
    }

    /** «Casuale» comincia dal brano attuale: tutti gli altri vengono dopo e nessuno resta indietro. */
    private fun reshuffle() = setPlayOrder(QueueOrder.shuffled(player.mediaItemCount, player.currentMediaItemIndex))

    /** La coda è cambiata: il deck in attesa di AutoMix va ricaricato, l'ordine salvato e ridisegnato. */
    private fun queueChanged() {
        updateCurrent()
        orderVersion++
        saveHandler.removeCallbacks(saveQueue)
        saveHandler.postDelayed(saveQueue, 400)
    }

    private fun dropStandby() {
        coordinator.endTransition()
        standby?.player?.clearMediaItems()
    }

    private val saveHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val saveQueue = Runnable {
        queueStore.saveQueue(queue.map { it.id }, if (player.shuffleModeEnabled) playOrder() else IntArray(0))
        savePosition()
    }

    private fun savePosition() {
        currentTrack?.let { queueStore.savePosition(it.id, player.currentPosition) }
    }

    /**
     * All'apertura dell'app rimette la coda di prima, ferma nel punto in cui era.
     * Il file si apre solo quando si preme play (niente DAC occupato per niente).
     */
    suspend fun restoreQueue() {
        if (queue.isNotEmpty()) return
        val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { queueStore.load() } ?: return
        val byId = library.tracks.associateBy { it.id }
        val tracks = saved.ids.mapNotNull { byId[it] }
        val index = tracks.indexOfFirst { it.id == saved.currentId }
        if (index < 0 || queue.isNotEmpty()) return
        queue = tracks
        player.setMediaItems(tracks.map { toMediaItem(it) }, index, saved.positionMs)
        if (player.shuffleModeEnabled) {
            if (QueueOrder.isValid(saved.order, tracks.size)) setPlayOrder(saved.order) else reshuffle()
        }
        updateCurrent()
        orderVersion++
        AppLog.i("Audio", "Coda ripresa: ${tracks.size} brani, dal #$index")
    }

    /** Mette [tracks] subito dopo il brano attuale ([next]) oppure in fondo alla coda. */
    fun enqueue(tracks: List<Track>, next: Boolean) {
        if (tracks.isEmpty()) return
        if (queue.isEmpty()) {
            playQueue(tracks, 0)
            return
        }
        dropStandby()
        val current = player.currentMediaItemIndex
        val at = if (next) current + 1 else queue.size
        val order = if (player.shuffleModeEnabled) playOrder() else null
        queue = queue.toMutableList().apply { addAll(at, tracks) }
        player.addMediaItems(at, tracks.map { toMediaItem(it) })
        if (order != null) setPlayOrder(QueueOrder.insert(order, at, tracks.size, if (next) current else null))
        queueChanged()
    }

    fun removeFromQueue(index: Int) {
        if (index !in queue.indices || queue.size != player.mediaItemCount) return
        dropStandby()
        if (queue.size == 1) player.stop()
        queue = queue.toMutableList().apply { removeAt(index) }
        player.removeMediaItem(index)
        queueChanged()
    }

    /** Sposta un brano nell'ordine di riproduzione: con «Casuale» cambia solo l'ordine mescolato. */
    fun moveInOrder(from: Int, to: Int) {
        val n = queue.size
        if (from == to || from !in 0 until n || to !in 0 until n || n != player.mediaItemCount) return
        dropStandby()
        if (player.shuffleModeEnabled) {
            setPlayOrder(QueueOrder.move(playOrder(), from, to))
        } else {
            queue = queue.toMutableList().apply { add(to, removeAt(from)) }
            player.moveMediaItem(from, to)
        }
        queueChanged()
    }

    // ------------------------------------------------------------------ timer di spegnimento

    val sleepActive: Boolean get() = sleepAt > 0L || sleepAtTrackEnd

    fun startSleepTimer(minutes: Int) {
        cancelSleepTimer()
        sleepAt = android.os.SystemClock.elapsedRealtime() + minutes * 60_000L
        saveHandler.post(sleepTick)
        AppLog.i("Audio", "Timer di spegnimento: $minutes minuti")
    }

    fun sleepAtEndOfTrack() {
        cancelSleepTimer()
        dropStandby()
        sleepAtTrackEnd = true
        player.pauseAtEndOfMediaItems = true
        AppLog.i("Audio", "Timer di spegnimento: fine del brano")
    }

    fun cancelSleepTimer() {
        saveHandler.removeCallbacks(sleepTick)
        sleepAt = 0L
        sleepAtTrackEnd = false
        player.pauseAtEndOfMediaItems = false
        if (sleepGain != 1f) {
            sleepGain = 1f
            coordinator.setBaseVolume(settings.volume)
            controls.refreshVolume()
        }
    }

    private val sleepTick: Runnable = object : Runnable {
        override fun run() {
            if (sleepAt == 0L) return
            val left = sleepAt - android.os.SystemClock.elapsedRealtime()
            when {
                left <= 0L -> {
                    if (player.playWhenReady) controls.pause()
                    sleepAt = 0L
                    // il volume torna normale solo quando la musica è ferma
                    saveHandler.postDelayed({ if (!sleepActive) cancelSleepTimer() }, 600)
                }
                left <= SLEEP_FADE_MS -> {
                    val x = left.toFloat() / SLEEP_FADE_MS
                    sleepGain = x * x
                    controls.refreshVolume()
                    saveHandler.postDelayed(this, 100)
                }
                else -> saveHandler.postDelayed(this, (left - SLEEP_FADE_MS).coerceIn(100L, 30_000L))
            }
        }
    }

    // ------------------------------------------------------------------ ascolti

    private var heardId: String? = null
    private var heardMs = 0L

    /** Un brano vale come ascoltato dopo 30 secondi di musica (o metà, se è più corto). */
    private fun countListening(ms: Long) {
        val t = currentTrack ?: return
        if (heardId != t.id) {
            heardId = t.id
            heardMs = 0L
        }
        val need = if (t.durationMs in 1..59_999) t.durationMs / 2 else 30_000L
        val before = heardMs
        heardMs += ms
        if (before < need && heardMs >= need) library.stats.add(t.id)
    }

    /** Il brano che parte dopo quello attuale, rispettando mescola e ripetizione (null a fine coda). */
    fun upNext(): Track? {
        val i = player.nextMediaItemIndex
        return if (i == C.INDEX_UNSET) null else queue.getOrNull(i)
    }
    private var consecutiveErrors = 0
    private var runtimeSampleRate = 0
    private var runtimePcmBits = 0
    private var runtimeBitrate = 0
    private var controllerFuture: Any? = null

    init {
        active = createDeck(primary = true)

        player.shuffleModeEnabled = settings.shuffle
        player.repeatMode = when (settings.repeatMode) {
            1 -> Player.REPEAT_MODE_ALL
            2 -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        eqProcessor.setSettings(settings.dsp)
        var lastRgMode = settings.dsp.replayGain
        settings.onDspChanged = { cfg ->
            eqProcessor.setSettings(cfg)
            standby?.processor?.setSettings(cfg)
            if (cfg.replayGain != lastRgMode) {
                lastRgMode = cfg.replayGain
                if (cfg.replayGain != ReplayGain.OFF) planScans()
            }
        }
        // ogni uscita ha il suo equalizzatore
        eqSwitcher = DeviceEqSwitcher(app, settings, outputMonitor, outputs)
        outputMonitor.onRefreshed = { eqSwitcher.check() }
        // l'uscita si può cambiare anche dal pannello di Android: la ricontrollo mentre suona
        val mainH = android.os.Handler(android.os.Looper.getMainLooper())
        var started = false
        var ticks = 0
        val watchRoute = object : Runnable {
            override fun run() {
                if (!player.isPlaying) return
                outputMonitor.refresh()
                if (started) {
                    countListening(3000)
                    if (++ticks % 3 == 0) savePosition()
                }
                started = true
                mainH.postDelayed(this, 3000)
            }
        }
        listen(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                mainH.removeCallbacks(watchRoute)
                started = false
                if (isPlaying) mainH.post(watchRoute) else savePosition()
            }
        })

        // la loudness segue il volume del telefono
        outputMonitor.onKindChanged = { updateListenVolume() }
        updateListenVolume()
        app.contentResolver.registerContentObserver(
            android.provider.Settings.System.CONTENT_URI, true,
            object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = updateListenVolume()
            }
        )

        listen(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) cancelSleepTimer()
                AppLog.i("Audio", "playWhenReady=$playWhenReady, motivo=$reason (1=utente 2=perdita focus audio 3=scollegamento/noisy 4=remoto 5=fine brano)")
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                AppLog.i("Audio", "Riproduzione sospesa: motivo=$playbackSuppressionReason")
            }

            override fun onIsPlayingChanged(isPlayingNow: Boolean) {
                isPlaying = isPlayingNow
                AppLog.d("Audio", "isPlaying=$isPlayingNow")
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) heardId = null
                updateCurrent()
                savePosition()
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (externalQueue && player.mediaItemCount == queue.size && queue.isNotEmpty()) {
                    externalQueue = false
                    if (player.shuffleModeEnabled) reshuffle()
                    queueChanged()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                for (g in tracks.groups) {
                    if (g.type == C.TRACK_TYPE_AUDIO && g.isSelected && g.length > 0) {
                        val f = g.getTrackFormat(0)
                        runtimeSampleRate = if (f.sampleRate > 0) f.sampleRate else 0
                        runtimeBitrate = if (f.bitrate > 0) f.bitrate / 1000 else 0
                        runtimePcmBits = when (f.pcmEncoding) {
                            C.ENCODING_PCM_16BIT -> 16
                            C.ENCODING_PCM_24BIT -> 24
                            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32
                            else -> 0
                        }
                        AppLog.i(
                            "Audio",
                            "Formato: ${f.sampleMimeType} ${f.sampleRate} Hz, ${f.channelCount} ch, " +
                                "pcm=${f.pcmEncoding}, bitrate=${f.bitrate}"
                        )
                        break
                    }
                }
                updateCurrent()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                shuffleOn = shuffleModeEnabled
                settings.shuffle = shuffleModeEnabled
                if (shuffleModeEnabled) reshuffle()
                queueChanged()
            }

            override fun onRepeatModeChanged(mode: Int) {
                val v = when (mode) {
                    Player.REPEAT_MODE_ALL -> 1
                    Player.REPEAT_MODE_ONE -> 2
                    else -> 0
                }
                repeatMode = v
                if (mode == Player.REPEAT_MODE_ONE) settings.autoMix = false
                settings.repeatMode = v
            }

            override fun onPlayerError(error: PlaybackException) {
                AppLog.e("Audio", "Errore di riproduzione: ${error.errorCodeName}", error)
                val sinkError = error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
                if (sinkError && settings.adaptiveOutput && !outputMonitor.safeMode) {
                    // il dispositivo ha rifiutato il formato scelto: riprovo con 16 bit a 44,1/48 kHz
                    outputMonitor.safeMode = true
                    AppLog.w("Audio", "Uscita rifiutata dal dispositivo: riprovo in modalità prudente (16 bit, 44,1/48 kHz)")
                    val pos = player.currentPosition
                    player.prepare()
                    player.seekTo(pos)
                    player.play()
                    return
                }
                consecutiveErrors++
                val bad = currentTrack
                if (bad != null) AppLog.w("Audio", "Brano non riproducibile: ${bad.title} (${bad.formatLabel})")
                if (player.hasNextMediaItem() && consecutiveErrors < 10) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                } else {
                    player.stop()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                AppLog.i("Audio", "Stato player: $playbackState (1=inattivo 2=buffering 3=pronto 4=finito)")
                if (playbackState == Player.STATE_READY) consecutiveErrors = 0
                if (playbackState == Player.STATE_ENDED && sleepAtTrackEnd) cancelSleepTimer()
            }
        })
        listen(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) syncAutoMix()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                coordinator.setTransportPaused(!playWhenReady)
            }

            override fun onPlayerError(error: PlaybackException) {
                coordinator.endTransition()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                coordinator.endTransition()
                standby?.player?.clearMediaItems()
            }
        })
        AppLog.i(
            "Audio",
            "Motore audio pronto (uscita adattiva: ${if (settings.adaptiveOutput) "sì" else "no"})"
        )
    }

    /** Collega il servizio in background (notifica, controlli multimediali). */
    fun connectService() {
        try {
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            controllerFuture = MediaController.Builder(app, token).buildAsync()
        } catch (e: Throwable) {
            AppLog.e("Audio", "Servizio di riproduzione non collegato", e)
        }
    }

    private fun updateCurrent() {
        val idx = player.currentMediaItemIndex
        val t = queue.getOrNull(idx)
        val prevUri = currentTrack?.uri
        currentTrack = t
        if (t?.uri != prevUri) {
            eqProcessor.scannedGain = t?.let { settings.loudnessCache.get(it.uri) }
            planScans()
        }
        queueIndex = idx
        queueSize = queue.size
        playPosition = if (player.shuffleModeEnabled) playOrder().indexOf(idx).coerceAtLeast(0) else idx
        if (t == null) {
            hiResNow = false
            audioInfo = ""
            return
        }
        val sr = if (runtimeSampleRate > 0) runtimeSampleRate else t.sampleRate
        val bits = if (t.bits > 0) t.bits else runtimePcmBits
        hiResNow = t.isHiResFile || sr > 48000 || runtimePcmBits > 16
        val parts = ArrayList<String>()
        parts.add(t.formatLabel)
        if (sr > 0) parts.add(khz(sr))
        if (bits > 0) parts.add("$bits bit")
        val br = if (t.bitrateKbps > 0) t.bitrateKbps else runtimeBitrate
        if (br > 0) parts.add("$br kbps")
        audioInfo = parts.joinToString(" · ")
    }

    // ------------------------------------------------------------------ comandi

    private fun toMediaItem(t: Track): MediaItem {
        val cover = library.trackCoverFile(t)
        val meta = MediaMetadata.Builder()
            .setTitle(t.title)
            .setArtist(t.artist)
            .setAlbumTitle(t.album)
        if (cover != null) meta.setArtworkUri(Uri.fromFile(cover))
        return MediaItem.Builder()
            .setMediaId(t.id)
            .setUri(t.uri)
            .setMediaMetadata(meta.build())
            .build()
    }

    /** Voce di coda per la sessione multimediale (Android Auto e simili). */
    fun mediaItemFor(t: Track): MediaItem = toMediaItem(t)

    /**
     * Una sessione esterna (Android Auto, assistente vocale) sta per mettere nel player questi brani:
     * il motore li adotta come coda, così titolo e analisi restano allineati.
     */
    fun adoptExternalQueue(tracks: List<Track>) {
        resetQueue(tracks)
        externalQueue = true
    }

    private var externalQueue = false

    private fun resetQueue(tracks: List<Track>) {
        coordinator.endTransition()
        scanCancel.set(true)            // annulla le analisi della coda precedente
        scanCancel = java.util.concurrent.atomic.AtomicBoolean(false)
        scanQueued.clear()
        queue = tracks
        externalQueue = false
        runtimeSampleRate = 0
        runtimePcmBits = 0
        runtimeBitrate = 0
        consecutiveErrors = 0
    }

    fun playQueue(tracks: List<Track>, startIndex: Int, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        resetQueue(tracks)
        val start = startIndex.coerceIn(0, tracks.lastIndex)
        player.shuffleModeEnabled = shuffle
        player.setMediaItems(tracks.map { toMediaItem(it) }, start, 0L)
        if (shuffle) setPlayOrder(QueueOrder.shuffled(tracks.size, start))
        player.prepare()
        player.play()
        queueChanged()
        AppLog.i("Audio", "Coda di ${tracks.size} brani, avvio da #$start (${tracks[start].title})")
    }

    /**
     * Dopo una modifica dei tag: aggiorna i brani della coda (titolo, copertina nella notifica).
     * Se il file del brano in riproduzione è stato riscritto, lo riapre alla stessa posizione.
     */
    fun replaceTracks(updated: Map<String, Track>, rewritten: Set<String>) {
        if (queue.isEmpty()) return
        coordinator.endTransition()
        val reload = currentTrack?.uri?.let { it in rewritten } == true
        queue = queue.map { updated[it.uri] ?: it }
        for (i in 0 until minOf(queue.size, player.mediaItemCount)) {
            val t = updated[queue[i].uri] ?: continue
            if (i != player.currentMediaItemIndex || !reload) runCatching { player.replaceMediaItem(i, toMediaItem(t)) }
        }
        if (reload) {
            val idx = player.currentMediaItemIndex
            val pos = player.currentPosition
            val play = player.playWhenReady
            val t = queue.getOrNull(idx)
            if (t != null) runCatching { player.replaceMediaItem(idx, toMediaItem(t)) }
            player.stop()
            player.prepare()
            player.seekTo(idx, pos)
            player.playWhenReady = play
        }
        updateCurrent()
    }

    /** Salta a un brano della coda. */
    fun playAt(index: Int) {
        if (index !in 0 until player.mediaItemCount) return
        controls.seekTo(index, 0L)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (!player.isPlaying) controls.play()
    }

    fun togglePlayPause() {
        if (player.mediaItemCount == 0) return
        if (player.isPlaying && !controls.pausing) controls.pause() else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            // a fine coda: se nel frattempo si sono aggiunti brani si prosegue, altrimenti si risente l'ultimo
            if (player.playbackState == Player.STATE_ENDED) {
                if (player.hasNextMediaItem()) player.seekToNextMediaItem() else player.seekTo(0)
            }
            controls.play()
        }
    }

    fun next() {
        if (player.mediaItemCount > 0) controls.seekToNext()
    }

    fun previous() {
        if (player.mediaItemCount > 0) controls.seekToPrevious()
    }

    fun seekToFraction(frac: Float) {
        // coda appena ripresa e non ancora aperta: vale la durata letta dal file
        val dur = player.duration.takeIf { it > 0 } ?: currentTrack?.durationMs ?: 0L
        if (dur > 0) controls.seekTo((dur * frac.coerceIn(0f, 1f)).toLong())
    }

    fun toggleShuffle() {
        player.shuffleModeEnabled = !player.shuffleModeEnabled
    }

    fun cycleRepeat() {
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun changeVolume(delta: Float) {
        val v = (settings.volume + delta).coerceIn(0f, 1f)
        volume = v
        settings.volume = v
        controls.refreshVolume()
    }

    /** Volume multimediale del telefono come fattore lineare (0 dB = 1), per la loudness. */
    private fun updateListenVolume() {
        try {
            val am = app.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
            val idx = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val db = if (android.os.Build.VERSION.SDK_INT >= 28) {
                am.getStreamVolumeDb(android.media.AudioManager.STREAM_MUSIC, idx, DEVICE_TYPE)
            } else {
                // stima: la scala di Android copre circa 60 dB
                if (idx == 0) -60f else -60f * (1f - idx.toFloat() / max)
            }
            standby?.processor?.listenVolume = if (db.isFinite()) Math.pow(10.0, db.coerceIn(-80f, 0f) / 20.0) else 1.0
            eqProcessor.listenVolume = if (db.isFinite()) Math.pow(10.0, db.coerceIn(-80f, 0f) / 20.0) else 1.0
        } catch (_: Throwable) {
            eqProcessor.listenVolume = 1.0
        }
    }

    private val DEVICE_TYPE: Int get() = when (outputMonitor.kind) {
        OutKind.Speaker -> android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        OutKind.Wired -> android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        OutKind.Bluetooth -> android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        OutKind.Usb -> android.media.AudioDeviceInfo.TYPE_USB_HEADSET
        OutKind.Hdmi -> android.media.AudioDeviceInfo.TYPE_HDMI
        OutKind.Other -> android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }

    /** True mentre il brano attuale, senza tag ReplayGain, viene analizzato. */
    var scanningCurrent by mutableStateOf(false)
        private set

    private val scanExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "loudness").apply { priority = Thread.MIN_PRIORITY } }
    private var scanCancel = java.util.concurrent.atomic.AtomicBoolean(false)
    private val scanQueued = HashSet<String>()

    /** Analizza il brano attuale e il successivo (se mancano nella cache), in background. */
    private fun planScans() {
        if (settings.dsp.replayGain == ReplayGain.OFF) {
            scanningCurrent = false
            return
        }
        val idx = player.currentMediaItemIndex
        val next = player.nextMediaItemIndex
        scanningCurrent = false
        for (i in listOf(idx, next)) {
            val t = queue.getOrNull(i) ?: continue
            if (settings.loudnessCache.get(t.uri) != null) continue
            if (i == idx) scanningCurrent = true
            if (!scanQueued.add(t.uri)) continue
            val cancel = scanCancel
            scanExecutor.execute {
                val r = if (cancel.get()) null else LoudnessScanner.scan(app, t.uri, cancel)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    scanQueued.remove(t.uri)
                    if (r != null) {
                        settings.loudnessCache.put(t.uri, r)
                        AppLog.i("Audio", "Loudness di ${t.title}: ${"%.1f".format(r.lufs)} LUFS, picco ${"%.3f".format(r.peak)}")
                        if (currentTrack?.uri == t.uri) eqProcessor.scannedGain = LoudnessScanner.toInfo(r)
                    } else if (!cancel.get()) {
                        AppLog.w("Audio", "Loudness di ${t.title}: analisi non riuscita")
                    }
                    if (currentTrack?.uri == t.uri) scanningCurrent = false
                }
            }
        }
    }


    // ------------------------------------------------------------------ volume digitale (DVC)

    /** Alza o abbassa il volume digitale di 2 dB; false se il DVC è spento (allora decide Android). */
    fun stepDvc(up: Boolean): Boolean {
        val s = settings.dsp
        if (!s.master || !s.dvc) return false
        val v = (s.dvcDb + if (up) 2f else -2f).coerceIn(DspSettings.DVC_MIN_DB, 0f)
        if (v != s.dvcDb) settings.updateDsp { it.copy(dvcDb = v) }
        return true
    }


    private companion object {
        /** Il brano successivo si carica quasi subito. */
        const val ARM_AFTER_MS = 3_000L
        /** Il timer di spegnimento abbassa il volume negli ultimi 20 secondi. */
        const val SLEEP_FADE_MS = 20_000L
    }
}
