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

/** La detección corre en su propio hilo para no frenar el giro. Coordenadas 0..1. */
class HandTracker(private val context: Context) {

    var onStatus: ((String) -> Unit)? = null
    @Volatile var detectObjects = false

    private var handLandmarker: HandLandmarker? = null
    private var objectDetector: ObjectDetector? = null
    private var tried = false
    private var lastTime = 0L
    private var frame = 0
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    
                // Calcular distancia 3D real entre pulgar e índice (sin usar pow)
            val thumbTip = pts[4]
            val indexTip = pts[8]
            
            val dx = (thumbTip.x() - indexTip.x()).toDouble()
            val dy = (thumbTip.y() - indexTip.y()).toDouble()
            val dz = (thumbTip.z() - indexTip.z()).toDouble()
            
            // Teorema de Pitágoras en 3D
            val pinchDist3D = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)

            // Usar distancia 3D en vez de ratio 2D para más precisión
            pinchFrames = if (pinchDist3D < 0.05) pinchFrames + 1 else 0
            pinching = if (pinching) pinchDist3D < 0.08 else pinchFrames >= 2

    private var pinching = false
    private var pinchFrames = 0
    /** Milisegundos entre detecciones; el renderer lo sube si faltan FPS. */
    @Volatile var interval = 45L
    private var lastSeen = 0L

    @Volatile var hand: Hand? = null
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
                    .setMinHandDetectionConfidence(0.6f)
                    .setMinHandPresenceConfidence(0.6f)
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
        if (worker.isShutdown) return
        val now = SystemClock.uptimeMillis()
        val wait = if (now - lastSeen > 2000) maxOf(interval, 140L) else interval
        if (now - lastTime < wait || !busy.compareAndSet(false, true)) return
        lastTime = now

        val raw: Bitmap
        val degrees = image.imageInfo.rotationDegrees.toFloat()
        try {
            raw = image.toBitmap()
        } catch (e: Throwable) {
            busy.set(false)
            throw e
        }
        worker.execute {
            try {
                detect(raw, degrees, now)
            } catch (e: Throwable) {
                Log.e("VYRO", "Detección: ${e.message}")
            } finally {
                busy.set(false)
            }
        }
    }

    private fun detect(raw: Bitmap, degrees: Float, now: Long) {
        if (!tried) init()
        if (handLandmarker == null && objectDetector == null) return
        
        val m = Matrix().apply { postRotate(degrees) }
        val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        val mp = BitmapImageBuilder(bmp).build()

        val hands = handLandmarker?.detectForVideo(mp, now)?.landmarks()
        val pts = hands?.firstOrNull()
        
        if (pts != null && kotlin.math.hypot(
                (pts[9].x() - pts[0].x()) * bmp.width, (pts[9].y() - pts[0].y()) * bmp.height
            ) > bmp.width * 0.04f
        ) {
            val xs = FloatArray(21) { pts[it].x() * bmp.width }
            val ys = FloatArray(21) { pts[it].y() * bmp.height }
            val (ratio, open) = VyroMath.handGesture(xs, ys)

            // Calcular distancia 3D real entre pulgar e índice
            val thumbTip = pts[4]
            val indexTip = pts[8]
            val pinchDist3D = kotlin.math.sqrt(
                kotlin.math.pow((thumbTip.x() - indexTip.x()).toDouble(), 2.0) +
                kotlin.math.pow((thumbTip.y() - indexTip.y()).toDouble(), 2.0) +
                kotlin.math.pow((thumbTip.z() - indexTip.z()).toDouble(), 2.0)
            )

            // Usar distancia 3D en vez de ratio 2D para más precisión
            pinchFrames = if (pinchDist3D < 0.05) pinchFrames + 1 else 0
            pinching = if (pinching) pinchDist3D < 0.08 else pinchFrames >= 2
            
            // <-- CORRECCIÓN AQUÍ: Mapeamos los 21 puntos normalizados (0.0 a 1.0)
            val landmarksList = pts.map { Pair(it.x(), it.y()) }
            
            hand = Hand(
                x = (pts[4].x() + pts[8].x()) / 2f, 
                y = (pts[4].y() + pts[8].y()) / 2f, 
                pinch = pinching, 
                open = open,
                landmarks = landmarksList // <-- PASAMOS LA LISTA COMPLETA
            )
        } else if (now - lastSeen > 300) {
            pinching = false
            pinchFrames = 0
            hand = null
        }

        if (detectObjects && frame++ % 10 == 0) {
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
        if (worker.isShutdown) return
        worker.execute {
            try { handLandmarker?.close() } catch (_: Throwable) {}
            try { objectDetector?.close() } catch (_: Throwable) {}
            handLandmarker = null
            objectDetector = null
        }
        worker.shutdown()
    }
}
