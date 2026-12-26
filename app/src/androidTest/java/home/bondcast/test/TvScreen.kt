package home.bondcast.test

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import home.bondcast.Lobby
import home.bondcast.MainActivity
import home.bondcast.Mirror
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TvScreen(private val test: Instrumentation) {
    private val tv = test.startActivitySync(Intent(test.targetContext,MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
    private val stage = tv.findViewById<FrameLayout>(android.R.id.content).getChildAt(0) as FrameLayout
    private val lobby = stage.getChildAt(1) as Lobby
    private val screen = stage.getChildAt(0) as SurfaceView
    private fun await(message: String, predicate: () -> Boolean) {
        repeat(80) {
            var ok = false
            test.runOnMainSync { ok = predicate() }
            if (ok) return
            Thread.sleep(50)
        }
        error(message)
    }

    fun receiver(): Mirror {
        val field = MainActivity::class.java.getDeclaredField("mirror").apply { isAccessible = true }
        await("Receiver not ready") { !lobby.busy && field.get(tv) != null && screen.holder.surface.isValid }
        return field.get(tv) as Mirror
    }

    fun connecting() = await("Missing connection indicator") {
        lobby.visibility == View.VISIBLE && lobby.mirrorStatus?.startsWith("A2 ") == true
    }

    private fun verifyFrame(width: Int, height: Int, matches: (Bitmap) -> Boolean) {
        await("Unexpected surface for ${width}x$height") {
            lobby.visibility == View.GONE &&
                kotlin.math.abs(screen.width * height - screen.height * width) <= maxOf(width, height)
        }
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        repeat(80) {
            val done = CountDownLatch(1)
            var result = -1
            PixelCopy.request(screen, picture, { result = it; done.countDown() }, Handler(Looper.getMainLooper()))
            check(done.await(2, TimeUnit.SECONDS))
            if (result == PixelCopy.SUCCESS && matches(picture)) return
            Thread.sleep(50)
        }
        error("Expected pixels missing on ${width}x$height surface")
    }

    fun verifyPicture() = verifyFrame(64,36) { picture ->
        (0 until picture.width).map { picture.getPixel(it,10) }.distinct().size >= 4 &&
            Color.red(picture.getPixel(2,2)) > 120
    }

    fun verifyPortrait() = verifyFrame(54,108) { picture ->
        // On the final frame the green strip has moved from x=0 to x=480.
        Color.green(picture.getPixel(52,4)) > 180 && Color.red(picture.getPixel(52,4)) < 60 &&
            (0..46).all { Color.green(picture.getPixel(it,4)) < 50 }
    }

    // PixelCopy(screen) omits the margins. Check both axes in the composed image.
    fun verifyMargins() {
        val fit = MainActivity::class.java.getDeclaredMethod("fit", Int::class.java, Int::class.java)
            .apply { isAccessible = true }
        for (wide in listOf(false, true)) {
            test.runOnMainSync {
                if (wide) fit.invoke(tv, 3, 1) else fit.invoke(tv, 1, 2)
            }
            await("Missing margins") {
                if (wide) screen.top > 0 else screen.left > 0
            }
            test.waitForIdleSync()
            val shot = test.uiAutomation.takeScreenshot()
            try {
                // The first-run Android fullscreen prompt can cover the top center.
                val x = shot.width / 8
                val y = shot.height / 2
                val margin = if (wide) screen.top / 2 else screen.left / 2
                val edges = if (wide) listOf(shot.getPixel(x, margin), shot.getPixel(x, shot.height - margin - 1))
                    else listOf(shot.getPixel(margin, y), shot.getPixel(shot.width - margin - 1, y))
                check(edges.all { it == Color.BLACK }) { "wide=$wide margin pixels=${edges.map { Integer.toHexString(it) }}" }
            } finally { shot.recycle() }
        }
    }

    fun verifyIdle() {
        await("No return to lobby") { lobby.visibility == View.VISIBLE && lobby.mirrorStatus == null }
        test.runOnMainSync { tv.finish() }
    }
}
