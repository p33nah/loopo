package com.p33nah.loopo.data.video

import android.content.Context
import android.net.Uri
import android.os.Build
import java.io.IOException
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal data class LegacyMp4Edits(val audioOffsetUs: Long = 0, val videoOffsetUs: Long = 0) {
	companion object {
		fun read(context: Context, uri: Uri, audioId: Int?, videoId: Int?): LegacyMp4Edits {
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return LegacyMp4Edits()
			return try {
				context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
					descriptor.createInputStream().use { input ->
						val start = descriptor.startOffset
						val available = input.channel.size() - start
						val length = descriptor.declaredLength.takeIf { it >= 0 }?.coerceAtMost(available) ?: available
						Mp4Boxes(input.channel).edits(Box("file", start, start + length), audioId, videoId)
					}
				} ?: LegacyMp4Edits()
			} catch (_: IOException) {
				LegacyMp4Edits()
			}
		}
	}
}

private data class Box(val type: String, val body: Long, val end: Long)

private class Mp4Boxes(private val channel: FileChannel) {
	fun edits(file: Box, audioId: Int?, videoId: Int?): LegacyMp4Edits {
		val movie = child(file, "moov") ?: return LegacyMp4Edits()
		val movieScale = child(movie, "mvhd")?.let(::timescale) ?: return LegacyMp4Edits()
		var audio: Long? = null
		var video: Long? = null
		for (track in children(movie).filter { it.type == "trak" }) {
			val media = child(track, "mdia") ?: continue
			val handler = child(media, "hdlr")?.let { read(it.body + 8, 4, it.end)?.type() }
			if (handler != "soun" && handler != "vide") continue
			val id = child(track, "tkhd")?.let(::headerField)?.toInt()
			val isAudio = handler == "soun"
			if (isAudio && (audio != null || audioId != null && id != audioId)) continue
			if (!isAudio && (video != null || videoId != null && id != videoId)) continue
			val offset = trackOffset(track, media, movieScale, isAudio)
			if (isAudio) audio = offset else video = offset
			if (audio != null && video != null) break
		}
		return LegacyMp4Edits(audio ?: 0, video ?: 0)
	}

	private fun trackOffset(track: Box, media: Box, movieScale: Long, audio: Boolean): Long {
		val list = child(track, "edts")?.let { child(it, "elst") } ?: return 0
		val header = read(list.body, 8, list.end) ?: return 0
		val version = header.getInt() ushr 24
		val count = header.getInt()
		if (version !in 0..1 || count !in 1..2) return 0
		// The platform handles single-entry audio priming and, on Android 10, single-entry video shifts.
		if (count == 1 && (audio || Build.VERSION.SDK_INT == Build.VERSION_CODES.Q)) return 0
		val entrySize = if (version == 1) 20 else 12
		val first = read(list.body + 8, entrySize, list.end) ?: return 0
		val (delay, start) = if (count == 2) {
			val delay = if (version == 1) first.getLong() else first.unsignedInt()
			val empty = if (version == 1) first.getLong() else first.getInt().toLong()
			if (empty != -1L || delay < 0) return 0
			val active = read(list.body + 8 + entrySize, entrySize, list.end) ?: return 0
			if (active.getInt(entrySize - 4) != 0x00010000) return 0
			val start = if (version == 1) active.getLong(8) else active.getInt(4).toLong()
			delay to start
		} else {
			if (first.getInt(entrySize - 4) != 0x00010000) return 0
			val start = if (version == 1) first.getLong(8) else first.getInt(4).toLong()
			0L to start
		}
		if (start < 0) return 0
		val mediaScale = child(media, "mdhd")?.let(::timescale) ?: return 0
		val delayUs = micros(delay, movieScale) ?: return 0
		val startUs = micros(start, mediaScale) ?: return 0
		return delayUs - startUs
	}

	private fun timescale(box: Box): Long? = headerField(box)?.takeIf { it > 0 }

	private fun headerField(box: Box): Long? {
		val version = read(box.body, 1, box.end)?.get()?.toInt() ?: return null
		val offset = when (version) {
			0 -> 12
			1 -> 20
			else -> return null
		}
		return read(box.body + offset, 4, box.end)?.unsignedInt()
	}

	private fun child(parent: Box, type: String): Box? = children(parent).firstOrNull { it.type == type }

	private fun children(parent: Box): Sequence<Box> = sequence {
		var position = parent.body
		repeat(1024) {
			val header = read(position, 8, parent.end) ?: return@sequence
			val shortSize = header.unsignedInt()
			val type = header.type()
			val headerSize = if (shortSize == 1L) 16 else 8
			val size = when (shortSize) {
				0L -> parent.end - position
				1L -> read(position + 8, 8, parent.end)?.getLong() ?: return@sequence
				else -> shortSize
			}
			if (size < headerSize || size > parent.end - position) return@sequence
			yield(Box(type, position + headerSize, position + size))
			position += size
		}
	}

	private fun read(position: Long, size: Int, limit: Long): ByteBuffer? {
		if (position < 0 || position > limit || size > limit - position) return null
		val bytes = ByteBuffer.allocate(size)
		while (bytes.hasRemaining()) {
			if (channel.read(bytes, position + bytes.position()) <= 0) return null
		}
		(bytes as Buffer).flip()
		return bytes
	}

	private fun micros(ticks: Long, timescale: Long): Long? = try {
		val whole = Math.multiplyExact(ticks / timescale, 1_000_000L)
		Math.addExact(whole, ticks % timescale * 1_000_000L / timescale)
	} catch (_: ArithmeticException) {
		null
	}

	private fun ByteBuffer.unsignedInt(): Long = getInt().toLong() and 0xffff_ffffL
	private fun ByteBuffer.type(): String = String(ByteArray(4).also { get(it) }, Charsets.US_ASCII)
}
