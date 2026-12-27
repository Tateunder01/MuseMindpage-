package app.pdfreader.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.io.File

/** Persian OCR output. [confidence] is Tesseract's mean confidence (0..100), or -1 if unknown. */
class PersianOcrResult(val text: String, val confidence: Int)

/**
 * On-device OCR. ML Kit handles Latin-script languages; bundled Tesseract `fas`
 * (LSTM) model handles Persian. Both run locally and do not require an API key/network.
 *
 * Note: the bundled fas.traineddata is an LSTM-only model, so it needs Tesseract 4+
 * (tesseract4android). The old tess-two library (Tesseract 3.05) cannot load it.
 */
object LocalOcr {
    private const val TAG = "LocalOcr"
    private const val PSM_AUTO = 3
    private const val PSM_SINGLE_BLOCK = 6

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    @Volatile private var persianApi: TessBaseAPI? = null
    private val persianLock = Any()

    suspend fun recognize(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result -> if (cont.isActive) cont.resume(result.text.orEmpty()) }
            .addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    }

    /**
     * Persian OCR using a model shipped in app assets; no runtime download.
     *
     * Book scans used to lose whole blocks (a bold bullet heading and its paragraph, for example): with automatic
     * page segmentation Tesseract treats a vertical rule, the black side tab or the stamp line as a column
     * separator and silently drops text blocks. So the page is first prepared (uneven lighting flattened, rules and
     * the black tab removed), then read twice - automatic layout and "one uniform block" (ideal for a normal book
     * page) - and the pass that recovered more Persian text wins.
     */
    fun recognizePersian(context: Context, bitmap: Bitmap): PersianOcrResult = synchronized(persianLock) {
        val api = persianApi ?: createPersianApi(context.applicationContext).also { persianApi = it }
        val prepared = try { preparePage(bitmap) } catch (t: Throwable) { Log.w(TAG, "preparePage failed", t); null }
        val src = prepared ?: bitmap
        try {
            val auto = runPass(api, src, PSM_AUTO)
            val block = runPass(api, src, PSM_SINGLE_BLOCK)
            val la = persianLetterCount(auto.text)
            val lb = persianLetterCount(block.text)
            // The block pass wins only when it clearly recovered more text without a much worse confidence.
            if (lb > la * 1.08 && (block.confidence < 0 || auto.confidence < 0 || block.confidence >= auto.confidence - 12)) block else auto
        } finally {
            if (prepared != null && prepared !== bitmap) prepared.recycle()
        }
    }

    private fun runPass(api: TessBaseAPI, bmp: Bitmap, psm: Int): PersianOcrResult =
        try {
            api.setPageSegMode(psm)
            api.setImage(bmp)
            val text = api.getUTF8Text().orEmpty()
            val conf = try { api.meanConfidence() } catch (_: Throwable) { -1 }
            PersianOcrResult(text, conf)
        } catch (t: Throwable) {
            Log.w(TAG, "OCR pass $psm failed", t)
            PersianOcrResult("", -1)
        } finally {
            try { api.clear() } catch (_: Throwable) { }
        }

    private fun persianLetterCount(t: String): Int =
        t.count { (it in '\u0600'..'\u06FF' || it in '\uFB50'..'\uFEFF') && it.isLetter() }

    /**
     * Grayscale copy with (1) uneven lighting flattened by a local-mean normalisation and (2) page furniture that
     * confuses layout analysis painted white: long vertical / horizontal rules and large solid dark areas (the black
     * side tab). Text is untouched, so recognition quality of the body does not drop.
     */
    private fun preparePage(src: Bitmap): Bitmap? {
        val w = src.width; val h = src.height
        if (w < 200 || h < 200 || w.toLong() * h > 14_000_000L) return null
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val lum = ByteArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            lum[i] = ((((c shr 16) and 0xFF) * 3 + ((c shr 8) and 0xFF) * 6 + (c and 0xFF)) / 10).toByte()
        }
        // Local mean via an integral image (window ~ w/20), used for flattening and for the ink decision.
        val iw = w + 1
        val integral = IntArray(iw * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0
            val base = (y + 1) * iw
            val prev = y * iw
            for (x in 0 until w) {
                rowSum += lum[y * w + x].toInt() and 0xFF
                integral[base + x + 1] = integral[prev + x + 1] + rowSum
            }
        }
        val r = (w / 40).coerceAtLeast(12)
        val ink = BooleanArray(w * h)
        val flat = ByteArray(w * h)
        for (y in 0 until h) {
            val y0 = (y - r).coerceAtLeast(0); val y1 = (y + r + 1).coerceAtMost(h)
            for (x in 0 until w) {
                val x0 = (x - r).coerceAtLeast(0); val x1 = (x + r + 1).coerceAtMost(w)
                val area = (x1 - x0) * (y1 - y0)
                val sum = integral[y1 * iw + x1] - integral[y0 * iw + x1] - integral[y1 * iw + x0] + integral[y0 * iw + x0]
                val mean = sum / area
                val v = lum[y * w + x].toInt() and 0xFF
                ink[y * w + x] = v < mean * 0.78 && v < 200
                // Paper -> ~240, ink stays proportionally dark.
                flat[y * w + x] = (v * 240 / (mean + 1)).coerceIn(0, 255).toByte()
            }
        }
        val kill = BooleanArray(w * h)
        // Long vertical runs of ink (rules, edges of the side tab).
        val minV = (h * 0.07f).toInt()
        for (x in 0 until w) {
            var y = 0
            while (y < h) {
                if (!ink[y * w + x]) { y++; continue }
                var e = y
                while (e < h && ink[e * w + x]) e++
                if (e - y >= minV) for (k in y until e) kill[k * w + x] = true
                y = e
            }
        }
        // Long horizontal runs (table rules, underlines of headers).
        val minH = (w * 0.45f).toInt()
        for (y in 0 until h) {
            var x = 0
            while (x < w) {
                if (!ink[y * w + x]) { x++; continue }
                var e = x
                while (e < w && ink[y * w + e]) e++
                if (e - x >= minH) for (k in x until e) kill[y * w + k] = true
                x = e
            }
        }
        // Large solid dark cells (the black side tab, photos' black areas): density > 0.6 in a cw x ch cell.
        val cw = (w / 70).coerceAtLeast(8); val ch = (h / 50).coerceAtLeast(8)
        var cy = 0
        while (cy < h) {
            var cx = 0
            while (cx < w) {
                var cnt = 0; var tot = 0
                val ye = minOf(cy + ch, h); val xe = minOf(cx + cw, w)
                for (y in cy until ye) for (x in cx until xe) { tot++; if (ink[y * w + x]) cnt++ }
                if (tot > 0 && cnt > tot * 0.62) {
                    for (y in cy until ye) for (x in cx until xe) kill[y * w + x] = true
                }
                cx += cw
            }
            cy += ch
        }
        // Grow the killed area by 1px so anti-aliased edges of a rule do not remain.
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            if (!kill[i] && ink[i] && (kill[i - 1] || kill[i + 1] || kill[i - w] || kill[i + w])) flat[i] = 240.toByte()
        }
        for (i in flat.indices) {
            val v = if (kill[i]) 255 else (flat[i].toInt() and 0xFF)
            px[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun createPersianApi(context: Context): TessBaseAPI {
        val root = File(context.filesDir, "tesseract")
        val tessdata = File(root, "tessdata")
        if (!tessdata.exists()) tessdata.mkdirs()
        val model = File(tessdata, "fas.traineddata")
        if (!model.exists() || model.length() < 100_000L) {
            val tmp = File(tessdata, "fas.traineddata.tmp")
            context.assets.open("tessdata/fas.traineddata").use { input ->
                tmp.outputStream().use(input::copyTo)
            }
            if (model.exists()) model.delete()
            check(tmp.renameTo(model)) { "Could not install Persian OCR model" }
        }
        val api = TessBaseAPI()
        val ok = try {
            api.init(root.absolutePath, "fas")
        } catch (t: Throwable) {
            Log.e(TAG, "Tesseract init threw", t)
            false
        }
        if (!ok) {
            try { api.recycle() } catch (_: Throwable) { }
            Log.e(TAG, "Tesseract init failed for the fas model")
            throw IllegalStateException("Could not initialize Persian OCR model")
        }
        return api
    }
}
