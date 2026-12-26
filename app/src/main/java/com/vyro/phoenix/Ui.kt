package com.vyro.phoenix

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

object Ui {

    fun cardBg(radius: Float, color: Int = 0xEE14142A.toInt()): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(color)
            setStroke(2, 0x55FFFFFF)
        }
    }

    private fun eyeWidth(ctx: Context, stereo: Boolean): Int =
        ctx.resources.displayMetrics.widthPixels / (if (stereo) 2 else 1)

    private fun style(v: View) {
        if (v is Button && v !is CheckBox) {
            v.background = cardBg(48f, 0xFF27407A.toInt())
            v.setTextColor(Color.WHITE)
            v.isAllCaps = false
            (v.layoutParams as? LinearLayout.LayoutParams)?.topMargin = 12
        } else if (v is ViewGroup) for (i in 0 until v.childCount) style(v.getChildAt(i))
    }

    /** Tarjeta con contenido que se desliza y botón Cerrar siempre visible. */
    private fun panel(ctx: Context, container: FrameLayout, stereo: Boolean, content: View) {
        container.removeAllViews()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(40f)
            setPadding(32, 24, 32, 16)
            isClickable = true
        }
        style(content)
        val scroll = ScrollView(ctx).apply { addView(content) }
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        card.addView(Button(ctx).apply {
            text = "Cerrar"
            setOnClickListener { container.visibility = View.GONE }
            style(this)
        })
        val lp = FrameLayout.LayoutParams(
            (eyeWidth(ctx, stereo) * 0.85f).toInt(), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER
        )
        lp.topMargin = 24; lp.bottomMargin = 24
        container.addView(card, lp)
        container.visibility = View.VISIBLE
    }

    fun showConfig(
        ctx: Context, container: FrameLayout, renderer: Renderer, prefs: android.content.SharedPreferences,
        onStereo: (Boolean) -> Unit, onObjects: (Boolean) -> Unit, onReset: () -> Unit, onRecenter: () -> Unit
    ) {
        val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        fun label(s: String, size: Float = 15f) = TextView(ctx).apply {
            text = s; textSize = size; setTextColor(Color.WHITE); setPadding(0, 12, 0, 4)
        }.also { card.addView(it) }

        fun slider(name: String, key: String, def: Float, min: Float, step: Float, count: Int, fmt: String, apply: (Float) -> Unit) {
            val current = prefs.getFloat(key, def)
            val title = label("$name: ${String.format(Locale.US, fmt, current)}")
            card.addView(SeekBar(ctx).apply {
                max = count
                progress = Math.round((current - min) / step).coerceIn(0, count)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = min + p * step
                        title.text = "$name: ${String.format(Locale.US, fmt, v)}"
                        apply(v)
                        prefs.edit().putFloat(key, v).apply()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }

        fun check(name: String, key: String, apply: (Boolean) -> Unit, def: Boolean = false) {
            card.addView(CheckBox(ctx).apply {
                text = name
                setTextColor(Color.WHITE)
                isChecked = prefs.getBoolean(key, def)
                setOnCheckedChangeListener { _, c ->
                    prefs.edit().putBoolean(key, c).apply()
                    apply(c)
                }
            })
        }

        fun button(name: String, action: () -> Unit) {
            card.addView(Button(ctx).apply { text = name; setOnClickListener { action() } })
        }

        label("Configuración", 24f)
        button("Recentrar vista", onRecenter)
        check("Modo visor VR (estéreo + distorsión)", "stereo", onStereo)
        slider("Altura de cámara (m)", "camH", 1.5f, 0.5f, 0.1f, 20, "%.1f") { renderer.setFloorY(-it) }
        slider("IPD (m)", "ipd", 0.064f, 0.04f, 0.001f, 30, "%.3f") { renderer.ipd = it }
        slider("Distorsión lente", "k1", 0.22f, 0f, 0.01f, 50, "%.2f") { renderer.distortionK1 = it }
        slider("Viñeta", "vig", 0.35f, 0f, 0.01f, 50, "%.2f") { renderer.vignette = it }
        check("Espejo horizontal de cámara", "flipX", { renderer.flipX = it })
        button("Girar imagen de cámara 90°") {
            val deg = (renderer.camExtraDeg + 90) % 360
            renderer.camExtraDeg = deg
            prefs.edit().putInt("camRot", deg).apply()
        }
        check("Giroscopio por cámara", "camGyro", { renderer.forceFlow = it; renderer.recenter() }, true)
        slider("Sensibilidad giro cámara", "gyroGain", 1f, 0.5f, 0.05f, 20, "%.2f") { renderer.camGain = it }
        check("Juego: detectar objetos reales (experimental)", "objects", onObjects)
        button("Reiniciar escaneo", onReset)

        panel(ctx, container, renderer.stereoMode, card)
    }

    fun showApps(ctx: Context, container: FrameLayout, stereo: Boolean, onLaunch: (String) -> Unit) {
        container.removeAllViews()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(40f)
            setPadding(48, 40, 48, 40)
        }
        card.addView(TextView(ctx).apply {
            text = "Apps (ventana flotante)"; textSize = 22f; setTextColor(Color.WHITE); setPadding(0,0,0,16)
        })

        val pm = ctx.packageManager
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
            .map { Triple(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        val rv = RecyclerView(ctx).apply {
            layoutManager = GridLayoutManager(ctx, if (stereo) 3 else 4)
            adapter = AppsAdapter(list) { pkg ->
                container.visibility = View.GONE
                onLaunch(pkg)
            }
        }
        card.addView(rv, LinearLayout.LayoutParams(
            (eyeWidth(ctx, stereo) * 0.75f).toInt(),
            (ctx.resources.displayMetrics.heightPixels * 0.55f).toInt()
        ))

        card.addView(Button(ctx).apply {
            text = "Cerrar"
            setOnClickListener { container.visibility = View.GONE }
        })

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        container.addView(card, lp)
        container.visibility = View.VISIBLE
    }

    class AppsAdapter(
        private val items: List<Triple<String, String, android.graphics.drawable.Drawable>>,
        private val onClick: (String) -> Unit
    ) : RecyclerView.Adapter<AppsAdapter.VH>() {
        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: android.widget.ImageView = v.findViewById(android.R.id.icon)
            val label: TextView = v.findViewById(android.R.id.text1)
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ll = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(16, 16, 16, 16)
            }
            val iv = android.widget.ImageView(parent.context).apply {
                id = android.R.id.icon
                layoutParams = LinearLayout.LayoutParams(100, 100)
            }
            val tv = TextView(parent.context).apply {
                id = android.R.id.text1
                setTextColor(Color.WHITE)
                textSize = 11f
                gravity = Gravity.CENTER
                maxLines = 1
            }
            ll.addView(iv); ll.addView(tv)
            return VH(ll)
        }
        override fun onBindViewHolder(h: VH, position: Int) {
            val (label, pkg, icon) = items[position]
            h.icon.setImageDrawable(icon)
            h.label.text = label
            h.itemView.setOnClickListener { onClick(pkg) }
        }
        override fun getItemCount(): Int = items.size
    }

    fun showClock(ctx: Context, container: FrameLayout, stereo: Boolean) {
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        fun clock(format: String, size: Float) = android.widget.TextClock(ctx).apply {
            format24Hour = format
            format12Hour = format
            textSize = size
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }.also { content.addView(it) }
        clock("HH:mm:ss", if (stereo) 40f else 64f)
        clock("EEEE d 'de' MMMM", 18f)
        panel(ctx, container, stereo, content)
    }

    fun showWhiteboard(ctx: Context, container: FrameLayout, stereo: Boolean) {
        container.removeAllViews()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(30f)
            setPadding(20, 20, 20, 20)
            isClickable = true
        }
        val wb = WhiteboardView(ctx)
        val tools = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        fun tool(name: String, color: Int, action: () -> Unit) {
            tools.addView(Button(ctx).apply {
                text = name
                setTextColor(color)
                minWidth = 0; minimumWidth = 0
                setBackgroundColor(0xFF2A2A44.toInt())
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        for (c in listOf(Color.WHITE, Color.RED, Color.GREEN, Color.CYAN, Color.YELLOW)) tool("●", c) { wb.setColor(c) }
        tool("Goma", Color.WHITE) { wb.eraser() }
        tool("Borrar", Color.WHITE) { wb.clear() }
        tool("Cerrar", Color.WHITE) { container.visibility = View.GONE }
        root.addView(tools)
        root.addView(wb, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val lp = FrameLayout.LayoutParams(
            (eyeWidth(ctx, stereo) * 0.9f).toInt(), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER
        )
        lp.topMargin = 40; lp.bottomMargin = 40
        container.addView(root, lp)
        container.visibility = View.VISIBLE
    }
}
