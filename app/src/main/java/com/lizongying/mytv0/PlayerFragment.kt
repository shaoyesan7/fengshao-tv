package com.lizongying.mytv0

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Player.DISCONTINUITY_REASON_AUTO_TRANSITION
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.lizongying.mytv0.data.SourceType
import com.lizongying.mytv0.databinding.PlayerBinding
import com.lizongying.mytv0.models.TVModel


class PlayerFragment : Fragment() {
    private var _binding: PlayerBinding? = null
    private val binding get() = _binding!!

    private var player: ExoPlayer? = null

    private var tvModel: TVModel? = null
    var videoLabel: String = ""
        private set
    private val aspectRatio = 16f / 9f

    private val handler = Handler(Looper.myLooper()!!)
    private val delayHideVolume = 2 * 1000L

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = PlayerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        updatePlayer()
        (activity as MainActivity).ready(TAG)
    }

    @OptIn(UnstableApi::class)
    fun updatePlayer(playCurrent: Boolean = true) {
        if (context == null) {
            Log.e(TAG, "context == null")
            return
        }

        val ctx = requireContext()

        val playerView = binding.playerView

        val renderersFactory = DefaultRenderersFactory(ctx)
        val playerMediaCodecSelector = PlayerMediaCodecSelector()
        renderersFactory.setMediaCodecSelector(playerMediaCodecSelector)
        renderersFactory.setExtensionRendererMode(
            if (SP.softDecode) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
        )

        if (player != null) {
            player?.release()
        }

        player = ExoPlayer.Builder(ctx)
            .setRenderersFactory(renderersFactory)
            .build()
        player?.repeatMode = REPEAT_MODE_ALL
        player?.playWhenReady = true
        player?.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoLabel = VideoQuality.label(videoSize.width, videoSize.height)
                (activity as? MainActivity)?.onVideoSize(videoLabel)
                val ratio = playerView.measuredWidth.div(playerView.measuredHeight)
                val layoutParams = playerView.layoutParams
                if (ratio < aspectRatio) {
                    layoutParams?.height =
                        (playerView.measuredWidth.div(aspectRatio)).toInt()
                    playerView.layoutParams = layoutParams
                } else if (ratio > aspectRatio) {
                    layoutParams?.width =
                        (playerView.measuredHeight.times(aspectRatio)).toInt()
                    playerView.layoutParams = layoutParams
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                super.onIsPlayingChanged(isPlaying)

                if (tvModel == null) {
                    Log.e(TAG, "tvModel == null")
                    return
                }

                val tv = tvModel!!

                if (isPlaying) {
                    tv.confirmSourceType()
                    tv.confirmVideoIndex()
                    tv.setErrInfo("")
                    tv.retryTimes = 0
                } else {
                    Log.i(TAG, "${tv.tv.title} 播放停止")
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    (activity as MainActivity).onPlayEnd()
                }
                super.onPositionDiscontinuity(oldPosition, newPosition, reason)
            }

            override fun onPlayerError(error: PlaybackException) {
                super.onPlayerError(error)

                if (tvModel == null) {
                    Log.e(TAG, "tvModel == null")
                    return
                }

                val tv = tvModel!!

                // 每线重试 2 次→自动切未试过的备用线→全线失败才显示
                // 错误页（错误页不锁按键/触摸，见 PlaybackError）。
                tv.triedLines.add(tv.videoIndexValue)
                val nextLine = PlaybackError.nextUntriedLine(
                    tv.videoIndexValue, tv.tv.uris.size, tv.triedLines
                )
                when (PlaybackError.decide(tv.isCatchup, tv.retryTimes, nextLine >= 0)) {
                    PlaybackError.Action.BACK_TO_LIVE -> {
                        tv.playLive()
                        tv.retryTimes = 0
                        tv.triedLines.clear()
                        "回看播放失败，已回到直播".showToast()
                        tv.setReady(true)
                    }
                    PlaybackError.Action.RETRY_SAME_LINE -> {
                        var last = true
                        if (tv.getSourceTypeDefault() == SourceType.UNKNOWN) {
                            last = tv.nextSourceType()
                        }
                        tv.setReady(true)
                        if (last) {
                            tv.retryTimes++
                        }
                        Log.i(
                            TAG,
                            "retry ${tv.videoIndex.value} ${tv.getSourceTypeCurrent()} ${tv.retryTimes}/${tv.retryMaxTimes}"
                        )
                    }
                    PlaybackError.Action.NEXT_LINE -> {
                        Log.i(TAG, "line ${tv.videoIndexValue} dead, auto switch to $nextLine")
                        if (tv.switchToLine(nextLine)) {
                            tv.setReady(true)
                        } else {
                            tv.setErrInfo(R.string.play_error.getString())
                        }
                    }
                    PlaybackError.Action.SHOW_ERROR -> {
                        tv.setErrInfo(R.string.play_error.getString())
                    }
                }
            }
        })

        playerView.player = player
        if (playCurrent) tvModel?.let {
            play(it)
        }
    }

    @OptIn(UnstableApi::class)
    fun play(tvModel: TVModel) {
        this.tvModel = tvModel
        videoLabel = ""
        player?.run {
          try {
            tvModel.getVideoUrl() ?: return

            var guard = 0
            while (guard++ < 20) {
                val last = tvModel.isLastVideo()
                val mediaItem = tvModel.getMediaItem()
                if (mediaItem == null) {
                    if (last) {
                        tvModel.setErrInfo(R.string.play_error.getString())
                        break
                    }
                    tvModel.nextVideo()
                    continue
                }
                val mediaSource = tvModel.getMediaSource()
                if (mediaSource != null) {
                    setMediaSource(mediaSource)
                } else {
                    setMediaItem(mediaItem)
                }
                prepare()
                // Must play explicitly: pausePlayback() (multi-view entry)
                // flips playWhenReady to false, so prepare() alone leaves a
                // frozen first frame with no sound on fullscreen exit.
                volume = 1f
                play()
                break
            }
          } catch (e: Exception) {
            Log.e(TAG, "play failed", e)
            tvModel.playLive()
            tvModel.setErrInfo(R.string.play_error.getString())
          }
        }
    }

    @OptIn(UnstableApi::class)
    class PlayerMediaCodecSelector : MediaCodecSelector {
        override fun getDecoderInfos(
            mimeType: String,
            requiresSecureDecoder: Boolean,
            requiresTunnelingDecoder: Boolean
        ): MutableList<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> {
            val infos = MediaCodecUtil.getDecoderInfos(
                mimeType,
                requiresSecureDecoder,
                requiresTunnelingDecoder
            )
            if (mimeType == MimeTypes.VIDEO_H265 && !requiresSecureDecoder && !requiresTunnelingDecoder) {
                if (infos.isNotEmpty()) {
                    val infosNew = infos.find { it.name == "c2.android.hevc.decoder" }
                        ?.let { mutableListOf(it) }
                    if (infosNew != null) {
                        return infosNew
                    }
                }
            }
            return infos
        }
    }

    fun pausePlayback() {
        runCatching { player?.pause() }
    }

    /**
     * Entering multi-view: fully release the main player, not just pause.
     * A paused player keeps its hardware decoder; on the N1 that starved
     * the second cell (black) and froze the first. tvModel is kept so
     * resumePlayback() can recreate and replay the same channel.
     */
    fun releaseForMultiView() {
        runCatching { _binding?.playerView?.player = null }
        runCatching { player?.stop() }
        runCatching { player?.clearMediaItems() }
        runCatching { player?.release() }
        player = null
    }

    /** Recreate the player after multi-view without auto-playing the old
     * channel (exit-to-fullscreen plays the picked channel right after). */
    fun ensurePlayer() {
        if (player == null) updatePlayer(playCurrent = false)
    }

    fun resumePlayback() {
        if (player == null) {
            // Released for multi-view: recreate; updatePlayer replays the
            // kept tvModel at the live edge.
            updatePlayer()
            return
        }
        val p = player ?: return
        val model = tvModel
        runCatching {
            when (MultiView.resumeAction(p.playbackState, model != null, model?.isCatchup == true)) {
                // Live: re-prepare the current channel to jump back to the
                // live edge instead of resuming a stale paused buffer.
                MultiView.ResumeAction.REPLAY_CURRENT -> play(model!!)
                // Catchup mid-program: keep position, just play again.
                MultiView.ResumeAction.PLAY_ONLY -> { p.volume = 1f; p.play() }
                MultiView.ResumeAction.PREPARE_AND_PLAY -> {
                    p.volume = 1f; p.prepare(); p.play()
                }
            }
        }
    }

    fun seekBy(deltaMs: Long): Boolean {
        val p = player ?: return false
        if (!p.isCurrentMediaItemSeekable) return false
        val target = (p.currentPosition + deltaMs).coerceIn(0, p.duration.coerceAtLeast(0))
        p.seekTo(target)
        return true
    }

    fun togglePause(): Boolean {
        val p = player ?: return false
        if (p.isPlaying) p.pause() else p.play()
        return true
    }

    fun showVolume(visibility: Int) {
        binding.icon.visibility = visibility
        binding.volume.visibility = visibility
        hideVolume()
    }

    fun setVolumeMax(volume: Int) {
        binding.volume.max = volume
    }

    fun setVolume(progress: Int, volume: Boolean = false) {
        val context = requireContext()
        binding.volume.progress = progress
        binding.icon.setImageDrawable(
            ContextCompat.getDrawable(
                context,
                if (volume) {
                    if (progress > 0) R.drawable.volume_up_24px else R.drawable.volume_off_24px
                } else {
                    R.drawable.light_mode_24px
                }
            )
        )
    }

    fun hideVolume() {
        handler.removeCallbacks(hideVolumeRunnable)
        handler.postDelayed(hideVolumeRunnable, delayHideVolume)
    }

    fun hideVolumeNow() {
        handler.removeCallbacks(hideVolumeRunnable)
        handler.postDelayed(hideVolumeRunnable, 0)
    }

    private val hideVolumeRunnable = Runnable {
        binding.icon.visibility = View.GONE
        binding.volume.visibility = View.GONE
    }

    override fun onResume() {
        super.onResume()
        if (player?.isPlaying == false) {
            player?.prepare()
            player?.play()
        }
    }

    override fun onPause() {
        super.onPause()
        if (player?.isPlaying == true) {
            player?.stop()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val TAG = "PlayerFragment"
    }
}