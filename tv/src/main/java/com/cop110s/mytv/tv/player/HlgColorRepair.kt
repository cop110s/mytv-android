package com.cop110s.mytv.tv.player

import android.content.Context
import android.os.Handler
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.cop110s.mytv.tv.ui.utils.Configs

/**
 * Some IPTV transcoders turn a 4K HLG broadcast into an 8-bit HEVC stream while dropping the HLG
 * transfer declaration. Android then treats the stream as SDR BT.709. The decoder still receives
 * the original HLG-shaped samples, so declaring the missing transfer as HLG restores the correct
 * display path without touching pixels or adding a GPU pass.
 */
@OptIn(UnstableApi::class)
internal object HlgColorRepair {
    private const val TAG = "HlgColorRepair"

    fun repairIfNeeded(format: Format): Format {
        if (!Configs.videoPlayerHlgRepair) return format
        if (format.sampleMimeType != MimeTypes.VIDEO_H265) return format
        if (format.width < 3840 || format.height < 2160) return format

        val colorInfo = format.colorInfo
        val transfer = colorInfo?.colorTransfer ?: Format.NO_VALUE
        if (transfer != Format.NO_VALUE) return format

        // Carrier IPTV 8-bit feeds keep BT.2020 primaries/matrix and only omit the transfer.
        // Requiring BT.2020 primaries avoids touching ordinary BT.709 SDR channels. The user can
        // turn this off in settings for a genuine BT.2020 SDR stream.
        val primaries = colorInfo?.colorSpace ?: Format.NO_VALUE
        if (primaries != C.COLOR_SPACE_BT2020) return format

        val repairedColor = (colorInfo?.buildUpon() ?: ColorInfo.Builder())
            .setColorSpace(C.COLOR_SPACE_BT2020)
            .setColorTransfer(C.COLOR_TRANSFER_HLG)
            .setColorRange(C.COLOR_RANGE_LIMITED)
            .setLumaBitdepth(
                colorInfo?.lumaBitdepth?.takeIf { it != Format.NO_VALUE } ?: 8
            )
            .setChromaBitdepth(
                colorInfo?.chromaBitdepth?.takeIf { it != Format.NO_VALUE } ?: 8
            )
            .build()

        Log.i(
            TAG,
            "declare HLG for untagged 4K HEVC: ${format.width}x${format.height}, " +
                "transfer=${colorInfo?.colorTransfer ?: Format.NO_VALUE}, " +
                "primaries=$primaries",
        )
        return format.buildUpon().setColorInfo(repairedColor).build()
    }
}

@OptIn(UnstableApi::class)
internal class RepairMediaCodecVideoRenderer(
    builder: MediaCodecVideoRenderer.Builder,
) : MediaCodecVideoRenderer(builder) {
    override fun codecNeedsSetOutputSurfaceWorkaround(name: String): Boolean {
        // NVT/Amlogic decoders do not reliably support changing the output Surface while playing.
        // Rebuild the decoder on a Surface change instead of calling MediaCodec.setOutputSurface.
        return name.startsWith("OMX.NVT.", ignoreCase = true) ||
            name.startsWith("c2.nvt.", ignoreCase = true) ||
            name.startsWith("OMX.amlogic.", ignoreCase = true) ||
            name.startsWith("c2.amlogic.", ignoreCase = true) ||
            super.codecNeedsSetOutputSurfaceWorkaround(name)
    }

    override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
        val original = formatHolder.format
        if (original != null) {
            val repaired = HlgColorRepair.repairIfNeeded(original)
            if (repaired !== original) formatHolder.format = repaired
        }
        return super.onInputFormatChanged(formatHolder)
    }

    override fun shouldSkipBuffersWithIdenticalReleaseTime(): Boolean {
        // The old MediaCodecVideoRenderer.skipMultipleFramesOnSameVsync static flag was removed;
        // this hook is the equivalent per-renderer control. It keeps the existing settings switch
        // functional (true drops frames that would be released on the same vsync).
        return Configs.videoPlayerSkipMultipleFramesOnSameVSync
    }
}

@OptIn(UnstableApi::class)
internal class RepairRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        // Let Media3 add its normal MediaCodec renderer plus any enabled extension renderers
        // (the bundled FFmpeg extension is loaded here), then replace only the platform decoder.
        super.buildVideoRenderers(
            context,
            extensionRendererMode,
            mediaCodecSelector,
            enableDecoderFallback,
            eventHandler,
            eventListener,
            allowedVideoJoiningTimeMs,
            out,
        )

        val index = out.indexOfFirst { it is MediaCodecVideoRenderer }
        if (index < 0) return

        val builder = MediaCodecVideoRenderer.Builder(context)
            .setCodecAdapterFactory(getCodecAdapterFactory())
            .setMediaCodecSelector(mediaCodecSelector)
            .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
            .setEnableDecoderFallback(enableDecoderFallback)
            .setEventHandler(eventHandler)
            .setEventListener(eventListener)
            .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)

        out[index] = RepairMediaCodecVideoRenderer(builder)
    }
}
