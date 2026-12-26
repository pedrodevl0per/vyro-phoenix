package com.vyro.phoenix

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object VyroMath {

    /**
     * Matriz de vista (column-major, 4x4) desde la matriz 3x3 del sensor
     * (dispositivo -> mundo: X este, Y norte, Z arriba), compensando la rotación de pantalla.
     * Mundo OpenGL: X derecha, Y arriba, -Z adelante.
     */
    fun viewFromSensor(r: FloatArray, displayDeg: Int, out: FloatArray) {
        // Ejes de la pantalla (derecha, arriba) en coordenadas del dispositivo
        val rx: Float; val ry: Float; val ux: Float; val uy: Float
        when (displayDeg) {
            90 -> { rx = 0f; ry = -1f; ux = 1f; uy = 0f }
            180 -> { rx = -1f; ry = 0f; ux = 0f; uy = -1f }
            270 -> { rx = 0f; ry = 1f; ux = -1f; uy = 0f }
            else -> { rx = 1f; ry = 0f; ux = 0f; uy = 1f }
        }
        out.fill(0f)
        fun row(i: Int, x: Float, y: Float, z: Float) {
            val e = r[0] * x + r[1] * y + r[2] * z
            val n = r[3] * x + r[4] * y + r[5] * z
            val up = r[6] * x + r[7] * y + r[8] * z
            out[i] = e; out[4 + i] = up; out[8 + i] = -n
        }
        row(0, rx, ry, 0f)
        row(1, ux, uy, 0f)
        row(2, 0f, 0f, 1f)
        out[15] = 1f
    }

    /** Hacia dónde mira la vista, en grados (positivo = izquierda). */
    fun yawOfView(v: FloatArray): Float =
        Math.toDegrees(atan2(v[2].toDouble(), v[10].toDouble())).toFloat()

    /** Inclinación de la cámara trasera según la gravedad (positivo = mirando arriba). */
    fun pitchFromGravity(x: Float, y: Float, z: Float): Float {
        val n = sqrt(x * x + y * y + z * z)
        if (n < 0.1f) return 0f
        return -Math.toDegrees(asin((z / n).toDouble().coerceIn(-1.0, 1.0))).toFloat()
    }

    /** Dirección en el mundo del rayo que pasa por un punto NDC de la pantalla. */
    fun ray(view: FloatArray, proj0: Float, proj5: Float, nx: Float, ny: Float): FloatArray {
        val ex = nx / proj0; val ey = ny / proj5; val ez = -1f
        return floatArrayOf(
            view[0] * ex + view[1] * ey + view[2] * ez,
            view[4] * ex + view[5] * ey + view[6] * ez,
            view[8] * ex + view[9] * ey + view[10] * ez
        )
    }

    /**
     * Corte del rayo con un panel vertical a [dist] metros, girado [yawDeg] y a altura [cy].
     * Devuelve (u, v) de 0 a 1 con v=0 arriba, o null si no lo toca.
     */
    fun hitPanel(d: FloatArray, yawDeg: Float, dist: Float, cy: Float, w: Float, h: Float): Pair<Float, Float>? {
        val a = Math.toRadians(yawDeg.toDouble())
        val c = cos(a).toFloat(); val s = sin(a).toFloat()
        val lx = c * d[0] - s * d[2]
        val lz = s * d[0] + c * d[2]
        if (lz >= -1e-5f) return null
        val t = -dist / lz
        val u = (lx * t) / w + 0.5f
        val v = 0.5f - (d[1] * t - cy) / h
        return if (u in 0f..1f && v in 0f..1f) Pair(u, v) else null
    }

    /**
     * Desplazamiento horizontal entre dos perfiles de columnas: cur[x] ~ prev[x + s].
     * Devuelve 0 si la imagen no tiene textura suficiente.
     */
    fun profileShift(prev: FloatArray, cur: FloatArray, maxShift: Int): Float {
        val n = cur.size
        var mean = 0f; for (v in cur) mean += v; mean /= n
        var dev = 0f; for (v in cur) dev += abs(v - mean); dev /= n
        if (dev < 3f) return 0f
        var meanPrev = 0f; for (v in prev) meanPrev += v; meanPrev /= n
        val cost = FloatArray(2 * maxShift + 1)
        var best = maxShift
        for (s in -maxShift..maxShift) {
            var sum = 0f; var count = 0
            for (x in 0 until n) {
                val p = x + s
                if (p < 0 || p >= n) continue
                sum += abs((cur[x] - mean) - (prev[p] - meanPrev)); count++
            }
            val i = s + maxShift
            cost[i] = sum / count
            if (cost[i] < cost[best]) best = i
        }
        var shift = (best - maxShift).toFloat()
        if (best > 0 && best < cost.size - 1) {
            val den = cost[best - 1] - 2f * cost[best] + cost[best + 1]
            if (den > 1e-6f) shift += 0.5f * (cost[best - 1] - cost[best + 1]) / den
        }
        return shift
    }

    /**
     * Qué celdas de la imagen son piso: crece desde abajo al centro mientras el color se parezca.
     * [rgb] tiene cols*rows*3 valores, fila 0 arriba. Devuelve todo false si abajo no hay un color parejo.
     */
    fun floorMask(rgb: FloatArray, cols: Int, rows: Int): BooleanArray {
        val mask = BooleanArray(cols * rows)
        val seeds = ArrayList<Int>()
        for (y in rows - 3 until rows) for (x in cols / 3 until cols * 2 / 3) seeds.add(y * cols + x)
        val mean = FloatArray(3)
        for (i in seeds) for (c in 0..2) mean[c] += rgb[i * 3 + c] / seeds.size

        // El tono pesa más que el brillo, para tolerar sombras
        fun diff(i: Int, r: Float, g: Float, b: Float): Float {
            val l1 = rgb[i * 3] + rgb[i * 3 + 1] + rgb[i * 3 + 2] + 1f
            val l2 = r + g + b + 1f
            val chroma = abs(rgb[i * 3] / l1 - r / l2) + abs(rgb[i * 3 + 1] / l1 - g / l2)
            return chroma * 300f + abs(l1 - l2) / 3f * 0.5f
        }

        val good = seeds.filter { diff(it, mean[0], mean[1], mean[2]) < 30f }
        if (good.size < seeds.size * 0.7f) return mask
        val queue = ArrayDeque<Int>()
        for (i in good) { mask[i] = true; queue.add(i) }
        while (queue.isNotEmpty()) {
            val i = queue.removeFirst()
            val x = i % cols
            val y = i / cols
            val next = intArrayOf(
                if (x > 0) i - 1 else -1, if (x < cols - 1) i + 1 else -1,
                if (y > 0) i - cols else -1, if (y < rows - 1) i + cols else -1
            )
            for (n in next) {
                if (n < 0 || mask[n]) continue
                // parecido a la celda vecina (sin bordes) y no muy lejos del color inicial
                if (diff(n, rgb[i * 3], rgb[i * 3 + 1], rgb[i * 3 + 2]) < 20f &&
                    diff(n, mean[0], mean[1], mean[2]) < 45f
                ) { mask[n] = true; queue.add(n) }
            }
        }
        return mask
    }
}
