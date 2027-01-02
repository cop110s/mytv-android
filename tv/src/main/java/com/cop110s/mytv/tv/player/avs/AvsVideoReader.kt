package com.cop110s.mytv.tv.player.avs

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.ElementaryStreamReader
import androidx.media3.extractor.ts.TsPayloadReader
import kotlin.math.max
import kotlin.math.min

/**
 * Minimal AVS2/AVS3 byte-stream reader for MPEG-TS.
 *
 * It only finds access-unit boundaries (the picture start codes) and hands the original bytes to
 * MediaCodec. It does not decode or modify picture data, so hardware MediaCodec decoders (for example
 * the TV's OMX.NVT.Video.Decoder.avs2) can be used with zero software decode overhead.
 */
@OptIn(UnstableApi::class)
internal class AvsVideoReader(
    private val mimeType: String,
    private val avs3: Boolean,
) : ElementaryStreamReader {
    private var formatId: String? = null
    private var output: TrackOutput? = null
    private var format: Format? = null

    private var buffer = ByteArray(256 * 1024)
    private var bufferLength = 0
    private var scanPosition = 0
    private var sampleStart = -1
    private var hasPicture = false
    private var sampleTimeUs = C.TIME_UNSET
    private var sampleKeyframe = false
    private var currentPesTimeUs = C.TIME_UNSET

    override fun createTracks(
        extractorOutput: ExtractorOutput,
        idGenerator: TsPayloadReader.TrackIdGenerator,
    ) {
        idGenerator.generateNewId()
        formatId = idGenerator.formatId
        output = extractorOutput.track(idGenerator.trackId, C.TRACK_TYPE_VIDEO)
    }

    override fun seek() {
        bufferLength = 0
        scanPosition = 0
        sampleStart = -1
        hasPicture = false
        sampleTimeUs = C.TIME_UNSET
        sampleKeyframe = false
        currentPesTimeUs = C.TIME_UNSET
        format = null
    }

    override fun packetStarted(pesTimeUs: Long, flags: Int) {
        currentPesTimeUs = pesTimeUs
    }

    override fun packetFinished() {
        // A picture is emitted when the next picture/sequence start code arrives.
    }

    override fun consume(data: ParsableByteArray) {
        val out = output ?: return
        val length = data.bytesLeft()
        if (length <= 0) return

        ensureCapacity(bufferLength + length)
        System.arraycopy(data.data, data.position, buffer, bufferLength, length)
        bufferLength += length
        data.setPosition(data.limit())

        scan(out)
        compact()
    }

    private fun scan(out: TrackOutput) {
        var i = scanPosition
        while (i + 3 < bufferLength) {
            if (buffer[i].toInt() == 0 &&
                buffer[i + 1].toInt() == 0 &&
                buffer[i + 2].toInt() == 1
            ) {
                when (buffer[i + 3].toInt() and 0xFF) {
                    0xB0 -> { // sequence start
                        if (sampleStart == -1) {
                            sampleStart = i
                        } else if (hasPicture) {
                            emit(out, sampleStart, i, sampleTimeUs, sampleKeyframe)
                            sampleStart = i
                        } else if (sampleStart != i) {
                            // A newer sequence header supersedes the previous one.
                            sampleStart = i
                        }
                        hasPicture = false
                        sampleTimeUs = C.TIME_UNSET
                        sampleKeyframe = false
                        i += 4
                        continue
                    }

                    0xB3, 0xB6 -> { // intra / inter picture start
                        if (sampleStart == -1) sampleStart = i
                        if (hasPicture) {
                            emit(out, sampleStart, i, sampleTimeUs, sampleKeyframe)
                            sampleStart = i
                        }
                        hasPicture = true
                        sampleTimeUs = currentPesTimeUs
                        sampleKeyframe = (buffer[i + 3].toInt() and 0xFF) == 0xB3
                        i += 4
                        continue
                    }
                }
            }
            i++
        }
        scanPosition = max(i, bufferLength - 3)
    }

    private fun emit(out: TrackOutput, start: Int, end: Int, timeUs: Long, keyframe: Boolean) {
        val size = end - start
        if (size <= 0 || start + 3 >= bufferLength) return

        var current = format
        if ((buffer[start + 3].toInt() and 0xFF) == 0xB0) {
            val parsed = parseSequenceHeader(start, size)
            if (parsed != null && parsed != current) {
                out.format(parsed)
                current = parsed
                format = parsed
            }
        }
        // Without a sequence header we cannot build a valid decoder configuration. Drop leading
        // partial frames and wait for the next sequence header.
        if (current == null) return

        val written = out.sampleData(
            BufferReader(start, size),
            size,
            false,
            TrackOutput.SAMPLE_DATA_PART_MAIN,
        )
        if (written != size) return
        out.sampleMetadata(
            timeUs,
            if (keyframe) C.BUFFER_FLAG_KEY_FRAME else 0,
            size,
            0,
            null,
        )
    }

    private fun parseSequenceHeader(start: Int, length: Int): Format? {
        val header = AvsSequenceHeader.parse(buffer, start + 4, length - 4, avs3) ?: return null
        val id = formatId ?: return null
        val colorInfo = ColorInfo.Builder()
            .setLumaBitdepth(header.bitDepth)
            .setChromaBitdepth(header.bitDepth)
            .build()
        return Format.Builder()
            .setId(id)
            .setSampleMimeType(mimeType)
            .setWidth(header.width)
            .setHeight(header.height)
            .setFrameRate(header.frameRate)
            .setColorInfo(colorInfo)
            .build()
    }

    private fun ensureCapacity(required: Int) {
        if (required <= buffer.size) return
        var newSize = buffer.size
        while (newSize < required) newSize *= 2
        buffer = buffer.copyOf(newSize)
    }

    private fun compact() {
        if (sampleStart > 0) {
            if (sampleStart < 64 * 1024 && bufferLength < buffer.size * 3 / 4) return
            val remaining = bufferLength - sampleStart
            System.arraycopy(buffer, sampleStart, buffer, 0, remaining)
            bufferLength = remaining
            scanPosition = max(0, scanPosition - sampleStart)
            sampleStart = 0
        } else if (sampleStart == -1 && bufferLength > buffer.size * 3 / 4) {
            // No boundary found yet. Keep only the tail so a start code spanning chunks is not lost.
            val keep = min(3, bufferLength)
            System.arraycopy(buffer, bufferLength - keep, buffer, 0, keep)
            bufferLength = keep
            scanPosition = 0
        }
    }

    private inner class BufferReader(
        private val start: Int,
        private val length: Int,
    ) : DataReader {
        private var position = 0

        override fun read(destination: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (position >= this.length) return C.RESULT_END_OF_INPUT
            val toRead = min(length, this.length - position)
            System.arraycopy(buffer, start + position, destination, offset, toRead)
            position += toRead
            return toRead
        }
    }
}

