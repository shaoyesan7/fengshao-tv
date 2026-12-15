package com.lizongying.mytv0

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.lizongying.mytv0.databinding.ProgramDateItemBinding

/** 节目单右侧日期列（周几+月-日），点选跳到该日节目。 */
class ProgramDateAdapter(
    private val context: Context,
    private val buckets: List<ProgramGuide.DayBucket>,
    private var selected: Int,
    private val onPick: (ProgramGuide.DayBucket, Int) -> Unit,
) : RecyclerView.Adapter<ProgramDateAdapter.ViewHolder>() {

    class ViewHolder(val binding: ProgramDateItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ProgramDateItemBinding.inflate(
            LayoutInflater.from(context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val bucket = buckets[position]
        holder.binding.week.text = bucket.label
        holder.binding.date.text = bucket.dateLabel
        paint(holder, position == selected, holder.itemView.hasFocus())
        holder.itemView.setOnFocusChangeListener { _, hasFocus ->
            paint(holder, position == selected, hasFocus)
            if (hasFocus) onPick(bucket, position)
        }
        holder.itemView.setOnClickListener { onPick(bucket, position) }
    }

    private fun paint(holder: ViewHolder, isSelected: Boolean, hasFocus: Boolean) {
        val color = when {
            hasFocus -> R.color.focus
            isSelected -> R.color.white
            else -> R.color.description_blur
        }
        val c = ContextCompat.getColor(context, color)
        holder.binding.week.setTextColor(c)
        holder.binding.date.setTextColor(c)
        holder.binding.root.setBackgroundResource(
            if (isSelected) R.color.track_checked else R.color.blur
        )
    }

    fun select(position: Int) {
        if (position == selected) return
        val old = selected
        selected = position
        if (old in buckets.indices) notifyItemChanged(old)
        if (position in buckets.indices) notifyItemChanged(position)
    }

    override fun getItemCount() = buckets.size
}
