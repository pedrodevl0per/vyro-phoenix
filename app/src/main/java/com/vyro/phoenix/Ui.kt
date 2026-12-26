package com.vyro.phoenix

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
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

    fun showConfig(ctx: Context, container: FrameLayout, renderer: Renderer, prefs: android.content.SharedPreferences) {
        container.removeAllViews()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(40f)
            setPadding(60, 48, 60, 48)
        }

        fun addTitle(s: String) {
            card.addView(TextView(ctx).apply {
                text = s; textSize = 26f; setTextColor(Color.WHITE); setPadding(0, 0, 0, 30)
            })
        }

        fun addLabel(s: String) {
            card.addView(TextView(ctx).apply {
                text = s; textSize = 16f; setTextColor(0xFFCCCCCC.toInt()); setPadding(0, 16, 0, 6)
            })
        }

        addTitle("Configuración")

        addLabel("Altura de cámara: ${String.format(Locale.US, "%.1f", prefs.getFloat("camH", 1.5f))} m")
        card.addView(SeekBar(ctx).apply {
            max = 20
            progress = ((prefs.getFloat("camH", 1.5f) - 0.5f) * 10f).toInt().coerceIn(0, 20)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val h = 0.5f + p / 10f
                    renderer.setFloorY(-h)
                    prefs.edit().putFloat("camH", h).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        addLabel("IPD: ${String.format(Locale.US, "%.3f", prefs.getFloat("ipd", 0.064f))} m")
        card.addView(SeekBar(ctx).apply {
            max = 30
            progress = ((prefs.getFloat("ipd", 0.064f) - 0.04f) * 1000f).toInt().coerceIn(0, 30)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = 0.04f + p / 1000f
                    renderer.ipd = v
                    prefs.edit().putFloat("ipd", v).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        addLabel("Distorsión lente: ${String.format(Locale.US, "%.2f", prefs.getFloat("k1", 0.22f))}")
        card.addView(SeekBar(ctx).apply {
            max = 50
            progress = (prefs.getFloat("k1", 0.22f) * 100f).toInt().coerceIn(0, 50)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p / 100f
                    renderer.distortionK1 = v
                    prefs.edit().putFloat("k1", v).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        addLabel("Viñeta: ${String.format(Locale.US, "%.2f", prefs.getFloat("vig", 0.35f))}")
        card.addView(SeekBar(ctx).apply {
            max = 50
            progress = (prefs.getFloat("vig", 0.35f) * 100f).toInt().coerceIn(0, 50)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p / 100f
                    renderer.vignette = v
                    prefs.edit().putFloat("vig", v).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        card.addView(CheckBox(ctx).apply {
            text = "Modo visor VR (estéreo + distorsión)"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("stereo", false)
            setOnCheckedChangeListener { _, c ->
                renderer.setStereo(c)
                prefs.edit().putBoolean("stereo", c).apply()
            }
        })

        card.addView(CheckBox(ctx).apply {
            text = "Espejo horizontal de cámara"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("flipX", true)
            setOnCheckedChangeListener { _, c ->
                renderer.flipX = c
                prefs.edit().putBoolean("flipX", c).apply()
            }
        })

        card.addView(CheckBox(ctx).apply {
            text = "Forzar flujo óptico (sin giroscopio)"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("forceFlow", false)
            setOnCheckedChangeListener { _, c ->
                renderer.forceFlow = c
                prefs.edit().putBoolean("forceFlow", c).apply()
            }
        })

        card.addView(Button(ctx).apply {
            text = "Reiniciar escaneo"
            setOnClickListener { renderer.resetScan() }
        })

        card.addView(Button(ctx).apply {
            text = "Cerrar"
            setOnClickListener { container.visibility = View.GONE }
        })

        val lp = FrameLayout.LayoutParams(
            (ctx.resources.displayMetrics.widthPixels * 0.65f).toInt(),
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        container.addView(card, lp)
        container.visibility = View.VISIBLE
    }

    fun showApps(ctx: Context, container: FrameLayout, onLaunch: (String) -> Unit) {
        container.removeAllViews()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(40f)
            setPadding(48, 40, 48, 40)
        }
        card.addView(TextView(ctx).apply {
            text = "Apps (flotante con Shizuku)"; textSize = 24f; setTextColor(Color.WHITE); setPadding(0,0,0,20)
        })

        val pm = ctx.packageManager
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
            .map { Triple(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        val rv = RecyclerView(ctx).apply {
            layoutManager = GridLayoutManager(ctx, 4)
            adapter = AppsAdapter(list) { pkg ->
                container.visibility = View.GONE
                onLaunch(pkg)
            }
        }
        card.addView(rv, LinearLayout.LayoutParams(
            (ctx.resources.displayMetrics.widthPixels * 0.6f).toInt(),
            (ctx.resources.displayMetrics.heightPixels * 0.6f).toInt()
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
                layoutParams = LinearLayout.LayoutParams(120, 120)
            }
            val tv = TextView(parent.context).apply {
                id = android.R.id.text1
                setTextColor(Color.WHITE)
                textSize = 12f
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

    fun showClock(ctx: Context, container: FrameLayout) {
        container.removeAllViews()
        val tv = TextView(ctx).apply {
            textSize = 64f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = cardBg(40f)
            setPadding(60, 40, 60, 40)
        }
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val r = object : Runnable {
            override fun run() { tv.text = fmt.format(Date()); h.postDelayed(this, 1000) }
        }
        h.post(r)
        tv.setOnClickListener { container.visibility = View.GONE }
        container.addView(tv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        container.visibility = View.VISIBLE
    }

    fun showWhiteboard(ctx: Context, container: FrameLayout) {
        container.removeAllViews()
        val wb = WhiteboardView(ctx)
        container.addView(wb, FrameLayout.LayoutParams(
            (ctx.resources.displayMetrics.widthPixels * 0.8f).toInt(),
            (ctx.resources.displayMetrics.heightPixels * 0.7f).toInt(),
            Gravity.CENTER
        ))
        container.setOnClickListener { container.visibility = View.GONE }
        container.visibility = View.VISIBLE
    }
}

class WhiteboardView(context: Context) : View(context) {

    private val bmp = Bitmap.createBitmap(800, 500, Bitmap.Config.ARGB_8888)
    private val cv = Canvas(bmp)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; strokeWidth = 6f; style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private var lastX = 0f; private var lastY = 0f

    init {
        cv.drawColor(Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawBitmap(bmp, null, RectF(0f,0f,width.toFloat(),height.toFloat()), null)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y }
            MotionEvent.ACTION_MOVE -> {
                val sx = event.x * bmp.width / width
                val sy = event.y * bmp.height / height
                cv.drawLine(lastX * bmp.width / width, lastY * bmp.height / height, sx, sy, paint)
                lastX = event.x; lastY = event.y
                invalidate()
            }
        }
        return true
    }
}
