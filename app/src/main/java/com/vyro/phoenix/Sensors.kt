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
    // La gravedad fusionada solo es mejor que el acelerómetro si hay giroscopio
    private val gravity = if (hasGyro) sm.getDefaultSensor(Sensor.TYPE_GRAVITY) else null
    private val magnet = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    @Volatile private var field: FloatArray? = null
    private val headingR = FloatArray(9)
    private val headingView = FloatArray(16)

    fun description(): String {
        fun yes(b: Boolean) = if (b) "sí" else "no"
        return "Sensores: giroscopio ${yes(hasGyro)} · acelerómetro ${yes(acc != null)} · brújula ${yes(magnet != null)}"
    }

    /** Rumbo por brújula en grados, o null si no es confiable (imanes, metal, mirando muy abajo). */
    fun heading(displayDeg: Int): Float? {
        val f = field ?: return null
        val strength = kotlin.math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2])
        if (strength < 25f || strength > 65f || kotlin.math.abs(pitch) > 60f) return null
        if (!SensorManager.getRotationMatrix(headingR, null, floatArrayOf(gx, gy, gz), f)) return null
        VyroMath.viewFromSensor(headingR, displayDeg, headingView)
        return VyroMath.yawOfView(headingView)
    }

    private val rotMat = FloatArray(9)
    @Volatile var matrix: FloatArray? = null
        private set
    @Volatile var pitch = 0f
        private set
    @Volatile var gx = 0f
        private set
    @Volatile var gy = 0f
        private set
    @Volatile private var gz = 0f

    fun start() {
        if (hasGyro) sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME)
        (gravity ?: acc)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        magnet?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        sm.unregisterListener(this)
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
            field = e.values.copyOf()
        } else if (e.sensor.type == Sensor.TYPE_ACCELEROMETER || e.sensor.type == Sensor.TYPE_GRAVITY) {
            // Filtro adaptable: quieto suaviza mucho, en movimiento responde casi al instante
            val change = kotlin.math.abs(e.values[0] - gx) + kotlin.math.abs(e.values[1] - gy) +
                kotlin.math.abs(e.values[2] - gz)
            val k = (0.12f + change * 0.2f).coerceAtMost(0.8f)
            gx += (e.values[0] - gx) * k
            gy += (e.values[1] - gy) * k
            gz += (e.values[2] - gz) * k
            pitch = VyroMath.pitchFromGravity(gx, gy, gz)
        } else {
            SensorManager.getRotationMatrixFromVector(rotMat, e.values)
            matrix = rotMat.copyOf()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
