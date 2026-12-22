package com.p33nah.loopo.data.video

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.view.Surface
import com.p33nah.loopo.data.audio.microsFromFrame
import com.p33nah.loopo.domain.audio.PlaybackSnapshot
import com.p33nah.loopo.domain.model.TrackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException

internal object VideoFrameRenderer {
	private const val DEQUEUE_TIMEOUT_US = 4_000L
	private const val SEEK_JUMP_US = 250_000L
	private const val DECODER_STALL_MS = 3_000L

	suspend fun render(
		context: Context,
		track: TrackInfo,
		surface: Surface,
		playback: StateFlow<PlaybackSnapshot>,
		onAspectRatio: (Float) -> Unit,
	): Unit = withContext(Dispatchers.IO) {
		val extractor = MediaExtractor()
		try {
			extractor.setDataSource(context.applicationContext, track.uri, null)
			val audioIndex = extractor.firstTrackWithMimePrefix("audio/")
			val audioId = extractor.getTrackFormat(audioIndex).integer(MediaFormat.KEY_TRACK_ID)
			extractor.selectTrack(audioIndex)
			val audioTimestampUs = extractor.sampleTime.coerceAtLeast(0)
			extractor.unselectTrack(audioIndex)
			val videoIndex = extractor.firstTrackWithMimePrefix("video/")
			extractor.selectTrack(videoIndex)
			val inputFormat = extractor.getTrackFormat(videoIndex)
			val edits = LegacyMp4Edits.read(context, track.uri, audioId, inputFormat.integer(MediaFormat.KEY_TRACK_ID))
			val audioStartUs = Math.addExact(audioTimestampUs, Math.subtractExact(edits.audioOffsetUs, edits.videoOffsetUs))
			val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: throw IOException("Missing video MIME type")
			val rotation = inputFormat.integer(MediaFormat.KEY_ROTATION) ?: 0
			val inputRatio = displayRatio(inputFormat, inputFormat, rotation)
			onAspectRatio(inputRatio ?: throw IOException("Invalid video dimensions"))

			val codec = MediaCodec.createDecoderByType(mime)
			try {
				val initial = playback.value
				val initialUs = sourceTimeUs(initial, track, audioStartUs)
				extractor.seekTo(initialUs.coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
				codec.configure(inputFormat, surface, null, 0)
				codec.start()
				present(extractor, codec, playback, initial, initialUs, track, audioStartUs, onFormatChanged = {
					displayRatio(it, inputFormat, rotation)?.let(onAspectRatio)
				}) {
					// Before the first output, flushing can lose the codec-specific data from configure().
					codec.reset()
					codec.configure(inputFormat, surface, null, 0)
					codec.start()
				}
			} finally {
				codec.release()
			}
		} finally {
			extractor.release()
		}
	}

	private suspend fun present(
		extractor: MediaExtractor,
		codec: MediaCodec,
		playback: StateFlow<PlaybackSnapshot>,
		initial: PlaybackSnapshot,
		initialUs: Long,
		track: TrackInfo,
		audioStartUs: Long,
		onFormatChanged: (MediaFormat) -> Unit,
		restartCodec: () -> Unit,
	) {
		val info = MediaCodec.BufferInfo()
		var before = initial
		var beforeUs = initialUs
		var candidate: OutputFrame? = null
		var pending: OutputFrame? = null
		var inputEnded = false
		var outputEnded = false
		var receivedOutput = false
		var decodedFrame = false
		var presentedFrame = false
		var activityAtMs = SystemClock.elapsedRealtime()

		while (true) {
			currentCoroutineContext().ensureActive()
			val sample = playback.value
			val timeUs = sourceTimeUs(sample, track, audioStartUs)
			val pausedSeek = !before.isPlaying && !sample.isPlaying && timeUs != beforeUs
			if (timeUs < beforeUs || timeUs - beforeUs > SEEK_JUMP_US || pausedSeek) {
				extractor.seekTo(timeUs.coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
				if (receivedOutput) codec.flush() else restartCodec()
				candidate = null
				pending = null
				inputEnded = false
				outputEnded = false
				presentedFrame = false
				activityAtMs = SystemClock.elapsedRealtime()
			}
			before = sample
			beforeUs = timeUs

			val nextFrame = pending
			if (nextFrame != null && nextFrame.timeUs <= timeUs) {
				candidate?.let { codec.releaseOutputBuffer(it.index, false) }
				candidate = nextFrame
				pending = null
			}
			if (pending != null || outputEnded) {
				if (!decodedFrame) throw IOException("Video track has no decodable frames")
				val frame = candidate ?: pending?.takeUnless { presentedFrame }
				if (frame != null) {
					codec.releaseOutputBuffer(frame.index, true)
					presentedFrame = true
					if (frame === pending) pending = null
				}
				candidate = null
				playback.first {
					it.positionFrame != sample.positionFrame || it.isPlaying != sample.isPlaying
				}
				activityAtMs = SystemClock.elapsedRealtime()
				continue
			}

			if (!inputEnded) inputEnded = queueInput(extractor, codec)
			when (val index = codec.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US)) {
				MediaCodec.INFO_TRY_AGAIN_LATER -> {
					candidate?.let {
						codec.releaseOutputBuffer(it.index, true)
						presentedFrame = true
					}
					candidate = null
					if (SystemClock.elapsedRealtime() - activityAtMs > DECODER_STALL_MS) {
						throw IOException("Timed out decoding video")
					}
				}
				MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
					onFormatChanged(codec.outputFormat)
					receivedOutput = true
					activityAtMs = SystemClock.elapsedRealtime()
				}
				in 0..Int.MAX_VALUE -> {
					receivedOutput = true
					activityAtMs = SystemClock.elapsedRealtime()
					outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
					val emptyEnd = outputEnded && info.size == 0
					if (!emptyEnd && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
						decodedFrame = true
						pending = OutputFrame(index, info.presentationTimeUs)
					} else {
						codec.releaseOutputBuffer(index, false)
					}
				}
			}
		}
	}

