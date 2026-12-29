package com.vyro.phoenix

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

data class SpaceState(
    val name: String,
    val dockYaw: Float = 0f,
    val dockOff: Float = 0f,
    val uiYaw: Float = 0f,
    val uiOff: Float = 0f,
    val uiScale: Float = 1f,
    val panelYaw: Float = 0f,
    val panelOff: Float = 0f,
    val panelScale: Float = 1f,
    val vrFov: Float = 90f,
    val ipd: Float = 0.064f,
    val distortionK1: Float = 0.18f,
    val distortionK2: Float = 0.05f,
    val vignette: Float = 0.2f,
    val openApps: List<String> = emptyList() // Paquetes de apps flotantes abiertas
)

class SpaceManager(private val context: Context) {
    
    companion object {
        private const val PREFS_NAME = "vyro_spaces"
        private const val MAX_SPACES = 5
    }
    
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    
    fun saveSpace(index: Int, state: SpaceState): Boolean {
        if (index !in 0 until MAX_SPACES) return false
        val json = gson.toJson(state)
        prefs.edit().putString("space_$index", json).apply()
        return true
    }
    
    fun loadSpace(index: Int): SpaceState? {
        if (index !in 0 until MAX_SPACES) return null
        val json = prefs.getString("space_$index", null) ?: return null
        return try {
            gson.fromJson(json, SpaceState::class.java)
        } catch (e: Exception) {
            null
        }
    }
    
    fun getSpaceName(index: Int): String {
        return loadSpace(index)?.name ?: "Espacio $index"
    }
    
    fun hasSpace(index: Int): Boolean {
        return prefs.contains("space_$index")
    }
    
    fun deleteSpace(index: Int) {
        prefs.edit().remove("space_$index").apply()
    }
    
    fun getAllSpaces(): List<SpaceState?> {
        return (0 until MAX_SPACES).map { loadSpace(it) }
    }
}
