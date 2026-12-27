/*
 * Adaptado a Kotlin, en un solo archivo, de FSensor 3.0.7
 * (ComplimentaryRotation, Rotation y MedianFilter).
 *
 * Copyright 2024, Tracqi Technology, LLC
 * Licensed under the Apache License, Version 2.0: http://www.apache.org/licenses/LICENSE-2.0
 *
 * Cambios para VYRO Phoenix: sin commons-math ni ángulos de Euler; la corrección se guarda en la
 * rotación (en el original la deriva se acumulaba); se unifica el signo de los cuaterniones antes
 * de mezclar; la brújula es opcional y se ignora la gravedad durante sacudidas.
 */
package com.vyro.phoenix

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Mediana de las últimas [window] lecturas de cada eje: descarta golpes y picos. */
class MedianFilter(private val window: Int = 3) {
    private val history = Array(3) { FloatArray(window) }
    private val sorted = FloatArray(window)
    private val output = FloatArray(3)
    private var count = 0

    fun filter(values: FloatArray): FloatArray {
        for (axis in 0..2) history[axis][count % window] = values[axis]
        count++
        val n = minOf(count, window)
        for (axis in 0..2) {
            history[axis].copyInto(sorted, 0, 0, n)
            sorted.sort(0, n)
            output[axis] = sorted[n / 2]
        }
        return output
    }
}

/** Fusión complementaria: el giroscopio responde al instante; gravedad y brújula quitan la deriva. */
class ComplementaryFusion(private val timeConstant: Float = 0.5f) {

    private var q: FloatArray? = null // w, x, y, z: del celular al mundo (este, norte, arriba)
    private var lastNs = 0L
    private val accel = FloatArray(3)
    private val magnet = FloatArray(3)
    private var hasAccel = false
    private var hasMagnet = false
    @Volatile var useCompass = false

    fun reset() {
        q = null
        lastNs = 0L
    }

    fun onAcceleration(v: FloatArray) {
        v.copyInto(accel, 0, 0, 3)
        hasAccel = true
    }

    fun onMagnetic(v: FloatArray) {
        v.copyInto(magnet, 0, 0, 3)
        hasMagnet = true
    }

    /** Integra el giroscopio (rad/s) y corrige. Escribe la matriz 3x3 en [out]; false si no está lista. */
    fun onGyroscope(rate: FloatArray, timestampNs: Long, out: FloatArray): Boolean {
        if (!hasAccel) return false
        var rotation = q ?: initial() ?: return false
        val dt = (timestampNs - lastNs) / 1_000_000_000f
        lastNs = timestampNs
        if (dt > 0f && dt < 0.5f) {
            rotation = integrate(rotation, rate, dt)
            val weight = dt / (timeConstant + dt)
            val g = sqrt(accel[0] * accel[0] + accel[1] * accel[1] + accel[2] * accel[2])
            if (abs(g - 9.81f) < 1.5f) {
                val compass = if (useCompass) compassRotation() else null
                rotation = if (compass != null) blend(rotation, compass, weight)
                else correctTilt(rotation, g, weight)
            }
        }
        q = rotation
        toMatrix(rotation, out)
        return true
    }

    private fun initial(): FloatArray? {
        compassRotation()?.takeIf { useCompass }?.let { return it }
        // Sin brújula: se toma como "norte" la dirección hacia la que mira la cámara
        val u = normalized(accel[0], accel[1], accel[2]) ?: return null
        var nx = u[2] * u[0]
        var ny = u[2] * u[1]
        var nz = -1f + u[2] * u[2]
        if (nx * nx + ny * ny + nz * nz < 0.05f) { nx = -u[1] * u[0]; ny = 1f - u[1] * u[1]; nz = -u[1] * u[2] }
        val n = normalized(nx, ny, nz) ?: return null
        val e = cross(n, u)
        return fromMatrix(floatArrayOf(e[0], e[1], e[2], n[0], n[1], n[2], u[0], u[1], u[2]))
    }

    /** Orientación según gravedad + campo magnético, o null si hay un imán o metal cerca. */
    private fun compassRotation(): FloatArray? {
        if (!hasMagnet) return null
        val strength = sqrt(magnet[0] * magnet[0] + magnet[1] * magnet[1] + magnet[2] * magnet[2])
        if (strength < 25f || strength > 65f) return null
        val u = normalized(accel[0], accel[1], accel[2]) ?: return null
        val h = cross(magnet, u)
        val e = normalized(h[0], h[1], h[2]) ?: return null
        val n = cross(u, e)
        return fromMatrix(floatArrayOf(e[0], e[1], e[2], n[0], n[1], n[2], u[0], u[1], u[2]))
    }

