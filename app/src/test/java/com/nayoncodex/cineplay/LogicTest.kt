package com.nayoncodex.cineplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {

    @Test fun durationFormat() {
        assertEquals("0:00", Logic.formatDuration(0))
        assertEquals("1:05", Logic.formatDuration(65_000))
        assertEquals("1:02:03", Logic.formatDuration(3_723_000))
        assertEquals("10:00", Logic.formatDuration(600_000))
    }

    @Test fun sizeFormat() {
        assertEquals("0 B", Logic.formatSize(0))
        assertEquals("500 B", Logic.formatSize(500))
        assertEquals("1.0 KB", Logic.formatSize(1024))
        assertEquals("1.5 GB", Logic.formatSize(1610612736))
    }

    @Test fun resolution() {
        assertEquals("4K", Logic.resolutionLabel(3840, 2160))
        assertEquals("1080p", Logic.resolutionLabel(1920, 1080))
        assertEquals("720p", Logic.resolutionLabel(1280, 720))
        assertEquals("", Logic.resolutionLabel(0, 0))
    }

    @Test fun languageLabels() {
        assertEquals("Hindi", Logic.languageLabel("hin"))
        assertEquals("Hindi", Logic.languageLabel("hi"))
        assertEquals("English", Logic.languageLabel("eng"))
        assertEquals("Bangla", Logic.languageLabel("ben"))
        assertEquals("Bangla", Logic.languageLabel("bn"))
        assertEquals("Tamil", Logic.languageLabel("tam"))
        assertEquals("Unknown", Logic.languageLabel(null))
        assertEquals("Unknown", Logic.languageLabel("und"))
        assertEquals("Hindi", Logic.languageLabel("hi-IN"))
    }

    @Test fun trackLabels() {
        assertEquals("Hindi • AAC • 5.1", Logic.trackLabel("hin", null, "aac", 6, 0))
        assertEquals("English • Stereo", Logic.trackLabel("eng", null, null, 2, 1))
        assertEquals("Track 3", Logic.trackLabel(null, null, null, 0, 2))
        assertEquals("Director", Logic.trackLabel("und", "Director", null, 0, 0))
    }

    private fun video(title: String, date: Long, size: Long, dur: Long) = VideoItem(
        id = title.hashCode().toLong(), uriString = "content://$title", title = title,
        folder = "Movies", durationMs = dur, size = size, width = 1920, height = 1080,
        dateAdded = date
    )

    @Test fun sorting() {
        val list = listOf(
            video("beta.mp4", 100, 500, 60_000),
            video("Alpha.mp4", 300, 100, 120_000),
            video("gamma.mp4", 200, 900, 30_000)
        )
        assertEquals("Alpha.mp4", Logic.sortVideos(list, Logic.Sort.NAME)[0].title)
        assertEquals("Alpha.mp4", Logic.sortVideos(list, Logic.Sort.DATE_NEW)[0].title)
        assertEquals("beta.mp4", Logic.sortVideos(list, Logic.Sort.DATE_OLD)[0].title)
        assertEquals("gamma.mp4", Logic.sortVideos(list, Logic.Sort.SIZE_BIG)[0].title)
        assertEquals("Alpha.mp4", Logic.sortVideos(list, Logic.Sort.DURATION)[0].title)
    }

    @Test fun search() {
        val list = listOf(video("Movie Hindi.mp4", 1, 1, 1), video("Song.mp4", 2, 2, 2))
        assertEquals(1, Logic.searchVideos(list, "hindi").size)
        assertEquals(2, Logic.searchVideos(list, "").size)
        assertEquals(0, Logic.searchVideos(list, "xyz").size)
    }

    @Test fun volumeBoostGain() {
        assertEquals(0, Logic.boostGainMb(100))
        // 200% amplitude = +6.02 dB = 602 millibels
        assertTrue(Logic.boostGainMb(200) in 590..615)
        assertTrue(Logic.boostGainMb(150) in 340..365)
        assertEquals(0, Logic.boostGainMb(50)) // clamped to 100
        assertEquals(Logic.boostGainMb(200), Logic.boostGainMb(300)) // clamped
    }

    @Test fun versionCompare() {
        assertTrue(Logic.isNewer(2, 1))
        assertFalse(Logic.isNewer(1, 1))
        assertFalse(Logic.isNewer(1, 2))
    }

    @Test fun pipAspectRatio() {
        assertEquals(1920 to 1080, Logic.pipAspect(1920, 1080))
        assertEquals(1080 to 1920, Logic.pipAspect(1080, 1920)) // portrait kept
        assertEquals(1080 to 1920, Logic.pipAspect(1920, 1080, 90)) // rotated
        assertEquals(239 to 100, Logic.pipAspect(4000, 1000)) // clamped wide
        assertEquals(100 to 239, Logic.pipAspect(500, 2000)) // clamped tall
        assertEquals(16 to 9, Logic.pipAspect(0, 0)) // unknown fallback
    }

    @Test fun externalTitle() {
        assertEquals("movie.mp4", Logic.titleFromPathSegment("Download/movie.mp4"))
        assertEquals("Video", Logic.titleFromPathSegment(""))
        assertEquals("Video", Logic.titleFromPathSegment(null))
    }

    @Test fun folderNames() {
        assertEquals("Download", Logic.folderName("Download/", "Internal"))
        assertEquals("Movies", Logic.folderName("DCIM/Movies", "Internal"))
        assertEquals("Internal", Logic.folderName("", "Internal"))
        assertEquals("Internal", Logic.folderName(null, "Internal"))
    }
}
