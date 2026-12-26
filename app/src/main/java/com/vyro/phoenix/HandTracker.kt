package com.vyro.phoenix

import android.content.Context
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.MediaImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetectorResult
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.components.containers.Detection

class HandTracker(private val context: Context) {

    private var handLandmarker: HandLandmarker? = null
    private var objectDetector: ObjectDetector? = null
    private var initialized = false
    private var lastTime = 0L
    private var frameCount = 0
    private var errors = 0

    @Volatile private var lastHand: List<NormalizedLandmark>? = null
    @Volatile private var lastHandRot = 0
    @Volatile private var lastObjects: List<Detection> = emptyList()
    @Volatile private var lastObjRot = 0

    fun init() {
        if (initialized) return
        try {
            val base = BaseOptions.builder()
                .setModelAssetPath("hand_landmarker.task")
                .setDelegate(Delegate.GPU)
                .build()
            val hOpts = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(base)
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .build()
            handLandmarker = HandLandmarker.createFromOptions(context, hOpts)

            val objBase = BaseOptions.builder()
                .setModelAssetPath("efficientdet_lite0.tflite")
                .setDelegate(Delegate.GPU)
                .build()
            val oOpts = ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(objBase)
                .setRunningMode(RunningMode.VIDEO)
                .setScoreThreshold(0.35f)
                .setMaxResults(8)
                .build()
            objectDetector = ObjectDetector.createFromOptions(context, oOpts)
            initialized = true
            Log.i("VYRO", "HandTracker: modelos cargados OK (GPU)")
        } catch (e: Throwable) {
            Log.e("VYRO", "HandTracker GPU falló: ${e.message}")
            try {
                val baseCpu = BaseOptions.builder()
                    .setModelAssetPath("hand_landmarker.task")
                    .setDelegate(Delegate.CPU)
                    .build()
                val hOpts = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(baseCpu)
                    .setRunningMode(RunningMode.VIDEO)
                    .setNumHands(1)
                    .build()
                handLandmarker = HandLandmarker.createFromOptions(context, hOpts)

                val objCpu = BaseOptions.builder()
                    .setModelAssetPath("efficientdet_lite0.tflite")
                    .setDelegate(Delegate.CPU)
                    .build()
                val oOpts = ObjectDetector.ObjectDetectorOptions.builder()
                    .setBaseOptions(objCpu)
                    .setRunningMode(RunningMode.VIDEO)
                    .setScoreThreshold(0.35f)
                    .setMaxResults(8)
                    .build()
                objectDetector = ObjectDetector.createFromOptions(context, oOpts)
                initialized = true
                Log.i("VYRO", "HandTracker: modelos cargados OK (CPU)")
            } catch (e2: Throwable) {
                Log.e("VYRO", "HandTracker CPU falló: ${e2.message}")
            }
        }
    }

    fun isReady(): Boolean = initialized

    fun analyze(image: ImageProxy) {
        if (!initialized) return
        val now = System.currentTimeMillis()
        if (now - lastTime < 100) return
        lastTime = now
        try {
            val mpImage = MediaImageBuilder(image.image!!).build()
            val rot = image.imageInfo.rotationDegrees

            val hr: HandLandmarkerResult? = handLandmarker?.detect(mpImage)
            if (hr != null && hr.landmarks().isNotEmpty()) {
                lastHand = hr.landmarks()[0]
                lastHandRot = rot
            } else {
                lastHand = null
            }

            if (frameCount++ % 3 == 0) {
                val or: ObjectDetectorResult? = objectDetector?.detect(mpImage)
                if (or != null) {
                    lastObjects = or.detections()
                    lastObjRot = rot
                }
            }
        } catch (e: Throwable) {
            if (errors < 5) {
                Log.e("VYRO", "HandTracker.analyze error: ${e.message}")
                errors++
            }
        }
    }

    private fun rotate(x: Float, y: Float, rot: Int): Pair<Float, Float> {
        return when (rot) {
            90 -> Pair(1f - y, x)
            180 -> Pair(1f - x, 1f - y)
            270 -> Pair(y, 1f - x)
            else -> Pair(x, y)
        }
    }

    fun getHandNdc(): Pair<Float, Float>? {
        val hand = lastHand ?: return null
        val lm = hand[8] // punta del dedo índice
        val (rx, ry) = rotate(lm.x(), lm.y(), lastHandRot)
        return Pair(rx * 2f - 1f, 1f - ry * 2f)
    }

    fun getObjectNdc(): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        val list = lastObjects
        for (d in list) {
            val b = d.boundingBox()
            val cx = (b.left + b.right) / 2f
            val cy = b.bottom
            val (rx, ry) = rotate(cx, cy, lastObjRot)
            out.add(Pair(rx * 2f - 1f, 1f - ry * 2f))
        }
        return out
    }

    fun close() {
        try { handLandmarker?.close() } catch (_: Throwable) {}
        try { objectDetector?.close() } catch (_: Throwable) {}
        handLandmarker = null
        objectDetector = null
        initialized = false
    }
}
