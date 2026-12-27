package it.artlens.mobile.recognition

import android.os.Build
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Not a real test: it writes the vector of one photo, so that the edge can check that it gets the same numbers.
 * Needs `sample.jpg` in the external files folder of the app; writes `sample-vector.json` next to it.
 */
@RunWith(AndroidJUnit4::class)
class ExportSampleVectorTest {

    @Test
    fun writeVectorOfSamplePhoto() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = context.getExternalFilesDir(null)!!
        val photo = File(folder, "sample.jpg")
        assumeTrue("No sample photo", photo.exists())
        assertTrue(OpenCVLoader.initLocal())

        val vector = ImageEmbedder(context.assets.open(ImageEmbedder.MODEL_ASSET).use { it.readBytes() })
            .use { it.embed(it.preprocess(photo.readBytes())) }
        val bytes = ByteBuffer.allocate(vector.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        vector.forEach(bytes::putFloat)
        val json = JSONObject()
            .put("device", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
            .put("dimensions", vector.size)
            .put("embedding_b64", Base64.encodeToString(bytes.array(), Base64.NO_WRAP))
        File(folder, "sample-vector.json").writeText(json.toString(2))
    }
}
