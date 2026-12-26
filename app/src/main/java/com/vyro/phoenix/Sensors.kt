package com.vyro.phoenix

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

class Sensors(context: Context) : SensorEventListener {

    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val rotMat = FloatArray(9)
    private val orientation = FloatArray(3)

    @Volatile var yaw = 0f
    @Volatile var pitch = 0f
    @Volatile var roll = 0f
    @Volatile var gravX = 0f
    @Volatile var gravY = 0f
    @Volatile var gravZ = 1f
    @Volatile var hasGyro = false

    // Flujo óptico por cámara (para A16 sin giroscopio)
    private val flowYaw = 0f
    private val flowPitch = 0f

    fun start() {
        hasGyro = rot != null
        rot?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        acc?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sm.unregisterListener(this)
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMat, e.values)
                SensorManager.getOrientation(rotMat, orientation)
                yaw = Math.toDegrees(orientation[0].toDouble()).toFloat()
                pitch = Math.toDegrees(orientation[1].toDouble()).toFloat()
                roll = Math.toDegrees(orientation[2].toDouble()).toFloat()
            }
            Sensor.TYPE_ACCELEROMETER -> {
                gravX = e.values[0]
                gravY = e.values[1]
                gravZ = e.values[2]
                if (!hasGyro) {
                    val norm = sqrt(gravX * gravX + gravY * gravY + gravZ * gravZ)
                    if (norm > 0.1f) {
                        val accPitch = Math.toDegrees(
                            atan2(gravY.toDouble(), sqrt((gravX * gravX + gravZ * gravZ).toDouble()))
                        ).toFloat()
                        pitch = pitch * 0.8f + accPitch * 0.2f
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
