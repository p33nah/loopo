package com.p33nah.loopo.ui.video

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface as ControlSurface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import com.p33nah.loopo.data.video.VideoFrameRenderer
import com.p33nah.loopo.domain.audio.PlaybackSnapshot
import com.p33nah.loopo.domain.model.TrackInfo
import com.p33nah.loopo.platform.audio.VoicePhase
import com.p33nah.loopo.platform.audio.VoiceTone
import com.p33nah.loopo.platform.audio.VoiceUiState
import com.p33nah.loopo.ui.theme.Accent
import com.p33nah.loopo.ui.voice.VoiceEdgeGlowInApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
internal fun VideoStudy(
	track: TrackInfo,
	playback: PlaybackSnapshot,
	playbackState: StateFlow<PlaybackSnapshot>,
	voiceFeedback: VoiceUiState,
	overlayPermissionGranted: Boolean,
	onTogglePlayback: () -> Unit,
	content: @Composable () -> Unit,
) = key(track.id.value) {
	var fullscreen by rememberSaveable { mutableStateOf(false) }
	var corner by rememberSaveable { mutableStateOf(VideoCorner.TopLeft) }
	var zoom by rememberSaveable { mutableFloatStateOf(1f) }
	var panX by rememberSaveable { mutableFloatStateOf(0f) }
	var panY by rememberSaveable { mutableFloatStateOf(0f) }
	var dragPosition by remember { mutableStateOf<Offset?>(null) }
	var aspectRatio by remember { mutableFloatStateOf(16f / 9f) }
	val reduce = { fullscreen = false }
	BackHandler(fullscreen, onBack = reduce)

	BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
		if (!fullscreen) content()

		val density = LocalDensity.current
		val viewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
		val miniBounds = Size(
			min(with(density) { 160.dp.toPx() }, viewport.width * 0.36f),
			min(with(density) { 112.dp.toPx() }, viewport.height * 0.42f),
		)
		val miniSize = fitVideo(miniBounds, aspectRatio)
		val fullSize = fitVideo(viewport, aspectRatio)
		val frameSize = if (fullscreen) viewport else miniSize
		val frameShape = RoundedCornerShape(if (fullscreen) 0.dp else 12.dp)
		val inset = with(density) { 12.dp.toPx() }
		val leftInset = with(density) { 44.dp.toPx() }
		val miniTravel = MiniPlayerTravel(viewport, miniSize, inset, leftInset)
		val position = if (fullscreen) Offset.Zero else miniTravel.clamp(dragPosition ?: miniTravel.position(corner))
		val dragGesture = Modifier.pointerInput(miniTravel, corner) {
			detectDragGestures(
				onDragStart = { dragPosition = miniTravel.position(corner) },
				onDragEnd = {
					dragPosition?.let { corner = miniTravel.nearestCorner(it) }
					dragPosition = null
				},
				onDragCancel = { dragPosition = null },
			) { change, distance ->
				change.consume()
				dragPosition = miniTravel.clamp((dragPosition ?: miniTravel.position(corner)) + distance)
			}
		}
		val transformGesture = Modifier
			.pointerInput(viewport, fullSize) {
				detectTransformGestures { centroid, pan, zoomChange, _ ->
					val old = VideoTransform(zoom, Offset(panX, panY))
					val next = old.gesture(viewport, fullSize, centroid, pan, zoomChange)
					zoom = next.zoom
					panX = next.panFraction.x
					panY = next.panFraction.y
				}
			}
			.pointerInput(Unit) {
				detectTapGestures(onDoubleTap = {
					zoom = 1f
					panX = 0f
					panY = 0f
				})
			}

		Box(
			Modifier
				.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }
				.size(with(density) { frameSize.width.toDp() }, with(density) { frameSize.height.toDp() })
				.clip(frameShape)
				.background(Color.Black)
				.then(
					if (fullscreen) Modifier.testTag("video-fullscreen").semantics {
						stateDescription = "Zoom ${(zoom * 100).roundToInt()}%"
					} else Modifier,
				),
			contentAlignment = Alignment.Center,
		) {
			val mediaSize = if (fullscreen) fullSize else miniSize
			val transform = if (fullscreen) VideoTransform(zoom, Offset(panX, panY)) else VideoTransform()
			VideoSurface(
				track = track,
				playbackState = playbackState,
				isPlaying = playback.isPlaying,
				onAspectRatio = { aspectRatio = it },
				modifier = Modifier
					.size(with(density) { mediaSize.width.toDp() }, with(density) { mediaSize.height.toDp() })
					.graphicsLayer {
						val translation = transform.translation(viewport, mediaSize)
						scaleX = transform.zoom
						scaleY = transform.zoom
						translationX = translation.x
						translationY = translation.y
					},
			)
			if (fullscreen) {
				Box(Modifier.matchParentSize().then(transformGesture))
				FullscreenControls(playback, voiceFeedback, overlayPermissionGranted, onTogglePlayback, reduce)
			} else {
				Box(
					Modifier.matchParentSize().testTag("video-mini")
						.then(dragGesture)
						.semantics { contentDescription = "Espandi il video" }
						.clickable(role = Role.Button, onClickLabel = "Espandi il video") { fullscreen = true },
				)
			}
		}
	}
}

