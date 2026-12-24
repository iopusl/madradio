package com.radiostream.data

import com.radiostream.data.IcyTitleParser.Kind
import com.radiostream.data.IcyTitleParser.Parsed
import org.junit.Assert.assertEquals
import org.junit.Test

/** Real titles captured from each station's stream on 2026-10-11. */
class IcyTitleParserTest {
    private fun parse(raw: String, url: String, name: String) = IcyTitleParser.parse(raw, url, name)

    private val kutx = "https://streams.kut.org/4428_56?aw_0_1st.playerid=kutx-web"
    private val current = "https://current.stream.publicradio.org/current.mp3"

    @Test fun defaultArtistTitle() {
        assertEquals(Parsed(Kind.SONG, "Hozier", "Movement"),
            parse("Hozier - Movement", "https://onair.wfuv.org/onair-hi", "WFUV 90.7"))
        assertEquals(Parsed(Kind.SONG, "MEGASOUND", "SUPERSIZE"),
            parse("MEGASOUND - SUPERSIZE", Station.WEQX.streamUrl, "WEQX 102.7"))
    }

    @Test fun kutxIsTitleArtistAndIgnoresFiller() {
        assertEquals(Parsed(Kind.SONG, "Beach House", "New Year"), parse("New Year - Beach House", kutx, "KUTX"))
        assertEquals(Kind.FILLER, parse("You are Listening to Bloom", kutx, "KUTX").kind)
        assertEquals(Kind.BREAK, parse("THIS STATION WILL CONTINUE AFTER THIS BREAK", kutx, "KUTX").kind)
        assertEquals(Kind.BREAK, parse("Playlist Videos 1A and more at kutx.org - https://kutx.org/", kutx, "KUTX").kind)
    }

    @Test fun currentBareDashTitleArtist() {
        assertEquals(Parsed(Kind.SONG, "Stephen Wilson Jr.", "Hardwired"), parse("Hardwired-Stephen Wilson Jr.", current, "The Current"))
        assertEquals(Parsed(Kind.SONG, "Vampire Weekend", "Diane Young"), parse("Diane Young-Vampire Weekend", current, "The Current"))
        assertEquals(Kind.FILLER, parse("The Current-", current, "The Current").kind)
    }

    @Test fun showsAreNotSongs() {
        assertEquals(Parsed(Kind.SHOW, "Paul Hartman", "Detour"),
            parse("with Paul Hartman - Detour", "https://wtmd.streamguys1.com/wtmd", "WTMD 89.7"))
        assertEquals(Parsed(Kind.SHOW, "Amazon Country", "Interview with Judy Shepard (2010)"),
            parse("|Amazon Country| - Interview with Judy Shepard (2010)", "https://wxpnhi.xpn.org/xpnhi", "WXPN 88.5"))
    }

    @Test fun kexpHostAndShowIsNotASong() {
        val kexp = "https://kexp.streamguys1.com/kexp160.aac"
        assertEquals(Parsed(Kind.SHOW, "Kevin Sur", "The Midday Show"),
            parse("Kevin Sur - The Midday Show", kexp, "KEXP 90.3"))
        assertEquals(Parsed(Kind.SONG, "The Pogues", "Fairytale of New York"),
            parse("The Pogues - Fairytale of New York", kexp, "KEXP 90.3"))
        assertEquals(Kind.SONG,
            parse("Kevin Sur - The Midday Show", "https://onair.wfuv.org/onair-hi", "WFUV 90.7").kind)
    }

    @Test fun blanksAreFiller() {
        assertEquals(Kind.FILLER, parse(" - ", Station.WEQX.streamUrl, "WEQX 102.7").kind)
    }
}
