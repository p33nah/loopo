package com.p33nah.loopo.data.audio

import com.p33nah.loopo.domain.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaKindDetectionTest {
	@Test
	fun videoMimeAndKnownLocalExtensionsAreClassifiedAsVideo() {
		assertEquals(MediaKind.VIDEO, mediaKindForSource("", "video/mp4"))
		assertEquals(MediaKind.VIDEO, mediaKindForSource("mp4", "application/octet-stream"))
	}

	@Test
	fun audioMimeTakesPrecedenceAndUnknownFilesRemainAudioCandidates() {
		assertEquals(MediaKind.AUDIO, mediaKindForSource("mp4", "audio/mpeg"))
		assertEquals(MediaKind.AUDIO, mediaKindForSource("bin", "application/octet-stream"))
	}
}
