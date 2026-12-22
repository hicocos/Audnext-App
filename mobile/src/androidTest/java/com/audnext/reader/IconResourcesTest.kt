package com.audnext.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IconResourcesTest {
    @Test
    fun inAppLogoHasTransparentSpaceAroundTheCloud() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val logo = BitmapFactory.decodeResource(resources, R.drawable.brand)
        val x = logo.width / 2
        // A rounded white tile also has transparent corners. Check above and below the cloud.
        assertEquals(0, Color.alpha(logo.getPixel(x, logo.height / 20)))
        assertEquals(0, Color.alpha(logo.getPixel(x, logo.height * 19 / 20)))
        assertEquals(255, Color.alpha(logo.getPixel(x, logo.height / 2)))
    }

    @Test
    fun launcherInflatesAndTintsTheWidgetWithoutAppCompat() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync {
            val views = RemoteViews(context.packageName, R.layout.reader_widget)
            val widget = views.apply(context, FrameLayout(context))
            fun checkInk(id: Int, color: Int) {
                val image = widget.findViewById<ImageView>(id)
                val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                image.drawable.setBounds(0, 0, 96, 96)
                image.drawable.draw(Canvas(bitmap))
                val pixels = IntArray(96 * 96)
                bitmap.getPixels(pixels, 0, 96, 0, 0, 96, 96)
                assertTrue("Missing foreground for view $id", pixels.count { it == color } > 100)
            }
            checkInk(R.id.widget_mark, 0xFFF5FFF9.toInt())
            checkInk(R.id.widget_back, 0xFFF5FFF9.toInt())
            checkInk(R.id.widget_forward, 0xFFF5FFF9.toInt())
            checkInk(R.id.widget_toggle, 0xFF005D50.toInt())
            views.setImageViewResource(R.id.widget_toggle, R.drawable.ic_pause)
            views.reapply(context, widget)
            checkInk(R.id.widget_toggle, 0xFF005D50.toInt())
        }
    }
}
