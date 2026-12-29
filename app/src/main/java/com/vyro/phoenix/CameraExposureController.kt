package com.vyro.phoenix

import android.util.Log
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import kotlin.math.max
import kotlin.math.min

class CameraExposureController(
    private val cameraControl: CameraControl?,
    private val cameraInfo: CameraInfo?
) {
    companion object {
        private const val TAG = "VYRO_Exposure"
        private const val TARGET_BRIGHTNESS = 0.4f // Brillo objetivo (0.0 a 1.0)
        private const val BRIGHTNESS_THRESHOLD = 0.1f // Margen de tolerancia
        private const val MAX_EXPOSURE_COMPENSATION = 2.0f // Máximo ajuste (+2 EV)
        private const val MIN_EXPOSURE_COMPENSATION = -2.0f // Mínimo ajuste (-2 EV)
        private const val SMOOTHING_FACTOR = 0.3f // Factor de suavizado (0.0 a 1.0)
    }

    private var currentExposureCompensation = 0f
    private var targetExposureCompensation = 0f
    private var isAdjusting = false

    fun adjustExposure(averageBrightness: Float) {
        if (cameraControl == null || cameraInfo == null) return

        val brightnessError = TARGET_BRIGHTNESS - averageBrightness
        
        // Solo ajustar si el error es significativo
        if (kotlin.math.abs(brightnessError) < BRIGHTNESS_THRESHOLD) {
            isAdjusting = false
            return
        }

        isAdjusting = true
        
        // Calcular compensación necesaria (proporcional al error)
        val exposureAdjustment = brightnessError * 3.0f // Multiplicador para respuesta más rápida
        
        // Aplicar límites
        val newTargetExposure = (currentExposureCompensation + exposureAdjustment)
            .coerceIn(MIN_EXPOSURE_COMPENSATION, MAX_EXPOSURE_COMPENSATION)
        
        targetExposureCompensation = newTargetExposure
        
        // Suavizar el cambio para evitar saltos bruscos
        val smoothedExposure = currentExposureCompensation + 
            (targetExposureCompensation - currentExposureCompensation) * SMOOTHING_FACTOR
        
        applyExposure(smoothedExposure)
    }

    private fun applyExposure(exposureValue: Float) {
        try {
            cameraControl?.setExposureCompensationIndex(
                exposureValue.toInt()
            )
            currentExposureCompensation = exposureValue
            Log.d(TAG, "Exposure adjusted to: $exposureValue EV")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to adjust exposure: ${e.message}")
        }
    }

    fun resetExposure() {
        currentExposureCompensation = 0f
        targetExposureCompensation = 0f
        isAdjusting = false
        cameraControl?.setExposureCompensationIndex(0)
    }
}
