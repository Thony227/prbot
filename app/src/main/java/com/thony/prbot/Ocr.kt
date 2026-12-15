package com.thony.prbot

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Lecture de texte sur une capture d'écran (Android 11+), pour aider quand l'accessibilité ne voit pas un bouton. */
object Ocr {
    class Line(val text: String, val box: Rect)

    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun read(bmp: Bitmap): List<Line> = suspendCancellableCoroutine { cont ->
        try {
            recognizer.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { t ->
                    val out = ArrayList<Line>()
                    for (b in t.textBlocks) for (l in b.lines) {
                        val r = l.boundingBox ?: continue
                        out.add(Line(l.text, r))
                    }
                    if (cont.isActive) cont.resume(out)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(emptyList())
                }
        } catch (_: Throwable) {
            if (cont.isActive) cont.resume(emptyList())
        }
    }
}
