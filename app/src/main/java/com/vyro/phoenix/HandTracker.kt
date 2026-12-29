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

    // Clase Hand con la propiedad landmarks incluida
    class Hand(
        val x: Float, 
        val y: Float, 
        val pinch: Boolean, 
        val open: Boolean,
        val landmarks: List<Pair<Float, Float>>? = null
    )

    private var pinching = false
    private var pinchFrames = 0
    
    // Intervalo reducido a 25ms para máxima fluidez (40 FPS de detección)
    @Volatile var interval = 25L
    private var lastSeen = 0L

    @Volatile var hands: List<Hand> = emptyList()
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
                    .setNumHands(1) // 1 mano para máxima estabilidad y rendimiento
                    .setMinHandDetectionConfidence(0.75f)  // Más estricto: menos falsos positivos
                    .setMinHandPresenceConfidence(0.75f)   // Más estricto
                    .setMinTrackingConfidence(0.6f)        // Más estricto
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

        // 1. Obtenemos todas las manos detectadas
        val allHands = handLandmarker?.detectForVideo(mp, now)?.landmarks()
        
        if (allHands != null && allHands.isNotEmpty()) {
            // 2. Filtramos: solo nos quedamos con manos que tengan un tamaño mínimo real
            // Esto elimina los "falsos positivos" donde detecta una mancha como mano
            val validHands = allHands.filter { pts ->
                val wrist = pts[0]
                val middleTip = pts[12]
                val handSize = kotlin.math.hypot(
                    (middleTip.x() - wrist.x()) * bmp.width,
                    (middleTip.y() - wrist.y()) * bmp.height
                )
                handSize > bmp.width * 0.08f // Debe ocupar al menos el 8% del ancho de la imagen
            }

            if (validHands.isNotEmpty()) {
                // Tomamos la mano más prominente (la primera que pasó el filtro)
                val pts = validHands.first()
                
                val xs = FloatArray(21) { pts[it].x() * bmp.width }
                val ys = FloatArray(21) { pts[it].y() * bmp.height }
                val (ratio, open) = VyroMath.handGesture(xs, ys)

                val thumbTip = pts[4]
                val indexTip = pts[8]
                val dx = (thumbTip.x() - indexTip.x()).toDouble()
                val dy = (thumbTip.y() - indexTip.y()).toDouble()
                val pinchDist2D = kotlin.math.sqrt(dx * dx + dy * dy)

                // 3. Lógica de histeresis CORRECTA a nivel de clase (no redefinida como val local)
                pinchFrames = if (pinchDist2D < 0.08) pinchFrames + 1 else 0
                
                if (pinching) {
                    // Si ya está pellizcando, requiere separarse más de 0.12 para soltarse
                    pinching = pinchDist2D < 0.12 
                } else {
                    // Si no está pellizcando, requiere 2 frames seguidos < 0.08 para activarse
                    pinching = pinchFrames >= 2 
                }
                
                val landmarksList = pts.map { Pair(it.x(), it.y()) }
                
                // Asignamos a la propiedad de la clase
                this.hands = listOf(Hand(
                    x = (pts[4].x() + pts[8].x()) / 2f, 
                    y = (pts[4].y() + pts[8].y()) / 2f, 
                    pinch = pinching, 
                    open = open,
                    landmarks = landmarksList
                ))
                lastSeen = now
            } else {
                // Mano detectada pero demasiado pequeña (probablemente ruido)
                if (now - lastSeen > 300) {
                    this.hands = emptyList()
                    pinching = false
                    pinchFrames = 0
                }
            }
        } else {
            // No se detectó ninguna mano
            if (now - lastSeen > 300) {
                this.hands = emptyList()
                pinching = false
                pinchFrames = 0
            }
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
