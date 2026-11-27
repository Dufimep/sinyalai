package com.sinyalai.app

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class MessageAdapter : RecyclerView.Adapter<MessageAdapter.VH>() {

    data class Message(val text: String, val user: Boolean, val pending: Boolean = false)

    private val items = ArrayList<Message>()

    fun add(text: String, user: Boolean, pending: Boolean = false): Int {
        items.add(Message(text, user, pending))
        notifyItemInserted(items.size - 1)
        return items.size - 1
    }

    fun update(index: Int, text: String) {
        if (index !in items.indices) return
        items[index] = items[index].copy(text = text, pending = false)
        notifyItemChanged(index)
    }

    fun last(): Message? = items.lastOrNull()

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_message, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        private val bubble: TextView = view.findViewById(R.id.bubble)

        fun bind(message: Message) {
            bubble.text = message.text
            bubble.setBackgroundResource(
                if (message.user) R.drawable.bg_bubble_user else R.drawable.bg_bubble_ai
            )
            bubble.setTextColor(
                itemView.context.getColor(
                    if (message.pending) R.color.muted else R.color.text
                )
            )
            val params = bubble.layoutParams as FrameLayout.LayoutParams
            params.gravity = if (message.user) Gravity.END else Gravity.START
            bubble.layoutParams = params
        }
    }
}
