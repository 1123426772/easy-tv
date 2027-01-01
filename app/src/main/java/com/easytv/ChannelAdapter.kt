package com.easytv

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class ChannelAdapter(
    private val items: List<Channel>,
    private val onClick: (Channel, Int) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    private var selectedIndex: Int = -1

    class VH(val textView: TextView) : RecyclerView.ViewHolder(textView)

    fun setSelectedIndex(index: Int) {
        if (selectedIndex == index) return
        val old = selectedIndex
        selectedIndex = index
        if (old in items.indices) notifyItemChanged(old)
        if (index in items.indices) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val context = parent.context

        val tv = TextView(context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(52)
            )
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(20), 0, context.dp(20), 0)
            isFocusable = true
            isClickable = true
            isSingleLine = true
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1A1A1A"))
        }

        return VH(tv)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val channel = items[position]
        val tv = holder.textView

        tv.text = channel.name

        val normalColor = if (position == selectedIndex) {
            Color.parseColor("#2E5A88")
        } else {
            Color.parseColor("#1A1A1A")
        }

        tv.setBackgroundColor(normalColor)

        tv.setOnClickListener {
            onClick(channel, position)
        }

        tv.setOnFocusChangeListener { view, hasFocus ->
            if (hasFocus) {
                view.setBackgroundColor(Color.parseColor("#3A6EA5"))
            } else {
                view.setBackgroundColor(
                    if (position == selectedIndex) Color.parseColor("#2E5A88")
                    else Color.parseColor("#1A1A1A")
                )
            }
        }

        tv.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.setBackgroundColor(Color.parseColor("#4B83C3"))
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    view.setBackgroundColor(
                        if (position == selectedIndex) Color.parseColor("#2E5A88")
                        else Color.parseColor("#1A1A1A")
                    )
                }
            }
            false
        }
    }

    override fun getItemCount(): Int = items.size
}

private fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()