private data class AvsSequenceHeader(
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val bitDepth: Int,
) {
    companion object {
        private val frameRates = floatArrayOf(
            0f,
            24000f / 1001f,
            24f,
            25f,
            30000f / 1001f,
            30f,
            50f,
            60000f / 1001f,
            60f,
            100f,
            120f,
            200f,
            240f,
            300f,
            25f,
            25f,
        )

        fun parse(data: ByteArray, offset: Int, length: Int, avs3: Boolean): AvsSequenceHeader? {
            if (length < 10 || offset < 0 || offset + length > data.size) return null
            return try {
                val bits = BitReader(data, offset, length)
                val profile = bits.read(8)
                bits.read(8) // level
                val width: Int
                val height: Int
                val samplePrecision: Int
                val frameRateCode: Int
                if (avs3) {
                    bits.read(1) // progressive_sequence
                    bits.read(1) // field_coded_sequence
                    bits.read(2) // library
                    bits.read(1)
                    width = bits.read(14)
                    bits.read(1)
                    height = bits.read(14)
                    bits.read(2) // chroma_format
                    samplePrecision = bits.read(3)
                    if (profile == 0x22) bits.read(3) // encoding_precision
                    bits.read(5) // reserved + aspect_ratio
                    frameRateCode = bits.read(4)
                } else {
                    bits.read(1) // progressive_sequence
                    bits.read(1) // field_coded_sequence
                    width = bits.read(14)
                    height = bits.read(14)
                    bits.read(2) // chroma_format
                    samplePrecision = bits.read(3)
                    if (profile == 0x22) bits.read(3) // encoding_precision
                    bits.read(4) // aspect_ratio
                    frameRateCode = bits.read(4)
                }
                if (width <= 0 || height <= 0) return null
                val bitDepth = when (samplePrecision) {
                    1 -> 8
                    2 -> 10
                    3 -> 12
                    else -> 8
                }
                AvsSequenceHeader(
                    width = width,
                    height = height,
                    frameRate = frameRates.getOrElse(frameRateCode) { 25f },
                    bitDepth = bitDepth,
                )
            } catch (_: RuntimeException) {
                null
            }
        }
    }
}

private class BitReader(
    private val data: ByteArray,
    private val offset: Int,
    private val length: Int,
) {
    private var bitPosition = 0
    private val bitLimit = length * 8

    fun read(count: Int): Int {
        if (bitPosition + count > bitLimit) throw IndexOutOfBoundsException("AVS header too short")
        var value = 0
        repeat(count) {
            val byteIndex = offset + (bitPosition ushr 3)
            val shift = 7 - (bitPosition and 7)
            value = (value shl 1) or ((data[byteIndex].toInt() ushr shift) and 1)
            bitPosition++
        }
        return value
    }
}
