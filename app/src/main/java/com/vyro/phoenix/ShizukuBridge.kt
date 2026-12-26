package com.vyro.phoenix

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

object ShizukuBridge {

    private var pending: (() -> Unit)? = null
    private var listenerAdded = false

    fun binderAlive(): Boolean {
        return try { Shizuku.pingBinder() } catch (_: Exception) { false }
    }

    fun hasPermission(): Boolean {
        return try {
            binderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) { false }
    }

    fun ensureListener() {
        if (listenerAdded) return
        try {
            Shizuku.addRequestPermissionResultListener { requestCode, grantResult ->
                if (requestCode == 100 && grantResult == PackageManager.PERMISSION_GRANTED) {
                    val action = pending
                    pending = null
                    action?.invoke()
                }
            }
            listenerAdded = true
        } catch (_: Throwable) {}
    }

    fun requestPermission(onGranted: () -> Unit) {
        ensureListener()
        if (hasPermission()) {
            onGranted()
            return
        }
        if (!binderAlive()) return
        pending = onGranted
        try {
            Shizuku.requestPermission(100)
        } catch (_: Throwable) {}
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
