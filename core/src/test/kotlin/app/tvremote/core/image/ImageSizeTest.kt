package app.tvremote.core.image

import app.tvremote.core.search.Tmdb
import app.tvremote.core.search.TmdbImage
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImageSizeTest {
    private fun encode(w: Int, h: Int, format: String): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), format, it) }.toByteArray()

    @Test
    fun readsJpegAndPng() {
        assertEquals(1280 to 720, ImageSize.of(encode(1280, 720, "jpg")))
        assertEquals(342 to 513, ImageSize.of(encode(342, 513, "png")))
        assertNull(ImageSize.of(byteArrayOf(1, 2, 3, 4, 5)))
    }

    @Test
    fun widePictureWithoutWordsWins() {
        val pick = Tmdb.pickWide(
            listOf(
                TmdbImage("/titled.jpg", lang = "en", votes = 9.0, width = 1920, height = 1080),
                TmdbImage("/small.jpg", lang = null, votes = 8.0, width = 780, height = 439),
                TmdbImage("/clean.jpg", lang = null, votes = 5.0, width = 1920, height = 1080),
                TmdbImage("/tall.jpg", lang = null, votes = 10.0, width = 1000, height = 1500),
            ),
        )
        assertEquals("/clean.jpg", pick?.path)
    }

    @Test
    fun onlySharpPicturesWithoutWordsGoAcrossTheSpines() {
        val clear = Tmdb.pickClear(
            listOf(
                TmdbImage("/ok.jpg", votes = 5.0, width = 1920, height = 1080),
                TmdbImage("/titled.jpg", lang = "en", votes = 9.0, width = 3840, height = 2160),
                TmdbImage("/soft.jpg", votes = 9.0, width = 1280, height = 720),
                TmdbImage("/best.jpg", votes = 7.0, width = 3840, height = 2160),
                TmdbImage("/square.jpg", votes = 9.0, width = 2000, height = 2000),
            ),
        )
        assertEquals(listOf("/best.jpg", "/ok.jpg"), clear.map { it.path })
    }
}
