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
}
