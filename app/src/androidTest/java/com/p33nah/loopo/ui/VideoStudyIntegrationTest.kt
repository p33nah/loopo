package com.p33nah.loopo.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.p33nah.loopo.MainActivity
import com.p33nah.loopo.domain.model.LoopRegion
import com.p33nah.loopo.domain.model.MediaKind
import com.p33nah.loopo.domain.model.PlaybackRate
import com.p33nah.loopo.platform.audio.PlaybackService
import com.p33nah.loopo.ui.voice.VoicePauseOutcome
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class VideoStudyIntegrationTest {
	@get:Rule
	val compose = createEmptyComposeRule()

	@Test
	fun mp4FollowsAudioThroughPausedSeekPresentationChangesAndLoops() {
		withVideo("video-timeline.mp4") { scenario, session ->
			val study = session.study
			val mini = compose.onNodeWithTag("video-mini")
			val full = compose.onNodeWithTag("video-fullscreen")
			val rootBounds = compose.onRoot().fetchSemanticsNode().boundsInRoot
			val originalBounds = mini.fetchSemanticsNode().boundsInRoot
			assertTrue(originalBounds.center.x < rootBounds.center.x && originalBounds.center.y < rootBounds.center.y)
			awaitColor(scenario, FrameColor.RED)
			val texture = texture(scenario)
			assertFalse(texture.keepScreenOn)

			mini.performTouchInput {
				swipe(center, center + Offset(rootBounds.width * 0.67f, rootBounds.height * 0.63f))
			}
			full.assertDoesNotExist()
			val draggedBounds = mini.fetchSemanticsNode().boundsInRoot
			assertTrue(draggedBounds.center.x > rootBounds.center.x && draggedBounds.center.y > rootBounds.center.y)
			assertTrue(draggedBounds.right <= rootBounds.right && draggedBounds.bottom <= rootBounds.bottom)
			mini.performTouchInput { click() }
			full.assertIsDisplayed()
			compose.onNodeWithTag("study-board").assertDoesNotExist()
			assertSame(texture, texture(scenario))
			assertFalse(study.playbackState.value.isPlaying)
			val playPause = compose.onNodeWithTag("video-play-pause")
			val controlBounds = playPause.fetchSemanticsNode().boundsInRoot
			full.performTouchInput {
				val near = Offset(width * 0.06f, 0f)
				val far = Offset(width * 0.24f, 0f)
				pinch(center - near, center - far, center + near, center + far)
			}
			val zoomed = full.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
			assertTrue(zoomed != "Zoom 100%")
			assertEquals(controlBounds, playPause.fetchSemanticsNode().boundsInRoot)

			study.seekToFrame(36_000)
			awaitColor(scenario, FrameColor.GREEN)
			study.seekToFrame(84_000)
			awaitColor(scenario, FrameColor.BLUE)
			scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
			mini.assertIsDisplayed()
			assertEquals(draggedBounds, mini.fetchSemanticsNode().boundsInRoot)
			assertSame(texture, texture(scenario))
			assertEquals(84_000L, study.playbackState.value.positionFrame)

			val loop = LoopRegion(10_000, 46_000, enabled = true, crossfadeMs = 20)
			study.setLoopRegion(loop)
			study.seekToFrame(loop.aFrame)
			compose.waitUntil(20_000) {
				val playback = study.playbackState.value
				playback.loopRegion == loop && playback.positionFrame == loop.aFrame
			}
			awaitColor(scenario, FrameColor.RED)
			mini.performClick()
			assertEquals(zoomed, full.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
			playPause.performClick()
			compose.waitUntil(20_000) { study.playbackState.value.isPlaying && texture(scenario).keepScreenOn }
			val paused = runBlocking { withTimeout(10_000) { session.pauseForVoice() } }
			assertEquals(VoicePauseOutcome.Paused(wasPlaying = true), paused)
			compose.waitUntil(20_000) { !texture(scenario).keepScreenOn }
			assertTrue(runBlocking { withTimeout(10_000) { session.setVoiceRate(PlaybackRate(75)) { true } } })
			compose.onNodeWithText("75%").assertIsDisplayed()
			compose.onNodeWithText("Loop attivo").assertIsDisplayed()
			playPause.performClick()
			repeat(6) {
				awaitColor(scenario, FrameColor.GREEN)
				awaitColor(scenario, FrameColor.RED)
			}
			compose.onNodeWithTag("video-reduce").performClick()
			assertTrue(study.playbackState.value.isPlaying)
			assertSame(texture, texture(scenario))
			mini.performClick()

			assertTrue(runBlocking { withTimeout(10_000) { session.requestVoiceRestart { true } } })
			assertAdvancesInBackground(scenario, study)
			full.assertIsDisplayed()
			assertEquals(zoomed, full.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
			awaitColor(scenario, FrameColor.GREEN)
			awaitColor(scenario, FrameColor.RED)
			full.performTouchInput { doubleClick() }
			assertEquals("Zoom 100%", full.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
			assertEquals(loop, study.playbackState.value.loopRegion)
			assertEquals(PlaybackRate(75), study.playbackState.value.playbackRate)
		}
	}

	@Test
	fun webmWithGenericFileNameRendersDifferentFramesOnPausedSeek() {
		withVideo("video-timeline.webm", ".bin") { scenario, session ->
			awaitColor(scenario, FrameColor.RED)
			session.study.seekToFrame(84_000)
			awaitColor(scenario, FrameColor.BLUE)
			assertFalse(session.study.playbackState.value.isPlaying)
		}
	}

	private fun assertAdvancesInBackground(scenario: ActivityScenario<MainActivity>, study: StudyViewModel) {
		scenario.moveToState(Lifecycle.State.CREATED)
		val backgroundPosition = study.playbackState.value.positionFrame
		compose.waitUntil(20_000) {
			val playback = study.playbackState.value
			playback.isPlaying && playback.positionFrame != backgroundPosition
		}
		scenario.moveToState(Lifecycle.State.RESUMED)
	}

	private fun withVideo(
		assetName: String,
		suffix: String = ".${assetName.substringAfterLast('.')}",
		block: (ActivityScenario<MainActivity>, PlaybackService.Session) -> Unit,
	) {
		val instrumentation = InstrumentationRegistry.getInstrumentation()
		val context = instrumentation.targetContext
		val file = File.createTempFile("video-study-", suffix, context.cacheDir)
		try {
			instrumentation.context.assets.open(assetName).use { input ->
				file.outputStream().use { output -> input.copyTo(output) }
			}
			ActivityScenario.launch(MainActivity::class.java).use { scenario ->
				var session: PlaybackService.Session? = null
				compose.waitUntil(20_000) {
					scenario.onActivity { session = it.playbackSession }
					session != null
				}
				val connected = checkNotNull(session)
				connected.study.openTrack(Uri.fromFile(file), hasPersistedAccess = false)
				compose.waitUntil(20_000) { connected.study.state.value is StudyUiState.Ready }
				val ready = connected.study.state.value as StudyUiState.Ready
				assertEquals(MediaKind.VIDEO, ready.inspection.track.mediaKind)
				block(scenario, connected)
			}
		} finally {
			context.stopService(Intent(context, PlaybackService::class.java))
			file.delete()
		}
	}

	private fun awaitColor(scenario: ActivityScenario<MainActivity>, expected: FrameColor) {
		var color: Int? = null
		try {
			compose.waitUntil(15_000) {
				scenario.onActivity { activity ->
					activity.window.decorView.videoTexture()?.getBitmap(1, 1)?.let { bitmap ->
						color = bitmap.getPixel(0, 0)
						bitmap.recycle()
					}
				}
				color?.let(expected::matches) == true
			}
		} catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
			val lastColor = color?.toUInt()?.toString(16)
			throw AssertionError("Expected $expected video frame, last ARGB pixel: $lastColor", failure)
		}
	}

	private fun texture(scenario: ActivityScenario<MainActivity>): TextureView {
		var texture: TextureView? = null
		scenario.onActivity { texture = it.window.decorView.videoTexture() }
		return checkNotNull(texture)
	}

	private fun View.videoTexture(): TextureView? = when (this) {
		is TextureView -> this
		is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).videoTexture() }
		else -> null
	}

	private enum class FrameColor {
		RED, GREEN, BLUE;

		fun matches(color: Int): Boolean {
			val red = Color.red(color)
			val green = Color.green(color)
			val blue = Color.blue(color)
			return when (this) {
				RED -> red > 160 && green < 70 && blue < 70
				GREEN -> green > 160 && red < 70 && blue < 70
				BLUE -> blue > 160 && red < 70 && green < 70
			}
		}
	}
}
