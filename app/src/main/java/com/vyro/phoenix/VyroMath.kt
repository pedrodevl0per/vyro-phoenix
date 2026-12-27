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

    /**
     * Gestos a partir de los 21 puntos de la mano (x, y en píxeles).
     * Devuelve (cuánto está cerrado el pellizco, palma abierta). Pellizco: ratio chico.
     */
    fun handGesture(x: FloatArray, y: FloatArray): Pair<Float, Boolean> {
        fun d(a: Int, b: Int) = sqrt((x[a] - x[b]) * (x[a] - x[b]) + (y[a] - y[b]) * (y[a] - y[b]))
        val size = d(0, 9).coerceAtLeast(1f) // muñeca a base del dedo medio
        val pinch = d(4, 8) / size
        val open = pinch > 0.8f && intArrayOf(8, 12, 16, 20).all { d(0, it) > d(0, it - 2) * 1.2f }
        return Pair(pinch, open)
    }

    /**
     * Movimiento de la imagen (cur[x,y] ~ prev[x+dx, y+dy]) siguiendo varios bloques.
     * Se usa la mediana, así una mano o algo que pasa no arrastra la vista.
     * Devuelve null si no hay suficientes bloques con bordes.
     */
    fun blockShift(prev: IntArray, cur: IntArray, w: Int, h: Int): Pair<Float, Float>? {
        val size = 16; val rx = 24; val ry = 12
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        val cost = IntArray(2 * rx + 1)
        for (row in 0 until 3) for (col in 0 until 6) {
            val x0 = rx + col * (w - 2 * rx - size) / 5
            val y0 = ry + row * (h - 2 * ry - size) / 2
            var edges = 0
            for (y in 0 until size step 2) for (x in 0 until size step 2) {
                val i = (y0 + y) * w + x0 + x
                edges += kotlin.math.abs(cur[i + 1] - cur[i])
            }
            if (edges < 64 * 4) continue // liso: no sirve para medir
            var best = Int.MAX_VALUE; var bx = 0; var by = 0
            for (sy in -ry..ry) for (sx in -rx..rx) {
                var sad = 0
                for (y in 0 until size step 2) {
                    var a = (y0 + y) * w + x0
                    var b = (y0 + y + sy) * w + x0 + sx
                    for (x in 0 until size step 2) {
                        sad += kotlin.math.abs(cur[a] - prev[b]); a += 2; b += 2
                    }
                    if (sad >= best) break
                }
                if (sad < best) { best = sad; bx = sx; by = sy }
            }
            if (best > 64 * 25 || kotlin.math.abs(bx) == rx) continue // no se parece: descartado
            // ajuste fino entre píxeles
            for (sx in bx - 1..bx + 1) {
                var sad = 0
                for (y in 0 until size step 2) for (x in 0 until size step 2)
                    sad += kotlin.math.abs(cur[(y0 + y) * w + x0 + x] - prev[(y0 + y + by) * w + x0 + x + sx])
                cost[sx + rx] = sad
            }
            val l = cost[bx - 1 + rx]; val c = cost[bx + rx]; val r = cost[bx + 1 + rx]
            val den = l - 2 * c + r
            xs.add(bx + if (den > 0) 0.5f * (l - r) / den else 0f)
            ys.add(by.toFloat())
        }
        if (xs.size < 4) return null
        xs.sort(); ys.sort()
        return Pair(xs[xs.size / 2], ys[ys.size / 2])
    }

    /** Inclinación lateral de la cabeza en grados, según la gravedad. 0 si el celular está acostado. */
    fun rollFromGravity(x: Float, y: Float, displayDeg: Int): Float {
        if (x * x + y * y < 12f) return 0f
        val (side, up) = if (displayDeg == 270) Pair(-y, -x) else Pair(y, x)
        return Math.toDegrees(atan2(side.toDouble(), up.toDouble())).toFloat()
    }

    fun wrapDeg(a: Float): Float {
        var x = a % 360f
        if (x > 180f) x -= 360f
        if (x < -180f) x += 360f
        return x
    }

    /** Filtro "One Euro": quita vibración en reposo y casi no retrasa al moverse. */
    class OneEuro(private val minCutoff: Float, private val beta: Float) {
        private var value = Float.NaN
        private var speed = 0f

        private fun alpha(cutoff: Float, dt: Float) = 1f / (1f + 1f / (6.2832f * cutoff * dt))

        fun filter(x: Float, dt: Float): Float {
            if (value.isNaN()) { value = x; return x }
            speed += ((x - value) / dt - speed) * alpha(1f, dt)
            value += (x - value) * alpha(minCutoff + beta * abs(speed), dt)
            return value
        }
    }

    /** Giro por cámara (rápido) con corrección muy lenta de la brújula contra la deriva. */
    class YawFusion {
        private var yaw = 0f
        private var reference: Float? = null

        fun update(cameraDelta: Float, heading: Float?): Float {
            yaw += cameraDelta
            if (heading == null) { reference = null; return yaw }
            val offset = wrapDeg(heading - yaw)
            val ref = reference
            if (ref == null) reference = offset
            else yaw += (wrapDeg(offset - ref) * 0.004f).coerceIn(-0.05f, 0.05f)
            return yaw
        }
    }
}