	private fun queueInput(extractor: MediaExtractor, codec: MediaCodec): Boolean {
		val index = codec.dequeueInputBuffer(0)
		if (index < 0) return false
		val buffer = codec.getInputBuffer(index) ?: throw IOException("Missing video input buffer")
		buffer.clear()
		val size = extractor.readSampleData(buffer, 0)
		if (size < 0) {
			codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
			return true
		}
		val sampleFlags = extractor.sampleFlags
		if (sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) throw IOException("Encrypted video track")
		val flags = if (sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) {
			MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
		} else 0
		codec.queueInputBuffer(index, 0, size, extractor.sampleTime, flags)
		extractor.advance()
		return false
	}

	private fun sourceTimeUs(sample: PlaybackSnapshot, track: TrackInfo, audioStartUs: Long): Long {
		val timeUs = microsFromFrame(sample.positionFrame.coerceIn(0, track.durationFrames), track.sampleRate)
			?: throw IOException("Invalid video position")
		return Math.addExact(audioStartUs, timeUs)
	}

	private fun MediaExtractor.firstTrackWithMimePrefix(prefix: String): Int =
		(0 until trackCount).firstOrNull {
			getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true
		} ?: throw IOException("Missing ${prefix.removeSuffix("/")} track")

	private fun displayRatio(format: MediaFormat, originalFormat: MediaFormat, rotation: Int): Float? {
		val width = visibleDimension(format, MediaFormat.KEY_WIDTH, "crop-left", "crop-right") ?: return null
		val height = visibleDimension(format, MediaFormat.KEY_HEIGHT, "crop-top", "crop-bottom") ?: return null
		val sarWidth = format.positiveInteger("sar-width") ?: originalFormat.positiveInteger("sar-width") ?: 1
		val sarHeight = format.positiveInteger("sar-height") ?: originalFormat.positiveInteger("sar-height") ?: 1
		val ratio = (width.toDouble() * sarWidth / (height.toDouble() * sarHeight)).toFloat()
		return if (rotation == 90 || rotation == 270) 1f / ratio else ratio
	}

	private fun visibleDimension(format: MediaFormat, sizeKey: String, startKey: String, endKey: String): Int? {
		val size = format.integer(sizeKey)?.takeIf { it > 0 } ?: return null
		val start = format.integer(startKey) ?: 0
		val end = format.integer(endKey) ?: (size - 1)
		return if (start in 0..end && end < size) end - start + 1 else size
	}

	private fun MediaFormat.integer(key: String): Int? = if (containsKey(key)) getInteger(key) else null

	private fun MediaFormat.positiveInteger(key: String): Int? = integer(key)?.takeIf { it > 0 }

	private data class OutputFrame(val index: Int, val timeUs: Long)
}
