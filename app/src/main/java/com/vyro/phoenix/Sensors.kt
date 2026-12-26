package com.vyro.phoenix

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

class Sensors(context: Context) : SensorEventListener {

    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    // Sin magnetómetro si se puede: no salta cerca de metales
    private val rot = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    val hasGyro: Boolean = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null && rot != null

    private val rotMat = FloatArray(9)
    @Volatile var matrix: FloatArray? = null
        private set
    @Volatile var pitch = 0f
        private set
    private var gx = 0f
    private var gy = 0f
    private var gz = 0f

    fun start() {
        if (hasGyro) sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME)
        acc?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sm.unregisterListener(this)
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            gx += (e.values[0] - gx) * 0.15f
            gy += (e.values[1] - gy) * 0.15f
            gz += (e.values[2] - gz) * 0.15f
            pitch = VyroMath.pitchFromGravity(gx, gy, gz)
        } else {
            SensorManager.getRotationMatrixFromVector(rotMat, e.values)
            matrix = rotMat.copyOf()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