    private fun correctTilt(r: FloatArray, g: Float, weight: Float): FloatArray {
        val m = FloatArray(9)
        toMatrix(r, m)
        val estimated = floatArrayOf(m[6], m[7], m[8]) // "arriba" visto desde el celular
        val measured = floatArrayOf(accel[0] / g, accel[1] / g, accel[2] / g)
        val axis = cross(measured, estimated)
        val a = normalized(axis[0], axis[1], axis[2]) ?: return r
        val dot = (estimated[0] * measured[0] + estimated[1] * measured[1] + estimated[2] * measured[2])
        val angle = acos(dot.coerceIn(-1f, 1f)) * weight
        val s = sin(angle / 2f)
        return multiply(r, floatArrayOf(cos(angle / 2f), a[0] * s, a[1] * s, a[2] * s))
    }

    private fun integrate(r: FloatArray, rate: FloatArray, dt: Float): FloatArray {
        val speed = sqrt(rate[0] * rate[0] + rate[1] * rate[1] + rate[2] * rate[2])
        if (speed < 1e-6f) return r
        val half = speed * dt / 2f
        val s = sin(half) / speed
        return multiply(r, floatArrayOf(cos(half), rate[0] * s, rate[1] * s, rate[2] * s))
    }

    private fun blend(a: FloatArray, b: FloatArray, weight: Float): FloatArray {
        // q y -q son la misma rotación: hay que elegir el mismo signo antes de mezclar
        val sign = if (a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3] < 0f) -1f else 1f
        return unit(FloatArray(4) { a[it] * (1f - weight) + sign * b[it] * weight })
    }

    private fun multiply(a: FloatArray, b: FloatArray) = unit(floatArrayOf(
        a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
        a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
        a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1],
        a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0]
    ))

    private fun unit(v: FloatArray): FloatArray {
        val n = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2] + v[3] * v[3])
        for (i in 0..3) v[i] /= n
        return v
    }

    private fun toMatrix(r: FloatArray, m: FloatArray) {
        val w = r[0]; val x = r[1]; val y = r[2]; val z = r[3]
        m[0] = 1 - 2 * (y * y + z * z); m[1] = 2 * (x * y - w * z); m[2] = 2 * (x * z + w * y)
        m[3] = 2 * (x * y + w * z); m[4] = 1 - 2 * (x * x + z * z); m[5] = 2 * (y * z - w * x)
        m[6] = 2 * (x * z - w * y); m[7] = 2 * (y * z + w * x); m[8] = 1 - 2 * (x * x + y * y)
    }

    /** Conversión estable para cualquier ángulo (la original fallaba cerca de 180°). */
    private fun fromMatrix(m: FloatArray): FloatArray {
        val t = m[0] + m[4] + m[8]
        val v = if (t > 0f) {
            val s = sqrt(t + 1f) * 2f
            floatArrayOf(s / 4f, (m[7] - m[5]) / s, (m[2] - m[6]) / s, (m[3] - m[1]) / s)
        } else if (m[0] > m[4] && m[0] > m[8]) {
            val s = sqrt(1f + m[0] - m[4] - m[8]) * 2f
            floatArrayOf((m[7] - m[5]) / s, s / 4f, (m[1] + m[3]) / s, (m[2] + m[6]) / s)
        } else if (m[4] > m[8]) {
            val s = sqrt(1f + m[4] - m[0] - m[8]) * 2f
            floatArrayOf((m[2] - m[6]) / s, (m[1] + m[3]) / s, s / 4f, (m[5] + m[7]) / s)
        } else {
            val s = sqrt(1f + m[8] - m[0] - m[4]) * 2f
            floatArrayOf((m[3] - m[1]) / s, (m[2] + m[6]) / s, (m[5] + m[7]) / s, s / 4f)
        }
        return unit(v)
    }

    private fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
    )

    private fun normalized(x: Float, y: Float, z: Float): FloatArray? {
        val n = sqrt(x * x + y * y + z * z)
        return if (n < 1e-5f) null else floatArrayOf(x / n, y / n, z / n)
    }
}
