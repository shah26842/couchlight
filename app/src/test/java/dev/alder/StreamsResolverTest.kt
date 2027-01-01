package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamsResolverTest {

    private fun stream(
        title: String = "Test Stream",
        url: String = "https://example.com/stream.mkv",
        filename: String? = "test.mkv",
        size: Long = 1_000_000_000L,
        bingeGroup: String? = null
    ): Stream = Stream(
        title = title,
        description = "",
        url = url,
        headers = emptyMap(),
        size = size,
        filename = filename,
        bingeGroup = bingeGroup
    )

    @Test
    fun largestFirstPutsUnknownSizesLastAndKeepsTies() {
        val small = stream("small", size = 2_000_000_000L)
        val unknown = stream("unknown", size = 0L)
        val big = stream("big", size = 60_000_000_000L)
        val alsoSmall = stream("also small", size = 2_000_000_000L)
        assertEquals(listOf(big, small, alsoSmall, unknown), largestFirst(listOf(small, unknown, big, alsoSmall)))
    }

    @Test
    fun playingSourceIsFoundByLinkThenByFile() {
        val other = stream("4K", url = "https://example.com/a", filename = "a.mkv")
        val played = stream("4K", url = "https://example.com/b", filename = "b.mkv")
        assertEquals(played, samePlaying(listOf(other, played), stream("4K", url = "https://example.com/b", filename = "b.mkv")))
        assertEquals(played, samePlaying(listOf(other, played), stream("4K", url = "https://example.com/new", filename = "b.mkv")))
        assertEquals(null, samePlaying(listOf(other), stream("4K", url = "https://example.com/new", filename = "b.mkv")))
    }

    @Test
    fun bitrateIsSizeOverLength() {
        assertEquals(7_500_000L, runtimeMs(runtime("125 min")))
        assertEquals(2_700_000L, runtimeMs(runtime("45 min")))
        assertEquals(0L, runtimeMs(null))
        assertEquals("64 Mb/s", averageBitrate(60_000_000_000L, 7_500_000L))
        assertEquals("4.4 Mb/s", averageBitrate(1_500_000_000L, 2_700_000L))
        assertEquals(null, averageBitrate(0L, 2_700_000L))
        assertEquals(null, averageBitrate(1_500_000_000L, 0L))
    }

    @Test
    fun playBySizeStartsTheLargestThatSuitsTheTv() {
        val tv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = true, height = 2160)
        val web = stream("Movie 1080p WEB", filename = "web.mkv", size = 8_000_000_000L)
        val remux = stream("Movie 2160p REMUX HDR", filename = "remux.mkv", size = 58_000_000_000L)
        val italian = stream("Movie 2160p Italian", filename = "ita.mkv", size = 70_000_000_000L)
        val dolbyOnly = stream("Movie 2160p DV", filename = "dv.mkv", size = 65_000_000_000L)
        val all = listOf(web, italian, dolbyOnly, remux)
        assertEquals(listOf(remux, web, italian, dolbyOnly), StreamsResolver.rankBySize(all, tv, null, "en"))
        assertEquals(web, StreamsResolver.rankBySize(all, tv, "web.mkv", "en").first())
        assertEquals(italian, StreamsResolver.rankBySize(all, tv, null, "it").first())
    }

    @Test
    fun lastSourceIsKeptPerVideoAndForgotten() {
        val prefs = TestPrefs()
        val film = stream("Movie 2160p", url = "https://example.com/film", filename = "film.mkv", size = 50_000_000_000L)
        LastSource.save(prefs, "tt1", PlaybackSource(film, "en"), 7_200_000L, now = 1)
        val saved = LastSource.of(prefs, "tt1")!!
        assertEquals("https://example.com/film", saved.source.stream.url)
        assertEquals(50_000_000_000L, saved.source.stream.size)
        assertEquals("en", saved.source.language)
        assertEquals(7_200_000L, saved.durationMs)
        assertEquals(null, LastSource.of(prefs, "tt2"))
        for (i in 2..201) LastSource.save(prefs, "tt$i", PlaybackSource(film), 0L, now = i.toLong())
        assertEquals(null, LastSource.of(prefs, "tt1")) // the oldest of more than 200 goes
        assertEquals("film.mkv", LastSource.of(prefs, "tt201")!!.source.stream.filename)
        LastSource.forget(prefs, "tt201")
        assertEquals(null, LastSource.of(prefs, "tt201"))
        assertTrue(LastSource.otherVideo(7_200_000L, 30_000L))
        assertFalse(LastSource.otherVideo(7_200_000L, 7_201_000L))
        assertFalse(LastSource.otherVideo(0L, 30_000L))
    }

    @Test
    fun shortClipInsteadOfAFilmIsSkipped() {
        assertTrue(placeholderClip(30_000L, 50_000_000_000L, 0L))
        assertTrue(placeholderClip(60_000L, 0L, 7_200_000L))
        assertFalse(placeholderClip(7_200_000L, 50_000_000_000L, 7_200_000L))
        assertFalse(placeholderClip(90_000L, 40_000_000L, 120_000L)) // a real short
        assertFalse(placeholderClip(-1L, 50_000_000_000L, 7_200_000L)) // length not known yet
    }

    @Test
    fun filesTheDebridServiceMustDownloadComeAfterReadyOnes() {
        val tv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = true, height = 2160)
        val waiting = stream("[RD download] Torrentio 4k", filename = "a.mkv", size = 60_000_000_000L)
        val ready = stream("[RD+] Torrentio 4k", filename = "b.mkv", size = 20_000_000_000L)
        assertEquals(listOf(ready, waiting), StreamsResolver.rankBySize(listOf(waiting, ready), tv, null, "en"))
    }

    @Test
    fun bySizeWaitsForEveryAddonButNotForever() {
        val some = arrayOf(listOf(stream("quick")), null)
        assertFalse(StreamsResolver.mayChoose(some, bySize = true, waited = false))
        assertTrue(StreamsResolver.mayChoose(some, bySize = true, waited = true))
        assertTrue(StreamsResolver.mayChoose(arrayOf(listOf(stream("quick")), emptyList()), bySize = true, waited = false))
        assertTrue(StreamsResolver.mayChoose(some, bySize = false, waited = false))
    }

    @Test
    fun readyStreamsStopsAtNullWhenGapsDisallowed() {
        val s1 = stream("s1")
        val s2 = stream("s2")
        val s3 = stream("s3")
        val answers: Array<List<Stream>?> = arrayOf(listOf(s1), null, listOf(s3))

        val withoutGaps = readyStreams(answers, allowGaps = false)
        assertEquals(listOf(s1), withoutGaps)

        val withGaps = readyStreams(answers, allowGaps = true)
        assertEquals(listOf(s1, s3), withGaps)
    }

    @Test
    fun automaticPlaybackExhaustsPreferredMatchesBeforeFallbacks() {
        val hindi = stream("Movie 1080p Hindi", filename = "last-played.mkv")
        val unknown = stream("Movie 1080p MULTI")
        val polish = stream("Movie 1080p Polish")
        val polishBackup = requireNotNull(Stream.from(JSONObject()
            .put("name", "Movie 1080p")
            .put("infoHash", "1234567890abcdef1234567890abcdef12345678")
            .put("behaviorHints", JSONObject().put("filename", "Movie.POL.mkv")), allowTorrents = true))
        val morePolish = listOf(stream("Another Polish release"), stream("Fourth Polish release"))
        val french = stream("Movie 1080p French")
        val english = stream("Movie 1080p English")
        val answers: Array<List<Stream>?> = arrayOf(listOf(hindi, unknown, english, french), null, listOf(polish, polishBackup) + morePolish)
        val tv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = true, height = 1080)

        val ranked = StreamsResolver.rank(
            readyStreams(answers, allowGaps = true),
            tv, 0, hindi.filename, null, false, { 0 }
        )
        val polishAttempts = (listOf(polish) + morePolish + polishBackup).map { PlaybackSource(it, "pl") }
        val englishAttempts = listOf(PlaybackSource(unknown, "en"), PlaybackSource(english, "en"))

        assertEquals(polishAttempts, StreamsResolver.playbackQueue(ranked, StreamsResolver.languageOrder("pl", "")))
        assertEquals(polishAttempts + englishAttempts, StreamsResolver.playbackQueue(ranked, StreamsResolver.languageOrder("pl", "en")))
        assertEquals(polishAttempts + PlaybackSource(french, "fr") + englishAttempts,
            StreamsResolver.playbackQueue(ranked, StreamsResolver.languageOrder("pl", "fr")))
        assertEquals(listOf("en", "fr"), StreamsResolver.languageOrder("en", "fr"))
        assertEquals(listOf("pt-BR", "en"), StreamsResolver.languageOrder("pt-BR", "pt"))
        assertEquals(listOf(hindi, unknown, english), StreamsResolver.playbackQueue(ranked, emptyList()).map { it.stream })
    }

    @Test
    fun ranksSharpestSourceThatFitsFirst() {
        val sd = stream("Movie 720p WEB-DL")
        val hd = stream("Movie 1080p WEB-DL")
        val uhd = stream("Movie 2160p WEB-DL")
        val tv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = true, height = 1080)
        val uhdTv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = false, height = 2160)

        fun rank(device: Device, override: Int = 0, prefer: (Stream) -> Int = { 0 }) =
            StreamsResolver.rank(listOf(sd, hd, uhd), device, override, null, null, false, prefer)

        assertEquals(listOf(hd, sd, uhd), rank(tv))
        assertEquals(listOf(uhd, hd, sd), rank(uhdTv))
        assertEquals(listOf(uhd, hd, sd), rank(tv, override = 2160))
        assertEquals(listOf(hd, sd, uhd), rank(uhdTv, override = 1080))
        // A viewer's preference (language, release, HDR) still beats resolution.
        assertEquals(listOf(sd, uhd, hd), rank(uhdTv, prefer = { if (it === sd) 1 else 0 }))
    }

    @Test
    fun surroundPreferenceRanksHdSurroundAbove4kStereo() {
        val uhdStereo = stream("Movie 2160p WEB-DL AAC 2.0", filename = "uhd.mkv")
        val hdSurround = stream("Movie 1080p WEB-DL DDP5.1", filename = "hd.mkv")
        val hdStereo = stream("Movie 1080p WEB-DL AAC 2.0", filename = "hd-stereo.mkv")
        val tv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = true, height = 2160)
        val input = listOf(hdSurround, uhdStereo, hdStereo)
        val preferSurround: (Stream) -> Int = { if (it.surroundAudio) 1 else 0 }

        // Off: unchanged sharpest picture first; stereo sources stay.
        assertEquals(listOf(uhdStereo, hdSurround, hdStereo),
            StreamsResolver.rank(input, tv, 0, null, null, false) { 0 })
        // On: 1080p 5.1 comes first, and the 4K stereo source stays in the list.
        val ranked = StreamsResolver.rank(input, tv, 0, null, null, false, preferSurround)
        assertEquals(listOf(hdSurround, uhdStereo, hdStereo), ranked)
        assertEquals(3, ranked.size)
    }

    @Test
    fun wantedFiltersCamReleases() {
        val cam = stream("Movie (CAM)")
        assertTrue(cam.cam)

        for (name in listOf("Movie.2026.HDCAM.x264", "Movie 2026 1080p HQCAM", "Movie.2026.2160p.HDTS", "Movie.2026.HD-TS", "Movie 2026 HDTC", "Movie.2026.CAMRip", "Movie.2026.CAM-Rip",
            "Movie.2026.TSRip", "Movie 2026 PreDVD", "Movie.2026.PDVDRip", "Movie.2026.TELESYNC")) assertTrue(name, stream(name).cam)
        for (name in listOf("Movie 1080p BluRay", "Camp Rock 2008 1080p WEB-DL", "Cam's Movie 2160p".replace("'", ""), "Movie.2026.2160p.WEB-DL.DTS-HD.MA", "Atsuko 1080p", "Movie DVDRip"))
            assertFalse(name, stream(name).cam)
    }

    @Test
    fun cancellableCanBeCanceled() {
        var canceled = false
        val c = object : Cancellable {
            override fun cancel() { canceled = true }
        }
        assertFalse(canceled)
        c.cancel()
        assertTrue(canceled)
    }

    private fun streamAddon(id: String, name: String, transportUrl: String): Addon = Addon(
        JSONObject()
            .put("transportUrl", transportUrl)
            .put(
                "manifest",
                JSONObject()
                    .put("id", id)
                    .put("name", name)
                    .put("resources", JSONArray().put("stream"))
                    .put("types", JSONArray().put("movie"))
            )
    )

    @Test
    fun mergeStreamAddonsPrefersOwnAddonsOverLenderAddons() {
        val ownTorrentio = streamAddon("com.torrentio", "Own Torrentio", "https://torrentio.example/own/manifest.json")
        val ownAio = streamAddon("com.aiostreams.own", "Own AIO", "https://aio.example/shared/manifest.json")
        val lenderTorrentio = streamAddon("com.torrentio", "Lender Torrentio", "https://torrentio.example/lender/manifest.json")
        val lenderAioSameUrl = streamAddon("com.aiostreams.lender", "Lender AIO", "https://aio.example/shared/manifest.json")
        val lenderComet = streamAddon("com.comet", "Lender Comet", "https://comet.example/lender/manifest.json")

        val merged = StreamsResolver.mergeStreamAddons(
            own = listOf(ownTorrentio, ownAio),
            lent = listOf(lenderTorrentio, lenderAioSameUrl, lenderComet),
            type = "movie",
            videoId = "tt1234567"
        )

        assertEquals(listOf(ownTorrentio, ownAio, lenderComet), merged)
    }
}
