package com.vyro.phoenix

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import androidx.recyclerview.widget.RecyclerView

class DockAdapter(
    private val items: List<Pair<String, String>>, // icono a label
    private val onClick: (String) -> Unit
) : RecyclerView.Adapter<DockAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val btn: AppCompatButton = v.findViewById(R.id.btn)
        val label: TextView = v.findViewById(R.id.label)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.dock_item, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val (icon, label) = items[position]
        h.btn.text = icon
        h.label.text = label
        h.btn.setOnClickListener { onClick(label) }
    }

    override fun getItemCount(): Int = items.size
}
