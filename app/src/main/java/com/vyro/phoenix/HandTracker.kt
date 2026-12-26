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
                   
