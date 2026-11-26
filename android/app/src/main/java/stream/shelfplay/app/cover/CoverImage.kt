package stream.shelfplay.app.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** A line of text read off a cover, with its height relative to the cover's height. */
data class OCRLine(val text: String, val relativeHeight: Double, val confidence: Float)

/**
 * Where the viewfinder frame sits over the camera preview, as fractions of the preview view,
 * plus the view's aspect ratio (width / height). Used to crop a capture to what the user framed.
 */
data class FrameHint(val frame: RectF, val viewAspect: Float)

/** On-device image work for cover recognition (ML Kit text recognition, bundled Latin model). */
object CoverImage {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Upright bitmap no larger than [maxDim] on its long side. */
    fun bounded(src: Bitmap, rotationDegrees: Int = 0, maxDim: Int = 1600): Bitmap {
        val scale = minOf(1f, maxDim.toFloat() / max(src.width, src.height))
        if (scale >= 1f && rotationDegrees == 0) return src
        val m = Matrix().apply { postScale(scale, scale); postRotate(rotationDegrees.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    /** Decodes a picked photo, honouring its EXIF orientation. */
    suspend fun load(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
            val bmp = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching null
            val rotation = resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
            bounded(bmp, rotation)
        }.getOrNull()
    }

    /**
     * The part of a camera capture inside the viewfinder frame. The preview fills its view
     * (centre-cropped), so the frame is mapped through that same crop.
     */
    fun cropToFrame(image: Bitmap, hint: FrameHint?): Bitmap {
        if (hint == null) return centreSquare(image)
        val w = image.width.toFloat(); val h = image.height.toFloat()
        // Visible region of the image inside the view (FILL_CENTER).
        val imageAspect = w / h
        val (visW, visH) = if (imageAspect > hint.viewAspect) h * hint.viewAspect to h else w to w / hint.viewAspect
        val ox = (w - visW) / 2; val oy = (h - visH) / 2
        // A little margin around the frame: people rarely frame a sleeve exactly.
        val f = hint.frame
        val margin = 0.04f
        val left = (ox + (f.left - margin) * visW).coerceIn(0f, w)
        val top = (oy + (f.top - margin) * visH).coerceIn(0f, h)
        val right = (ox + (f.right + margin) * visW).coerceIn(0f, w)
        val bottom = (oy + (f.bottom + margin) * visH).coerceIn(0f, h)
        if (right - left < 64 || bottom - top < 64) return centreSquare(image)
        return Bitmap.createBitmap(image, left.roundToInt(), top.roundToInt(), (right - left).roundToInt(), (bottom - top).roundToInt())
    }

    private fun centreSquare(image: Bitmap): Bitmap {
        val side = (minOf(image.width, image.height) * 0.9f).roundToInt()
        return Bitmap.createBitmap(image, (image.width - side) / 2, (image.height - side) / 2, side, side)
    }

    /** Text lines, largest first. */
    suspend fun recognizeText(source: Bitmap): List<OCRLine> {
        // Cover lettering is large; 1280 px keeps it well above ML Kit's minimum and roughly halves the work.
        val image = bounded(source, 0, 1280)
        val text = runCatching { recognizer.process(InputImage.fromBitmap(image, 0)).await() }.getOrNull() ?: return emptyList()
        val h = image.height.toDouble()
        return text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val t = line.text.trim()
            val box = line.boundingBox ?: return@mapNotNull null
            // Rotated text: the short side of the box is the letter height.
            val letterHeight = minOf(box.width(), box.height()).toDouble()
            if (t.length < 2 || !t.any(Char::isLetter) || line.confidence < 0.3f) null
            else OCRLine(t, letterHeight / h, line.confidence)
        }.sortedByDescending { it.relativeHeight }
    }

    fun jpegBase64(image: Bitmap, maxDim: Int = 1024, quality: Int = 85): String {
        val small = bounded(image, 0, maxDim)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