@Composable
private fun BoxScope.FullscreenControls(
	playback: PlaybackSnapshot,
	voice: VoiceUiState,
	overlayPermissionGranted: Boolean,
	onTogglePlayback: () -> Unit,
	onReduce: () -> Unit,
) {
	if (!overlayPermissionGranted) VoiceEdgeGlowInApp(voice.phase, Modifier.matchParentSize())
	if (voice.showCommandListeningBorder) {
		Box(Modifier.matchParentSize().border(2.dp, Accent))
	}
	ControlSurface(
		color = Color.Black.copy(alpha = 0.72f),
		contentColor = Color.White,
		shape = RoundedCornerShape(12.dp),
		modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
	) {
		Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
			Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Text("${playback.playbackRate.percent}%")
				Text(if (playback.loopRegion?.enabled == true) "Loop attivo" else "Loop spento")
			}
			val voiceLabel = voice.message ?: when (voice.phase) {
				VoicePhase.Listening -> "Ti ascolto…"
				VoicePhase.Pausing -> "Metto in pausa"
				VoicePhase.Applying -> "Applico il comando"
				else -> if (voice.enabled) "In attesa di Ehi Lupo" else "Voce disattivata"
			}
			Text(voiceLabel, fontSize = 12.sp)
			voice.resultMessage?.takeIf { it != voiceLabel }?.let {
				Text(
					text = it,
					fontSize = 12.sp,
					color = when (voice.resultTone) {
						VoiceTone.Success -> Color(0xFFA8E6CB)
						VoiceTone.Error -> Color(0xFFFFB4AB)
						VoiceTone.Neutral -> Color.White
					},
					modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
				)
			}
		}
	}
	ControlSurface(
		color = Color.Black.copy(alpha = 0.72f),
		contentColor = Color.White,
		shape = RoundedCornerShape(12.dp),
		modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
	) {
		Row {
			TextButton(onClick = onTogglePlayback, modifier = Modifier.testTag("video-play-pause")) {
				Text(if (playback.isPlaying) "Pausa" else "Riproduci", color = Color.White)
			}
			TextButton(onClick = onReduce, modifier = Modifier.testTag("video-reduce")) {
				Text("Riduci", color = Color.White)
			}
		}
	}
}

@Composable
private fun VideoSurface(
	track: TrackInfo,
	playbackState: StateFlow<PlaybackSnapshot>,
	isPlaying: Boolean,
	onAspectRatio: (Float) -> Unit,
	modifier: Modifier,
) {
	val context = LocalContext.current
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	val lifecycleState by lifecycle.currentStateAsState()
	val foreground = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
	var texture by remember { mutableStateOf<VideoTexture?>(null) }
	var failed by remember { mutableStateOf(false) }
	val currentTexture = texture
	LaunchedEffect(currentTexture, lifecycle, playbackState) {
		if (currentTexture == null) return@LaunchedEffect
		lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			if (!currentTexture.acquire()) return@repeatOnLifecycle
			failed = false
			try {
				val surface = Surface(currentTexture.texture)
				try {
					VideoFrameRenderer.render(context.applicationContext, track, surface, playbackState) { ratio ->
						launch { if (ratio.isFinite() && ratio > 0f) onAspectRatio(ratio) }
					}
				} finally {
					surface.release()
				}
			} catch (cancelled: CancellationException) {
				throw cancelled
			} catch (_: Exception) {
				failed = true
			} finally {
				currentTexture.release()
			}
		}
	}
	Box(modifier, contentAlignment = Alignment.Center) {
		AndroidView(
			factory = { viewContext ->
				TextureView(viewContext).apply {
					surfaceTextureListener = object : TextureView.SurfaceTextureListener {
						private var attachment: VideoTexture? = null

						override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
							val next = VideoTexture(surface)
							attachment = next
							texture = next
						}

						override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
							val current = attachment?.takeIf { it.texture === surface } ?: return true
							attachment = null
							if (texture === current) texture = null
							current.destroy()
							return false
						}

						override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
						override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
					}
				}
			},
			update = { it.keepScreenOn = foreground && isPlaying && !failed },
			modifier = Modifier.fillMaxSize().testTag("video-frame"),
		)
		if (failed) {
			Text(
				"Video non riproducibile",
				color = Color.White,
				textAlign = TextAlign.Center,
				fontSize = 12.sp,
				modifier = Modifier.background(Color.Black).padding(4.dp),
			)
		}
	}
}

private class VideoTexture(val texture: SurfaceTexture) {
	private var users = 0
	private var destroyed = false

	fun acquire(): Boolean {
		if (destroyed) return false
		users++
		return true
	}

	fun release() {
		users--
		if (destroyed && users == 0) texture.release()
	}

	fun destroy() {
		destroyed = true
		if (users == 0) texture.release()
	}
}
