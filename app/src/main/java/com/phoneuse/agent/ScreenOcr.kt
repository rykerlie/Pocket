package com.phoneuse.agent

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.phoneuse.screen.Bounds
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** On-device OCR combining Latin and Simplified/Traditional Chinese scripts. Never sends pixels anywhere. */
internal object ScreenOcr {
    data class Line(val text: String, val bounds: Bounds)

    suspend fun recognize(bitmap: Bitmap): List<Line> {
        val input = InputImage.fromBitmap(bitmap, 0)
        val latin = recognizeWith(TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS), input)
        val chinese = recognizeWith(
            TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()), input,
        )
        return (latin + chinese).distinctBy { it.text.trim().lowercase() to it.bounds }
    }

    private suspend fun recognizeWith(recognizer: TextRecognizer, input: InputImage): List<Line> =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { recognizer.close() }
            recognizer.process(input)
                .addOnSuccessListener { result ->
                    if (continuation.isActive) continuation.resume(lines(result))
                    recognizer.close()
                }
                .addOnFailureListener {
                    if (continuation.isActive) continuation.resume(emptyList())
                    recognizer.close()
                }
        }

    private fun lines(result: Text): List<Line> = result.textBlocks.flatMap { block ->
        block.lines.mapNotNull { line ->
            line.boundingBox?.takeUnless { it.isEmpty }?.let {
                Line(line.text, Bounds(it.left, it.top, it.right, it.bottom))
            }
        }
    }
}
