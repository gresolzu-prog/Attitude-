package com.attitude2006.obd

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.attitude2006.obd.databinding.ItemPidBinding

class PidAdapter : RecyclerView.Adapter<PidAdapter.PidViewHolder>() {

    private var items: List<PidReading> = emptyList()

    fun submitList(newItems: List<PidReading>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PidViewHolder {
        val binding = ItemPidBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PidViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PidViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    class PidViewHolder(private val binding: ItemPidBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: PidReading) {
            binding.tvPidName.text = item.name
            val metaText = if (item.warning != null) {
                "PID ${item.code} • ${item.warning}"
            } else {
                "PID ${item.code}"
            }
            binding.tvPidMeta.text = metaText
            binding.tvPidValue.text = item.valueText

            when {
                item.warning != null -> binding.tvPidValue.setTextColor(Color.parseColor("#C62828"))
                item.noResponse -> binding.tvPidValue.setTextColor(Color.parseColor("#757575"))
                else -> binding.tvPidValue.setTextColor(Color.parseColor("#1B5E20"))
            }
        }
    }
}
