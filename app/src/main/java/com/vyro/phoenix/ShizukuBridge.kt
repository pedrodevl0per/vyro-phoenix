package com.vyro.phoenix

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

object ShizukuBridge {

    fun check(): String {
        return try {
            if (!Shizuku.pingBinder()) "Shizuku no está iniciado"
            else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(1)
                "Aceptá el permiso de Shizuku"
            } else ""
        } catch (e: Exception) {
            "Shizuku: ${e.message}"
        }
    }

    fun run(vararg cmd: String): String? {
        return try {
            val stringArray = java.lang.reflect.Array.newInstance(String::class.java, 0).javaClass
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                stringArray,
                stringArray,
                String::class.java
            )
            m.isAccessible = true
            val arr = arrayOf(*cmd)
            val p = m.invoke(null, arr, null, null) as Process
            val err = p.errorStream.bufferedReader().readText()
            p.waitFor()
            err.ifBlank { null }
        } catch (e: Exception) {
            e.toString()
        }
    }
}
