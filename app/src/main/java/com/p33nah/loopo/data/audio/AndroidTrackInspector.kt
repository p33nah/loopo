package com.p33nah.loopo.data.audio

import android.content.ContentResolver
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import com.p33nah.loopo.domain.audio.PcmDecoderResult
import com.p33nah.loopo.domain.model.AudioContainer
import com.p33nah.loopo.domain.model.MediaKind
import com.p33nah.loopo.domain.model.TrackId
import com.p33nah.loopo.domain.model.TrackInfo
import java.io.IOException

class AndroidTrackInspector(context: Context) {
	private val appContext = context.applicationContext
	private val resolver: ContentResolver = appContext.contentResolver

	fun inspect(uri: Uri, hasPersistedAccess: Boolean): TrackInspection {
		return try {
			val sourceMetadata = sourceMetadata(uri)
			val displayName = sourceMetadata.displayName
			val extension = displayName.substringAfterLast('.', "").lowercase()
			val resolverMimeType = resolver.getType(uri)
			val audioContainer = containerFor(extension, resolverMimeType)
			val metadata = if (audioContainer == AudioContainer.WAV && resolverMimeType?.startsWith("video/") != true) {
				when (val opened = WavPcmDecoder.open(resolver, uri)) {
					is PcmDecoderResult.Failed -> return TrackInspection.Failed(opened.reason.toInspectionReason())
					is PcmDecoderResult.Ready -> opened.decoder.use { decoder ->
						TrackMetadata(
							mime = resolverMimeType ?: "audio/wav",
							frames = (decoder as WavPcmDecoder).durationFrames,
							sampleRate = decoder.format.sampleRate,
							channels = decoder.format.channelCount,
							container = AudioContainer.WAV,
						)
					}
				}
			} else {
				val tracks = inspectTracks(uri)
				val container = if (tracks.hasVideo) AudioContainer.MEDIA_CODEC else
					audioContainer?.takeUnless { it == AudioContainer.WAV }
						?: return TrackInspection.Failed(TrackInspection.Reason.UNSUPPORTED)
				val audioFormat = tracks.audio ?: return TrackInspection.Failed(TrackInspection.Reason.NO_AUDIO_TRACK)
				val mime = audioFormat.getString(MediaFormat.KEY_MIME)
				val durationUs = audioFormat.longOrNull(MediaFormat.KEY_DURATION)
				val sampleRate = audioFormat.intOrNull(MediaFormat.KEY_SAMPLE_RATE)
				val channels = audioFormat.intOrNull(MediaFormat.KEY_CHANNEL_COUNT)
				if (channels != null && channels !in 1..2) {
					return TrackInspection.Failed(TrackInspection.Reason.UNSUPPORTED_CHANNEL_LAYOUT)
				}
				if (mime == null || durationUs == null || sampleRate == null || channels == null ||
					sampleRate !in 8_000..192_000 || durationUs <= 0
				) return TrackInspection.Failed(TrackInspection.Reason.INVALID_METADATA)
				val frames = framesFromDurationMicros(durationUs, sampleRate)
				if (frames == null || frames <= 0) return TrackInspection.Failed(TrackInspection.Reason.INVALID_METADATA)
				TrackMetadata(mime, frames, sampleRate, channels, container)
			}

			TrackInspection.Ready(
				track = TrackInfo(
					id = TrackId(uri.toString()),
					uri = uri,
					displayName = displayName,
					container = metadata.container,
					mediaKind = if (metadata.container == AudioContainer.MEDIA_CODEC) MediaKind.VIDEO else MediaKind.AUDIO,
					durationFrames = metadata.frames,
					sampleRate = metadata.sampleRate,
					channelCount = metadata.channels,
					sourceMimeType = metadata.mime,
					sourceSizeBytes = sourceMetadata.sizeBytes,
					sourceModifiedAtMillis = sourceMetadata.modifiedAtMillis,
				),
				hasPersistedAccess = hasPersistedAccess,
			)
		} catch (_: IOException) {
			TrackInspection.Failed(TrackInspection.Reason.READ_FAILED)
		} catch (_: SecurityException) {
			TrackInspection.Failed(TrackInspection.Reason.ACCESS_DENIED)
		} catch (_: IllegalArgumentException) {
			TrackInspection.Failed(TrackInspection.Reason.UNSUPPORTED)
		}
	}

