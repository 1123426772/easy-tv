package com.easytv

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class ChannelAdapter(
    private val items: List<Channel>,
    private val onClick: (Channel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    class VH(val textView: TextView) : RecyclerView.ViewHolder(textView)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val context = parent.context

        val tv = TextView(context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(56)
            )
            textSize = 18f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(24), 0, context.dp(24), 0)
            isFocusable = true
            isSingleLine = true
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1A1A1A"))

            setOnFocusChangeListener { view, hasFocus ->
                view.setBackgroundColor(
                    if (hasFocus) Color.parseColor("#3A6EA5")
                    else Color.parseColor("#1A1A1A")
                )
            }
        }

        return VH(tv)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val channel = items[position]
        holder.textView.text = channel.name
        holder.textView.setOnClickListener { onClick(channel) }
    }

    override fun getItemCount(): Int = items.size
}

private fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()
