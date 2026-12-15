package com.lizongying.mytv0

import android.os.Bundle
import android.os.Handler
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import com.lizongying.mytv0.models.TVModel
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lizongying.mytv0.data.EPG
import com.lizongying.mytv0.databinding.ProgramBinding

class ProgramFragment : Fragment(), ProgramAdapter.ItemListener {
    private var _binding: ProgramBinding? = null
    private val binding get() = _binding!!

    private val handler = Handler()
    private val delay: Long = UiTimeouts.PROGRAM_HIDE_MS

    private lateinit var programAdapter: ProgramAdapter

    private lateinit var viewModel: MainViewModel

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = ProgramBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val context = requireActivity()
        viewModel = ViewModelProvider(context)[MainViewModel::class.java]

        binding.program.setOnClickListener {
            hideSelf()
        }
        // Touch browsing must reset the auto-hide timer; previously only
        // remote focus changes did, so scrolling on the phone made the
        // guide vanish after 5s mid-selection.
        binding.list.setOnTouchListener { _, _ ->
            resetHideTimer()
            false
        }
        binding.list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                resetHideTimer()
            }
        })
        binding.dates.setOnTouchListener { _, _ ->
            resetHideTimer()
            false
        }

        onVisible()
    }

    private fun hideSelf() {
        requireActivity().supportFragmentManager.beginTransaction()
            .hide(this)
            .commitAllowingStateLoss()
    }

    private val hideRunnable = Runnable {
        hideSelf()
    }

    private fun resetHideTimer() {
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, delay)
    }

    // The model whose guide is on screen. EPG arrives asynchronously
    // (cache first, network refresh after); without observing it the
    // guide kept whatever snapshot it opened with -- another
    // channel's programmes after a refresh/channel change -- until
    // the user re-selected the channel and reopened it.
    private var boundModel: TVModel? = null
    private val epgObserver = Observer<List<EPG>> {
        if (isVisible) bind()
    }

    fun onVisible() {
        val model = viewModel.groupModel.getPlaying()
        if (model !== boundModel) {
            boundModel?.epg?.removeObserver(epgObserver)
            boundModel = model
            boundModel?.epg?.observeForever(epgObserver)
        }
        bind()
    }

    private fun bind() {
        val context = requireActivity()

        // Always the playing channel's guide, never menu focus.
        (viewModel.groupModel.getPlaying() ?: boundModel)?.let {
            val now = Utils.getDateTimestamp()
            val programs = ProgramGuide.dedupe(it.epgValue)
            val index = ProgramGuide.currentIndex(programs, now)
            programAdapter = ProgramAdapter(
                context,
                binding.list,
                programs,
                index,
                it.hasCatchup,
            )
            binding.list.adapter = programAdapter
            binding.list.layoutManager = LinearLayoutManager(context)
            programAdapter.setItemListener(this)

            // 右侧日期列：点/聚焦日期跳到该日首条节目
            val buckets = ProgramGuide.days(programs)
            val todayIdx = ProgramGuide.todayBucketIndex(buckets, now)
            lateinit var dateAdapter: ProgramDateAdapter
            dateAdapter = ProgramDateAdapter(context, buckets, todayIdx) { bucket, pos ->
                resetHideTimer()
                dateAdapter.select(pos)
                (binding.list.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(bucket.firstIndex, 0)
            }
            binding.dates.adapter = dateAdapter
            binding.dates.layoutManager = LinearLayoutManager(context)
            if (todayIdx > -1) {
                binding.dates.post {
                    (binding.dates.layoutManager as? LinearLayoutManager)
                        ?.scrollToPositionWithOffset(todayIdx, 0)
                }
            }

            if (index > -1) {
                programAdapter.scrollToPositionAndSelect(index)
            }

            resetHideTimer()
        }
    }

    fun onHidden() {
        handler.removeCallbacks(hideRunnable)
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) {
            onVisible()
        } else {
            onHidden()
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(hideRunnable)
    }

    override fun onDestroyView() {
        boundModel?.epg?.removeObserver(epgObserver)
        boundModel = null
        super.onDestroyView()
        _binding = null
    }

    override fun onItemFocusChange(epg: EPG, hasFocus: Boolean) {
        resetHideTimer()
    }

    override fun onItemClick(epg: EPG) {
        val tvModel = viewModel.groupModel.getPlaying() ?: boundModel ?: return
        if (epg.beginTime > Utils.getDateTimestamp()) {
            return
        }
        if (!tvModel.hasCatchup) {
            "该频道不支持回看（源里无回看模板）".showToast()
            return
        }
        handler.removeCallbacks(hideRunnable)
        try {
            val error = tvModel.playCatchup(epg)
            if (error == null) {
                hideSelf()
            } else {
                error.showToast()
                resetHideTimer()
            }
        } catch (_: Exception) {
            "回看播放失败".showToast()
            resetHideTimer()
        }
    }

    override fun onKey(keyCode: Int): Boolean {
        return false
    }

    companion object {
        private const val TAG = "ProgramFragment"
    }
}