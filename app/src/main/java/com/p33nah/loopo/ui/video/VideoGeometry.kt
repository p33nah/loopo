package com.p33nah.loopo.ui.video

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.min

internal enum class VideoCorner(val right: Boolean, val bottom: Boolean) {
	TopLeft(false, false),
	TopRight(true, false),
	BottomLeft(false, true),
	BottomRight(true, true),
}

internal data class MiniPlayerTravel(val start: Offset, val end: Offset) {
	constructor(viewport: Size, media: Size, inset: Float, leftInset: Float) : this(
		Offset(
			leftInset.coerceAtMost((viewport.width - media.width - inset).coerceAtLeast(0f)),
			inset.coerceAtMost((viewport.height - media.height - inset).coerceAtLeast(0f)),
		),
		Offset(
			(viewport.width - media.width - inset).coerceAtLeast(0f),
			(viewport.height - media.height - inset).coerceAtLeast(0f),
		),
	)

	fun position(corner: VideoCorner): Offset =
		Offset(if (corner.right) end.x else start.x, if (corner.bottom) end.y else start.y)

	fun clamp(position: Offset): Offset =
		Offset(position.x.coerceIn(start.x, end.x), position.y.coerceIn(start.y, end.y))

	fun nearestCorner(target: Offset): VideoCorner =
		VideoCorner.entries.minBy { (position(it) - target).getDistanceSquared() }
}

internal fun fitVideo(bounds: Size, aspectRatio: Float): Size {
	val width = min(bounds.width, bounds.height * aspectRatio)
	return Size(width, width / aspectRatio)
}

internal data class VideoTransform(val zoom: Float = 1f, val panFraction: Offset = Offset.Zero) {
	fun translation(viewport: Size, media: Size): Offset {
		val limits = Offset(
			((media.width * zoom - viewport.width) / 2f).coerceAtLeast(0f),
			((media.height * zoom - viewport.height) / 2f).coerceAtLeast(0f),
		)
		return Offset(
			(panFraction.x * viewport.width).coerceIn(-limits.x, limits.x),
			(panFraction.y * viewport.height).coerceIn(-limits.y, limits.y),
		)
	}

	fun gesture(viewport: Size, media: Size, centroid: Offset, pan: Offset, zoomChange: Float): VideoTransform {
		if (viewport.width <= 0f || viewport.height <= 0f) return this
		val newZoom = (zoom * zoomChange).coerceIn(1f, 6f)
		val focalPoint = centroid - Offset(viewport.width / 2f, viewport.height / 2f)
		val shift = focalPoint + (translation(viewport, media) - focalPoint) * (newZoom / zoom) + pan
		val candidate = VideoTransform(newZoom, Offset(shift.x / viewport.width, shift.y / viewport.height))
		val clamped = candidate.translation(viewport, media)
		return candidate.copy(panFraction = Offset(clamped.x / viewport.width, clamped.y / viewport.height))
	}
}
