package com.marco.mlplayer.ui

import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import com.marco.mlplayer.AppUpdate
import com.marco.mlplayer.AppUpdateStatus
import com.marco.mlplayer.BuildConfig
import com.marco.mlplayer.data.Album
import com.marco.mlplayer.data.AlbumSort
import com.marco.mlplayer.data.Artist
import com.marco.mlplayer.data.SongSort
import com.marco.mlplayer.data.Track
import com.marco.mlplayer.util.AppLog
import com.marco.mlplayer.util.mmss

// ---------------------------------------------------------------- utilità

private fun toggleItem(label: String, value: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) =
    MenuItem(label, sub = sub, toggle = value) { onChange(!value) }

private fun info(label: String, value: String) = MenuItem(label, sub = value)

fun folderName(uriStr: String): String = try {
    val id = DocumentsContract.getTreeDocumentId(Uri.parse(uriStr))
    val volume = id.substringBefore(':')
    val path = id.substringAfter(':', "")
    val prefix = if (volume == "primary") "" else "[$volume] "
    prefix + path.ifBlank { "Memoria interna" }
} catch (_: Throwable) {
    uriStr
}

// ---------------------------------------------------------------- menu principale e musica

fun AppEnv.musicItems(): List<MenuItem> =
    if (library.tracks.isEmpty()) {
        listOf(
            MenuItem("Nessun brano", dimmed = true),
            MenuItem("Aggiungi cartella musicale", sub = "Scegli dove si trova la tua musica", chevron = true) {
                actions?.pickFolder()
            },
        )
    } else {
        listOfNotNull(
            MenuItem("Artisti", value = "${library.artists.size}", chevron = true) { libraryNav.push(artistsScreen()) },
            MenuItem("Album", value = "${library.albums.size}", chevron = true) { libraryNav.push(albumsScreen()) },
            MenuItem("Brani", value = "${library.tracks.size}", chevron = true) {
                libraryNav.push(allSongsScreen())
            },
            MenuItem("Generi", value = "${library.genres.size}", chevron = true) { libraryNav.push(genresScreen()) },
            MenuItem("Cartelle", value = "${settings.folders.size}", chevron = true) { openFolders() },
            MenuItem("Aggiunti di recente", chevron = true) {
                libraryNav.push(songsScreen("Aggiunti di recente", SongSort.Added.apply(library.tracks).take(100)))
            },
            if (library.stats.isEmpty) null else MenuItem("Ascoltati di recente", chevron = true) {
                libraryNav.push(songsScreen("Ascoltati di recente", library.stats.recent(library.tracks, 100)))
            },
            if (library.stats.isEmpty) null else MenuItem("Più ascoltati", chevron = true) {
                libraryNav.push(songsScreen("Più ascoltati", library.stats.mostPlayed(library.tracks, 100)))
            },
            MenuItem("Mescola brani") { shuffleAll() },
            MenuItem("Mescola album") { shuffleAlbums() },
        )
    }

// ---------------------------------------------------------------- cartelle

private fun Track.folderPath(): String = try {
    DocumentsContract.getDocumentId(Uri.parse(uri)).substringBeforeLast('/', "")
} catch (_: Throwable) {
    ""
}

private fun treeId(uri: String): String = DocumentsContract.getTreeDocumentId(Uri.parse(uri))

/** Apre la navigazione per cartelle (se c'è una sola cartella scelta entra direttamente). */
fun AppEnv.openFolders() {
    val roots = settings.folders
    when {
        roots.isEmpty() -> actions?.pickFolder()
        roots.size == 1 -> libraryNav.push(folderBrowseScreen(treeId(roots[0]), folderName(roots[0])))
        else -> libraryNav.push(foldersRootScreen())
    }
}

fun AppEnv.foldersRootScreen(): MenuScreen = MenuScreen("Cartelle") {
    settings.folders.map { f ->
        MenuItem(folderName(f), chevron = true) { libraryNav.push(folderBrowseScreen(treeId(f), folderName(f))) }
    }
}

