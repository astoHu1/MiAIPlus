package io.github.miaiplus

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Picture
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AboutFlowTest {
    @Test fun darkFlowLoopsAndKeepsWarmColorsAboveTheCard() {
        val shader = aboutShader(dark = true)
        shader.setFloatUniform("resolution", 90f, 180f)
        val paint = Paint().apply { this.shader = shader }
        val frames = (0..72).map { step ->
            shader.setAboutPhase((step * Math.PI / 36).toFloat())
            val picture = Picture()
            picture.beginRecording(90, 180).drawPaint(paint)
            picture.endRecording()
            val bitmap = Bitmap.createBitmap(picture).copy(Bitmap.Config.ARGB_8888, false)
            IntArray(90 * 180).also { bitmap.getPixels(it, 0, 90, 0, 0, 90, 180) }
        }
        fun delta(a: Int, b: Int) = maxOf(abs(Color.red(a) - Color.red(b)),
            abs(Color.blue(a) - Color.blue(b)), abs(Color.green(a) - Color.green(b)))
        assertTrue(frames.first().indices.all { delta(frames.first()[it], frames.last()[it]) <= 1 })
        assertTrue(frames.zipWithNext().all { (a, b) -> a.indices.all { delta(a[it], b[it]) < 24 } })
        assertTrue(frames.any { frame -> (0 until 90 * 80).any { Color.red(frame[it]) > Color.green(frame[it]) + 20 } })
        assertTrue(frames.all { frame -> (90 * 125 until frame.size).all { Color.red(frame[it]) <= Color.green(frame[it]) + 2 } })
        assertTrue(frames.maxOf { Color.blue(it[90 * 150 + 45]) } - frames.minOf { Color.blue(it[90 * 150 + 45]) } > 40)
    }
}
