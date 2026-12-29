package ru.minimaltv.launcher

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class AllAppsAdapter(
    private var items: List<DockItem>,
    private val spanCount: Int,
    private val onClick: (DockItem) -> Unit,
    private val onBackToHome: () -> Unit
) : RecyclerView.Adapter<AllAppsAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.ivAllAppIcon)
        val label: TextView = view.findViewById(R.id.tvAllAppLabel)
    }

    fun submit(newItems: List<DockItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_all_app, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.icon.setImageDrawable(item.icon)
        holder.label.text = item.label

        holder.itemView.setOnClickListener { onClick(item) }
        holder.itemView.setOnFocusChangeListener { v, hasFocus ->
            v.animate()
                .scaleX(if (hasFocus) 1.07f else 1f)
                .scaleY(if (hasFocus) 1.07f else 1f)
                .setDuration(150)
                .start()
        }

        // Если нажали "Вверх" в самом верхнем ряду плиток — переворачиваем куб обратно на главную
        holder.itemView.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                val pos = holder.bindingAdapterPosition
                if (pos in 0 until spanCount) {
                    onBackToHome()
                    return@setOnKeyListener true
                }
            }
            false
        }
    }
}