fun AppEnv.folderBrowseScreen(path: String, title: String): MenuScreen =
    MenuScreen(title, cache = true) {
        val prefix = if (path.endsWith(":")) path else "$path/"
        val ordered = library.tracks
            .filter { val f = it.folderPath(); f == path || f.startsWith(prefix) }
            .sortedWith(compareBy<Track>({ it.folderPath() }, { it.discNo }, { it.trackNo }, { it.title.lowercase() }))
        val direct = ordered.filter { it.folderPath() == path }
        val subs = ordered.map { it.folderPath() }
            .filter { it != path }
            .map { it.removePrefix(prefix).substringBefore('/') }
            .distinct()
            .sortedWith(String.CASE_INSENSITIVE_ORDER)

        val items = ArrayList<MenuItem>()
        if (ordered.isEmpty()) {
            items.add(MenuItem("Nessun brano in questa cartella", dimmed = true))
        } else {
            items.add(
                MenuItem(
                    "Riproduci cartella", value = "${ordered.size}",
                    albumKey = ordered.first().albumKey
                ) { playFrom(ordered, 0) }
            )
            items.add(
                MenuItem(
                    "Mescola cartella",
                    albumKey = ordered.first().albumKey
                ) {
                    engine.playQueue(ordered, ordered.indices.random(), shuffle = true)
                    openNowPlaying()
                }
            )
            items.add(
                MenuItem("Cerca le copertine", sub = "Una copertina per ogni brano (${ordered.size})") {
                    bulkTracks = ordered
                    bulkTitle = title
                    overlay = Overlay.BulkCovers
                }
            )
        }
        for (sub in subs) {
            val subPath = prefix + sub
            val inSub = ordered.filter { val f = it.folderPath(); f == subPath || f.startsWith("$subPath/") }
            items.add(
                MenuItem(
                    sub, value = "${inSub.size}", chevron = true,
                    albumKey = inSub.firstOrNull()?.albumKey, tracks = { inSub }
                ) { libraryNav.push(folderBrowseScreen(subPath, sub)) }
            )
        }
        direct.forEachIndexed { i, t -> items.add(trackItem(t, direct, i)) }
        items
    }

/** Voci della libreria, uguali negli elenchi e nella ricerca. */
fun AppEnv.trackItem(t: Track, list: List<Track>, index: Int? = null, letter: String? = null): MenuItem =
    MenuItem(t.title, value = if (t.durationMs > 0) mmss(t.durationMs) else null, track = t, letter = letter) {
        playFrom(list, index ?: list.indexOf(t).coerceAtLeast(0))
    }

fun AppEnv.albumItem(al: Album, sub: String? = al.artist, letter: String? = null): MenuItem =
    MenuItem(al.title, chevron = true, albumKey = al.key, sub = sub, tracks = { al.tracks }, letter = letter) {
        libraryNav.push(albumScreen(al))
    }

fun AppEnv.artistItem(a: Artist): MenuItem = MenuItem(
    a.name, chevron = true, sub = "${a.albums.size} album",
    albumKey = a.albums.firstOrNull()?.key, tracks = { a.tracks }, letter = a.name
) { libraryNav.push(artistScreen(a)) }

fun AppEnv.artistsScreen(): MenuScreen = MenuScreen("Artisti", cache = true) { library.artists.map { artistItem(it) } }

fun AppEnv.artistScreen(a: Artist): MenuScreen {
    val all = a.tracks
    return MenuScreen(
        a.name, cache = true,
        header = CollectionHeader(a.name, "${a.albums.size} album", a.albums.firstOrNull()?.key, all)
    ) {
        val head = MenuItem(
            "Tutti i brani", value = "${all.size}", chevron = true,
            albumKey = a.albums.firstOrNull()?.key, tracks = { all }
        ) { libraryNav.push(songsScreen(a.name, all)) }
        listOf(head) + a.albums.map { al ->
            albumItem(al, sub = al.tracks.maxOf { it.year }.takeIf { it > 0 }?.toString())
        }
    }
}

fun AppEnv.albumsScreen(): MenuScreen = MenuScreen("Album", cache = true, sort = SortKind.Albums) {
    val sort = AlbumSort.of(settings.albumSort)
    sort.apply(library.albums).map { albumItem(it, letter = sort.letterOf(it)) }
}

fun AppEnv.albumScreen(al: Album): MenuScreen {
    val year = al.tracks.maxOf { it.year }.takeIf { it > 0 }?.toString()
    return songsScreen(
        al.title, al.tracks,
        CollectionHeader(al.title, listOfNotNull(al.artist, year).joinToString(" · "), al.key, al.tracks)
    )
}

fun AppEnv.songsScreen(title: String, list: List<Track>, header: CollectionHeader? = null): MenuScreen =
    MenuScreen(title, cache = true, header = header ?: CollectionHeader(title, "", list.firstOrNull()?.albumKey, list)) {
        list.mapIndexed { i, t -> trackItem(t, list, i) }
    }

/** Tutti i brani, con l'ordine scelto nella barra in alto. */
fun AppEnv.allSongsScreen(): MenuScreen = MenuScreen("Brani", cache = true, sort = SortKind.Songs) {
    val sort = SongSort.of(settings.songSort)
    val list = sort.apply(library.tracks)
    list.mapIndexed { i, t -> trackItem(t, list, i, letter = sort.letterOf(t)) }
}

