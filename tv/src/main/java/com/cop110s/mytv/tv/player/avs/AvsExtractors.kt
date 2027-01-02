package com.cop110s.mytv.tv.player.avs

import android.net.Uri
import android.util.SparseArray
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.BundledHlsMediaChunkExtractor
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.PesReader
import androidx.media3.extractor.ts.TsExtractor
import androidx.media3.extractor.ts.TsPayloadReader
import java.io.EOFException
import java.io.IOException

internal const val TS_STREAM_TYPE_AVS2 = 0xD2
internal const val TS_STREAM_TYPE_AVS3 = 0xD4
internal const val MIME_AVS2 = "video/avs2"
internal const val MIME_AVS3 = "video/avs3"

/**
 * Extends Media3's MPEG-TS payload reader factory with the two Chinese AVS stream types.
 * All other stream types still go through Media3's default readers.
 */
@OptIn(UnstableApi::class)
internal class AvsTsPayloadReaderFactory(
    flags: Int = 0,
    closedCaptionFormats: List<Format> = emptyList(),
) : TsPayloadReader.Factory {
    private val delegate = DefaultTsPayloadReaderFactory(flags, closedCaptionFormats)

    override fun createInitialPayloadReaders(): SparseArray<TsPayloadReader> =
        delegate.createInitialPayloadReaders()

    override fun createPayloadReader(
        streamType: Int,
        esInfo: TsPayloadReader.EsInfo,
    ): TsPayloadReader? = when (streamType) {
        TS_STREAM_TYPE_AVS2 -> PesReader(AvsVideoReader(MIME_AVS2, avs3 = false))
        TS_STREAM_TYPE_AVS3 -> PesReader(AvsVideoReader(MIME_AVS3, avs3 = true))
        else -> delegate.createPayloadReader(streamType, esInfo)
    }
}

/** Uses the normal extractor set, replacing only Media3's TS extractor with the AVS-aware one. */
@OptIn(UnstableApi::class)
internal class AvsExtractorsFactory : ExtractorsFactory {
    private val defaultFactory = DefaultExtractorsFactory()

    override fun createExtractors(): Array<Extractor> =
        defaultFactory.createExtractors().replaceTsExtractor()

    override fun createExtractors(
        uri: Uri,
        responseHeaders: Map<String, List<String>>,
    ): Array<Extractor> =
        defaultFactory.createExtractors(uri, responseHeaders).replaceTsExtractor()

    private fun Array<Extractor>.replaceTsExtractor(): Array<Extractor> =
        map { extractor ->
            if (extractor is TsExtractor) createTsExtractor() else extractor
        }.toTypedArray()

    private fun createTsExtractor(): TsExtractor = TsExtractor(
        TsExtractor.MODE_SINGLE_PMT,
        TsExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA,
        SubtitleParser.Factory.UNSUPPORTED,
        TimestampAdjuster(0),
        AvsTsPayloadReaderFactory(
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES,
        ),
        TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES,
    )
}

/**
 * HLS segments are usually MPEG-TS too. Try the AVS-aware TS extractor first, then fall back to
 * Media3's default HLS factory for MP4/WebVTT/audio-only segments.
 */
@OptIn(UnstableApi::class)
internal class AvsHlsExtractorFactory : HlsExtractorFactory {
    private val delegate = DefaultHlsExtractorFactory()

    override fun setSubtitleParserFactory(
        subtitleParserFactory: SubtitleParser.Factory,
    ): HlsExtractorFactory {
        delegate.setSubtitleParserFactory(subtitleParserFactory)
        return this
    }

    override fun experimentalParseSubtitlesDuringExtraction(
        parseSubtitlesDuringExtraction: Boolean,
    ): HlsExtractorFactory {
        delegate.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction)
        return this
    }

    override fun createExtractor(
        uri: Uri,
        format: Format,
        muxedCaptionFormats: List<Format>?,
        timestampAdjuster: TimestampAdjuster,
        responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: ExtractorInput,
        playerId: PlayerId,
    ): HlsMediaChunkExtractor {
        val tsExtractor = TsExtractor(
            TsExtractor.MODE_HLS,
            TsExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA,
            SubtitleParser.Factory.UNSUPPORTED,
            timestampAdjuster,
            AvsTsPayloadReaderFactory(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                    DefaultTsPayloadReaderFactory.FLAG_IGNORE_SPLICE_INFO_STREAM,
            ),
            TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES,
        )

        val isTs = try {
            sniffingExtractorInput.resetPeekPosition()
            tsExtractor.sniff(sniffingExtractorInput)
        } catch (_: EOFException) {
            false
        } catch (_: IOException) {
            false
        } finally {
            sniffingExtractorInput.resetPeekPosition()
        }

        if (isTs) {
            return BundledHlsMediaChunkExtractor(tsExtractor, format, timestampAdjuster)
        }
        return delegate.createExtractor(
            uri,
            format,
            muxedCaptionFormats,
            timestampAdjuster,
            responseHeaders,
            sniffingExtractorInput,
            playerId,
        )
    }
}
