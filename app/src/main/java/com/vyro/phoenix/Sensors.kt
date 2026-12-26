package com.vyro.phoenix

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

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
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