fun AppEnv.genresScreen(): MenuScreen = MenuScreen("Generi", cache = true) {
    library.genres.map { g ->
        MenuItem(
            g.name, value = "${g.tracks.size}", chevron = true,
            albumKey = g.tracks.firstOrNull()?.albumKey, tracks = { g.tracks }, letter = g.name
        ) { libraryNav.push(songsScreen(g.name, g.tracks)) }
    }
}

// ---------------------------------------------------------------- impostazioni

fun AppEnv.updateScreen(): MenuScreen = MenuScreen("Aggiornamenti") {
    val u = AppUpdateStatus
    val r = u.release
    buildList {
        add(MenuItem("Cerca aggiornamenti", sub = u.text, dimmed = u.checking) { AppUpdate.check(app) })
        add(toggleItem("Controlla all'avvio", settings.updateCheckOnStart, sub = "Cerca una versione nuova ogni volta che apri l'app") { settings.updateCheckOnStart = it })
        add(info("Versione installata", "${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})"))
        if (r != null) {
            add(info("Ultima su GitHub", "${r.name} (build ${r.code})"))
            add(MenuItem("Scarica e installa", sub = "Download con pausa e ripresa", chevron = true) {
                AppUpdate.open(app)
            })
        }
        add(MenuItem("Pagina della release", chevron = true) {
            actions?.openUrl(r?.pageUrl?.takeIf { it.isNotBlank() } ?: AppUpdate.RELEASES_PAGE)
        })
    }
}

fun AppEnv.libraryScreen(): MenuScreen = MenuScreen("Libreria") {
    val s = library.scan
    val scanValue = if (s.running) {
        if (s.total > 0) "${s.done}/${s.total}" else s.message
    } else s.message.ifBlank { null }
    listOf(
        MenuItem("Cartelle musicali", value = "${settings.folders.size}", chevron = true) {
            settingsNav.push(foldersScreen())
        },
        MenuItem(
            if (s.running) "Scansione in corso..." else "Scansiona cartelle",
            value = scanValue,
        ) { if (!library.scan.running) startScan(false) },
        toggleItem("Scansione all'avvio", settings.scanOnStart) { settings.scanOnStart = it },
        MenuItem("Ricostruisci libreria", sub = "Rilegge tutto, copertine comprese") {
            if (!library.scan.running) startScan(true)
        },
        MenuItem("Brani", value = "${library.tracks.size}", dimmed = true),
        MenuItem("Album", value = "${library.albums.size}", dimmed = true),
        MenuItem("Artisti", value = "${library.artists.size}", dimmed = true),
    )
}

fun AppEnv.foldersScreen(): MenuScreen = MenuScreen("Cartelle musicali") {
    val add = MenuItem("Aggiungi cartella...", chevron = true) { actions?.pickFolder() }
    listOf(add) + settings.folders.map { f ->
        MenuItem(folderName(f), chevron = true) { settingsNav.push(folderActionScreen(f)) }
    }
}

fun AppEnv.folderActionScreen(uri: String): MenuScreen = MenuScreen(folderName(uri)) {
    listOf(
        MenuItem("Rimuovi cartella") {
            settings.removeFolder(uri)
            AppLog.i("Libreria", "Cartella rimossa: ${folderName(uri)}")
            settingsNav.pop()
            startScan(false)
        },
        MenuItem("Percorso", sub = folderName(uri), dimmed = true),
    )
}

fun AppEnv.playbackScreen(): MenuScreen = MenuScreen("Riproduzione") {
    val repeatLabels = listOf("No", "Tutto", "Brano")
    listOfNotNull(
        toggleItem("Mescola", engine.shuffleOn) { engine.toggleShuffle() },
        MenuItem("Ripeti", value = repeatLabels[engine.repeatMode.coerceIn(0, 2)]) { engine.cycleRepeat() },
        toggleItem(
            "Uscita adattiva", settings.adaptiveOutput,
            sub = "Bit e kHz si adattano a DAC o casse · dal prossimo brano"
        ) { engine.setAdaptiveOutput(it) },
        toggleItem(
            "AutoMix", settings.autoMix,
            sub = "I brani si sovrappongono, a ritmo se i tempi sono vicini · attivandolo si spengono Uscita diretta, USB esclusiva, bit-perfect e ripetizione del brano, e viceversa"
        ) { engine.setAutoMix(it) },
        if (settings.autoMix) toggleItem(
            "Modalità DJ", settings.autoMixDj,
            sub = "Passaggi a tempo di 64, 32 o 16 battute come nelle Extended Mix, BPM adattati fino al 20%, tonalità ignorata"
        ) { settings.autoMixDj = it } else null,
        if (settings.autoMix) MenuItem(
            "Durata del passaggio",
            sub = if (settings.autoMixDj) "In modalità DJ vale solo per le dissolvenze senza ritmo" else null,
            value = autoMixDurationLabel(settings.autoMixSeconds),
        ) { autoMixDurationDialog = true } else null,
        if (settings.autoMix) toggleItem(
            "Scambio dei bassi", settings.autoMixBassSwap,
            sub = "Passa i bassi da un brano all'altro sul tempo, così le due linee di basso non si sommano"
        ) { settings.autoMixBassSwap = it } else null,
        MenuItem("Equalizzatore", chevron = true) { tab = Tab.Eq },
        MenuItem("Uscita audio", chevron = true) { overlay = Overlay.Output },
        MenuItem(
            "Percorso del segnale", chevron = true,
            sub = "USB esclusiva, uscita diretta, bit-perfect",
            value = engine.outputs.path.route.name.let { if (it == "Android") "Android" else "Diretta" },
        ) { settingsNav.push(SignalPathScreen) },
    )
}

