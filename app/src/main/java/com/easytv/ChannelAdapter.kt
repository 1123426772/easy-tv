package com.easytv

import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class ChannelAdapter(
    private val items: List<Channel>,
    private val onClick: (Channel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    class VH(val textView: TextView) : RecyclerView.ViewHolder(textView)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val tv = TextView(parent.context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(56)
            )
            textSize = 18f
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(24), 0, dp(24), 0)
            isFocusable = true
            setBackgroundColor(0xFF1A1A1A.toInt())
            setTextColor(0xFFFFFFFF.toInt())
        }
        return VH(tv)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val channel = items[position]
        holder.textView.text = channel.name
        holder.textView.setOnClickListener { onClick(channel) }
    }

    override fun getItemCount() = items.size

    private fun ViewGroup.dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}