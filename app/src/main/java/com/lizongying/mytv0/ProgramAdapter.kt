package com.lizongying.mytv0

import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lizongying.mytv0.data.EPG
import com.lizongying.mytv0.databinding.ProgramItemBinding


class ProgramAdapter(
    private val context: Context,
    private val recyclerView: RecyclerView,
    private var epgList: List<EPG>,
    private var index: Int,
    private var hasCatchup: Boolean = false,
) :
    RecyclerView.Adapter<ProgramAdapter.ViewHolder>() {

    private var listener: ItemListener? = null
    private var focused: View? = null
    val application = context.applicationContext as MyTVApplication

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val inflater = LayoutInflater.from(context)
        val binding = ProgramItemBinding.inflate(inflater, parent, false)

        val textSize = application.px2PxFont(binding.title.textSize)
        binding.title.textSize = textSize
        binding.description.textSize = textSize

        binding.root.isFocusable = true
        binding.root.isFocusableInTouchMode = true
        return ViewHolder(context, binding)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, position: Int) {
        val epg = epgList[position]
        val view = viewHolder.itemView

        view.onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
            listener?.onItemFocusChange(epg, hasFocus)
            val isCurrent = position == index
            if (hasFocus) {
                viewHolder.focus(true, isCurrent)
                focused = view
            } else {
                viewHolder.focus(false, isCurrent)
            }
        }

        view.setOnKeyListener { _, keyCode, event: KeyEvent? ->
            if (event?.action == KeyEvent.ACTION_UP) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    return@setOnKeyListener true
                }
            }
            if (event?.action == KeyEvent.ACTION_DOWN) {
                // If it is already the first item and you continue to move up...
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && position == 0) {
                    val p = getItemCount() - 1

                    (recyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(
                        p,
                        0
                    )

                    recyclerView.postDelayed({
                        val v = recyclerView.findViewHolderForAdapterPosition(p)
                        v?.itemView?.isSelected = true
                        v?.itemView?.requestFocus()
                    }, 0)
                }


                // If it is the last item and you continue to move down...
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && position == getItemCount() - 1) {
                    val p = 0

                    (recyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(
                        p,
                        0
                    )

                    recyclerView.postDelayed({
                        val v = recyclerView.findViewHolderForAdapterPosition(p)
                        v?.itemView?.isSelected = true
                        v?.itemView?.requestFocus()
                    }, 0)
                }

                return@setOnKeyListener listener?.onKey(keyCode) == true
            }
            false
        }

        view.setOnClickListener { listener?.onItemClick(epg) }
        viewHolder.bindTitle(epg, hasCatchup)
    }

    override fun getItemCount() = epgList.size

    class ViewHolder(private val context: Context, private val binding: ProgramItemBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bindTitle(epg: EPG, hasCatchup: Boolean = false) {
            val now = Utils.getDateTimestamp()
            val state = ProgramGuide.state(epg, now)
            val mark = when {
                state == ProgramGuide.State.NOW -> "  ▶ 正在直播"
                state == ProgramGuide.State.PAST && hasCatchup -> "  ↺ 回放"
                else -> ""
            }
            binding.title.text = "${Utils.getDateFormat("HH:mm", epg.beginTime)}-${
                Utils.getDateFormat(
                    "HH:mm",
                    epg.endTime
                )
            }"
            binding.description.text = epg.title + mark
            val color = when (state) {
                ProgramGuide.State.NOW -> R.color.white
                ProgramGuide.State.PAST -> R.color.title_blur
                ProgramGuide.State.FUTURE -> R.color.description_blur
            }
            val c = ContextCompat.getColor(context, color)
            binding.title.setTextColor(c)
            binding.description.setTextColor(c)
            binding.description.alpha = if (state == ProgramGuide.State.FUTURE) 0.6f else 1f
        }

        fun focus(hasFocus: Boolean, isCurrent: Boolean) {
            if (hasFocus) {
                val color = ContextCompat.getColor(context, R.color.focus)
                binding.title.setTextColor(color)
                binding.description.setTextColor(color)
            } else {
                if (isCurrent) {
                    val color = ContextCompat.getColor(context, R.color.white)
                    binding.title.setTextColor(color)
                    binding.description.setTextColor(color)
                } else {
                    val color = ContextCompat.getColor(context, R.color.description_blur)
                    binding.title.setTextColor(color)
                    binding.description.setTextColor(color)
                }
            }
        }
    }

    fun scrollToPositionAndSelect(position: Int) {
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager
        layoutManager?.let {
            recyclerView.postDelayed({
                it.scrollToPositionWithOffset(position, 0)

                val viewHolder = recyclerView.findViewHolderForAdapterPosition(position)
                viewHolder?.itemView?.apply {
                    isSelected = true
                    requestFocus()
                }
            }, 0)
        }
    }

    interface ItemListener {
        fun onItemFocusChange(epg: EPG, hasFocus: Boolean)
        fun onItemClick(epg: EPG)
        fun onKey(keyCode: Int): Boolean
    }

    fun setItemListener(listener: ItemListener) {
        this.listener = listener
    }

    companion object {
        private const val TAG = "ProgramAdapter"
    }
}