fun AppEnv.debugScreen(): MenuScreen = MenuScreen("Debug") {
    listOf(
        MenuItem("Visualizza log", value = "${AppLog.snapshot().size}", chevron = true) { overlay = Overlay.Log },
        MenuItem("Esporta log") { actions?.shareLog() },
        MenuItem("Cancella log") { AppLog.clear() },
        toggleItem("Log dettagliato", settings.verboseLog) {
            settings.verboseLog = it
            AppLog.verbose = it
            AppLog.i("Debug", "Log dettagliato ${if (it) "attivato" else "disattivato"}")
        },
        MenuItem("Informazioni audio", chevron = true) { settingsNav.push(audioInfoScreen()) },
        MenuItem("Informazioni libreria", chevron = true) { settingsNav.push(libraryInfoScreen()) },
        MenuItem("Prova vibrazione") { feedback.test() },
    )
}

fun AppEnv.audioInfoScreen(): MenuScreen = MenuScreen("Info audio") {
    val t = engine.currentTrack
    if (t == null) {
        listOf(MenuItem("Nessun brano in riproduzione", dimmed = true))
    } else {
        listOf(
            info("Brano", t.title),
            info("Formato", engine.audioInfo.ifBlank { t.detailLine() }),
            info("Hi-Res", if (engine.hiResNow) "Sì" else "No"),
            info("Uscita", if (settings.adaptiveOutput) "Adattiva" else "Standard"),
            info("Equalizzatore", if (settings.dsp.master && settings.dsp.eq) "${settings.dsp.eqLabel()} attivo" else "Spento"),
            info("File", t.uri),
        )
    }
}

fun AppEnv.libraryInfoScreen(): MenuScreen = MenuScreen("Info libreria") {
    listOf(
        info("Brani", "${library.tracks.size}"),
        info("Album", "${library.albums.size}"),
        info("Artisti", "${library.artists.size}"),
        info("Generi", "${library.genres.size}"),
        info("Copertine in cache", "${library.coverCount()}"),
        info("Cartelle", "${settings.folders.size}"),
        info("Ultima scansione", library.lastScanInfo.ifBlank { "Mai eseguita" }),
        info("Formati letti", "MP3, FLAC, WAV, OGG, Opus, AAC, M4A, MKA, AMR"),
    )
}

fun AppEnv.aboutScreen(): MenuScreen = MenuScreen("Informazioni") {
    listOf(
        info("MLPlayer", "Lettore musicale Hi-Res in Material Design 3"),
        info("Versione", BuildConfig.VERSION_NAME),
        info("Build", "${BuildConfig.VERSION_CODE}"),
        info("Sviluppatore", "Marco"),
        info("Creata con", "Claude (Anthropic)"),
        MenuItem("Repository", sub = BuildConfig.REPO_URL, chevron = true) {
            actions?.openUrl(BuildConfig.REPO_URL)
        },
        info("Dispositivo", "${Build.MANUFACTURER} ${Build.MODEL}"),
        info("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"),
        info("Licenza", "GPL-3.0 o successiva"),
        info("Componenti", "AndroidX Media3, Jetpack Compose, Oboe (Apache 2.0); libsoxr (LGPL); FFmpeg decoder Jellyfin (GPL-3.0)"),
        info("AutoEQ", "Profili delle cuffie di AutoEQ, Jaakko Pasanen (MIT)"),
        info("MLTheme", "Tema Material You condiviso delle MLapps"),
        info("Testi", "LRCLIB, BetterLyrics (Apple Music, QQ Music), Kugou, Unison, Lyrics.ovh; fonti e formati ripresi da LastWave (GPL-3.0)"),
        info("Tag e copertine", "jaudiotagger (LGPL-2.1); copertine da iTunes, Deezer, Cover Art Archive; Coil (Apache 2.0)"),
        info("Da LastWave", "Uscite USB esclusiva, diretta e AAudio, bit-perfect, percorso del segnale (GPL-3.0); driver USB decent-player (MIT)"),
    )
}
