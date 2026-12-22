package com.p33nah.loopo.ui.video

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoGeometryTest {
	@Test
	fun fitsPortraitAndLandscapeWithoutCropping() {
		assertEquals(Size(100f, 200f), fitVideo(Size(400f, 200f), 0.5f))
		assertEquals(Size(200f, 100f), fitVideo(Size(200f, 400f), 2f))
	}

	@Test
	fun miniPlayerStaysWithinViewAndSnapsToClosestCorner() {
		val travel = MiniPlayerTravel(Size(400f, 200f), Size(120f, 80f), 12f, 44f)
		assertEquals(Offset(44f, 12f), travel.position(VideoCorner.TopLeft))
		assertEquals(Offset(268f, 108f), travel.clamp(Offset(500f, 500f)))
		assertEquals(VideoCorner.TopRight, travel.nearestCorner(Offset(260f, 40f)))
		assertEquals(VideoCorner.BottomLeft, travel.nearestCorner(Offset(60f, 90f)))
	}

	@Test
	fun zoomKeepsThePointUnderTheFingersAndPanStopsAtTheEdges() {
		val viewport = Size(400f, 200f)
		val media = viewport
		val zoomed = VideoTransform().gesture(viewport, media, Offset(300f, 130f), Offset.Zero, 2f)
		assertEquals(2f, zoomed.zoom, 0f)
		val focalShift = zoomed.translation(viewport, media)
		assertEquals(-100f, focalShift.x, 0.001f)
		assertEquals(-30f, focalShift.y, 0.001f)

		val panned = zoomed.gesture(viewport, media, Offset.Zero, Offset(500f, -500f), 1f)
		assertEquals(Offset(200f, -100f), panned.translation(viewport, media))

		val fitted = panned.gesture(viewport, media, Offset(300f, 130f), Offset.Zero, 0.5f)
		assertEquals(1f, fitted.zoom, 0f)
		val translation = fitted.translation(viewport, media)
		assertEquals(0f, translation.x, 0.001f)
		assertEquals(0f, translation.y, 0.001f)
	}
}
