package ru.minimaltv.launcher

import android.graphics.drawable.Drawable
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView

data class DockItem(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val isAddButton: Boolean = false
)

class AppDockAdapter(
    private var items: List<DockItem>,
    private val onClick: (DockItem) -> Unit,
    private val onFocus: (DockItem) -> Unit,
    private val onWrapToPosition: (Int) -> Unit,
    private val onPressDown: () -> Unit
) : RecyclerView.Adapter<AppDockAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.ivAppIcon)
    }

    fun submit(newItems: List<DockItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        if (item.isAddButton) {
            holder.icon.setImageResource(R.drawable.ic_add)
        } else {
            holder.icon.setImageDrawable(item.icon)
        }

        holder.itemView.setOnClickListener { onClick(item) }
        holder.itemView.setOnFocusChangeListener { v, hasFocus ->
            v.animate()
                .scaleX(if (hasFocus) 1.14f else 1f)
                .scaleY(if (hasFocus) 1.14f else 1f)
                .translationY(if (hasFocus) -6f else 0f)
                .setDuration(160)
                .start()
            if (hasFocus) onFocus(item)
        }

        holder.itemView.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                val pos = holder.bindingAdapterPosition
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    onPressDown()
                    return@setOnKeyListener true
                }
                if (items.size > 1) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && pos == items.size - 1) {
                        onWrapToPosition(0)
                        return@setOnKeyListener true
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && pos == 0) {
                        onWrapToPosition(items.size - 1)
                        return@setOnKeyListener true
                    }
                }
            }
            false
        }
    }
}
