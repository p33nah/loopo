package com.p33nah.loopo.data.session

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.p33nah.loopo.domain.model.AudioContainer
import com.p33nah.loopo.domain.model.LoopRegion
import com.p33nah.loopo.domain.model.MediaKind
import com.p33nah.loopo.domain.model.PlaybackRate
import com.p33nah.loopo.domain.model.SessionSource
import com.p33nah.loopo.domain.model.SessionState
import com.p33nah.loopo.domain.waveform.WaveformViewport
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidSessionRepositoryTest {
	private val repository = AndroidSessionRepository(ApplicationProvider.getApplicationContext<Application>())

	@Test
	fun videoSessionKeepsItsMediaKindWhenEncodedAndDecoded() {
		val session = session(MediaKind.VIDEO)

		assertEquals(MediaKind.VIDEO, repository.decode(repository.encode(session)).source.mediaKind)
	}

	@Test
	fun sessionWithoutMediaKindRestoresAsAudio() {
		val legacyJson = """
			{"version":1,"uri":"content://audio/item/1","name":"lesson.wav","size":null,"modified":null,
			 "duration":1000,"sampleRate":1000,"channels":1,"container":"WAV","position":0,"rate":100,
			 "loopA":0,"loopB":1000,"loopEnabled":false,"crossfadeMs":20,"viewStart":0,"viewFrames":1000,
			 "updatedAt":100}
		""".trimIndent()

		assertEquals(MediaKind.AUDIO, repository.decode(legacyJson).source.mediaKind)
	}

	private fun session(mediaKind: MediaKind) = SessionState(
		source = SessionSource(
			uri = "content://video/item/1",
			displayName = "lesson.mp4",
			sizeBytes = 200,
			modifiedAtMillis = 300,
			durationFrames = 1_000,
			sampleRate = 1_000,
			channelCount = 1,
			container = AudioContainer.MEDIA_CODEC,
			mediaKind = mediaKind,
		),
		positionFrame = 250,
		playbackRate = PlaybackRate.NORMAL,
		loop = LoopRegion(0, 1_000, enabled = false, crossfadeMs = 20),
		viewport = WaveformViewport.full(1_000),
		updatedAtMillis = 400,
	)
}