	private fun inspectTracks(uri: Uri): CompressedTracks {
		val extractor = MediaExtractor()
		return try {
			extractor.setDataSource(appContext, uri, null)
			var audio: MediaFormat? = null
			var hasVideo = false
			for (index in 0 until extractor.trackCount) {
				val format = extractor.getTrackFormat(index)
				val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
				if (audio == null && mime.startsWith("audio/")) audio = format
				if (mime.startsWith("video/")) hasVideo = true
				if (audio != null && hasVideo) break
			}
			CompressedTracks(audio, hasVideo)
		} finally {
			extractor.release()
		}
	}

	private fun containerFor(extension: String, mimeType: String?): AudioContainer? = when {
		extension == "wav" || mimeType in wavMimeTypes -> AudioContainer.WAV
		extension == "mp3" || mimeType == "audio/mpeg" -> AudioContainer.MP3
		extension == "flac" || mimeType in flacMimeTypes -> AudioContainer.FLAC
		else -> null
	}

	private data class CompressedTracks(val audio: MediaFormat?, val hasVideo: Boolean)

	private data class TrackMetadata(
		val mime: String,
		val frames: Long,
		val sampleRate: Int,
		val channels: Int,
		val container: AudioContainer,
	)

	private fun com.p33nah.loopo.domain.audio.PcmDecodeFailure.toInspectionReason() = when (this) {
		com.p33nah.loopo.domain.audio.PcmDecodeFailure.UNSUPPORTED_FORMAT,
		com.p33nah.loopo.domain.audio.PcmDecodeFailure.UNSUPPORTED_PCM_ENCODING -> TrackInspection.Reason.UNSUPPORTED
		com.p33nah.loopo.domain.audio.PcmDecodeFailure.UNSUPPORTED_CHANNEL_LAYOUT -> TrackInspection.Reason.UNSUPPORTED_CHANNEL_LAYOUT
		com.p33nah.loopo.domain.audio.PcmDecodeFailure.INVALID_FILE -> TrackInspection.Reason.INVALID_METADATA
		com.p33nah.loopo.domain.audio.PcmDecodeFailure.DECODER_UNAVAILABLE -> TrackInspection.Reason.DECODER_UNAVAILABLE
		com.p33nah.loopo.domain.audio.PcmDecodeFailure.READ_FAILED -> TrackInspection.Reason.READ_FAILED
	}

	private fun sourceMetadata(uri: Uri): SourceMetadata {
		val projection = arrayOf(
			OpenableColumns.DISPLAY_NAME,
			OpenableColumns.SIZE,
			DocumentsContract.Document.COLUMN_LAST_MODIFIED,
		)
		val cursor = try {
			resolver.query(uri, projection, null, null, null)
		} catch (_: IllegalArgumentException) {
			try {
				resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
			} catch (_: IllegalArgumentException) {
				resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
			}
		}
		return cursor?.use {
			if (!it.moveToFirst()) return@use SourceMetadata(uri.lastPathSegment ?: "Audio", null, null)
			fun long(column: String): Long? {
				val index = it.getColumnIndex(column)
				return if (index >= 0 && !it.isNull(index)) it.getLong(index).takeIf { value -> value >= 0 } else null
			}
			val nameIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
			SourceMetadata(
				displayName = if (nameIndex >= 0) it.getString(nameIndex) ?: "Audio" else "Audio",
				sizeBytes = long(OpenableColumns.SIZE),
				modifiedAtMillis = long(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
			)
		} ?: SourceMetadata(uri.lastPathSegment ?: "Audio", null, null)
	}

	private data class SourceMetadata(val displayName: String, val sizeBytes: Long?, val modifiedAtMillis: Long?)

	private fun MediaFormat.longOrNull(key: String): Long? =
		if (containsKey(key)) getLong(key) else null

	private fun MediaFormat.intOrNull(key: String): Int? =
		if (containsKey(key)) getInteger(key) else null

	private companion object {
		val wavMimeTypes = setOf("audio/wav", "audio/x-wav", "audio/vnd.wave")
		val flacMimeTypes = setOf("audio/flac", "audio/x-flac")
	}
}
