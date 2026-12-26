package com.vyro.phoenix

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector

/** Todo corre en el hilo de análisis de la cámara. Coordenadas 0..1 con la imagen derecha. */
class HandTracker(private val context: Context) {

    var onStatus: ((String) -> Unit)? = null
    @Volatile var detectObjects = false

    private var handLandmarker: HandLandmarker? = null
    private var objectDetector: ObjectDetector? = null
    private var tried = false
    private var lastTime = 0L
    private var frame = 0

    @Volatile var hand: Pair<Float, Float>? = null
        private set
    @Volatile var objects: List<Pair<Float, Float>> = emptyList()
        private set

    private fun base(model: String) =
        BaseOptions.builder().setModelAssetPath(model).setDelegate(Delegate.CPU).build()

    private fun init() {
        tried = true
        val status = StringBuilder()
        try {
            handLandmarker = HandLandmarker.createFromOptions(
                context,
                HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(base("hand_landmarker.task"))
                    .setRunningMode(RunningMode.VIDEO)
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .build()
            )
            status.append("Manos: OK")
        } catch (e: Throwable) {
            Log.e("VYRO", "HandLandmarker", e)
            status.append("Manos: ERROR ${e.message?.take(80)}")
        }
        try {
            objectDetector = ObjectDetector.createFromOptions(
                context,
                ObjectDetector.ObjectDetectorOptions.builder()
                    .setBaseOptions(base("efficientdet_lite0.tflite"))
                    .setRunningMode(RunningMode.VIDEO)
                    .setScoreThreshold(0.4f)
                    .setMaxResults(5)
                    // El modelo no conoce "basura": solo estos objetos parecidos
                    .setCategoryAllowlist(listOf("bottle", "cup", "banana", "apple", "orange", "fork", "spoon"))
                    .build()
            )
            status.append(" · Objetos: OK")
        } catch (e: Throwable) {
            Log.e("VYRO", "ObjectDetector", e)
            status.append(" · Objetos: ERROR ${e.message?.take(80)}")
        }
        Log.i("VYRO", status.toString())
        onStatus?.invoke(status.toString())
    }

    fun analyze(image: ImageProxy) {
        if (!tried) init()
        if (handLandmarker == null && objectDetector == null) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTime < 100) return
        lastTime = now

        val raw = image.toBitmap()
        val m = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
        val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        val mp = BitmapImageBuilder(bmp).build()

        val hands = handLandmarker?.detectForVideo(mp, now)?.landmarks()
        hand = hands?.firstOrNull()?.get(8)?.let { Pair(it.x(), it.y()) } // punta del índice

        if (detectObjects && frame++ % 5 == 0) {
            // En objetos la caja viene en píxeles: se normaliza
            objects = objectDetector?.detectForVideo(mp, now)?.detections()?.map {
                val b = it.boundingBox()
                Pair((b.left + b.right) / 2f / bmp.width, b.bottom / bmp.height)
            } ?: emptyList()
        } else if (!detectObjects) {
            objects = emptyList()
        }
        mp.close()
    }

    fun close() {
        try { handLandmarker?.close() } catch (_: Throwable) {}
        try { objectDetector?.close() } catch (_: Throwable) {}
        handLandmarker = null
        objectDetector = null
    }
}
