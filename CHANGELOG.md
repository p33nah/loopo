# Changelog

## [0.0.2](https://github.com/p33nah/loopo/releases/tag/v0.0.2) · 2026-12-22

- Open local audio and video from the same picker. Study a video's audio with the waveform, A/B loops, and pitch-preserving speed control.
- Drag the mini-player to another corner or open the video in fullscreen. Zoom in with two fingers, pan, and double-tap to reset the view.
- Keep the picture synchronized through seeks and loops. When Loopo moves to the background, audio continues and the picture catches up on return.
- Use existing Italian voice commands in fullscreen. The screen stays on during foreground video playback.
- Verify MP4 H.264/AAC and WebM VP8/Vorbis on Android API 26 and 36.

## [0.0.1](https://github.com/p33nah/loopo/releases/tag/v0.0.1) · 2026-11-19

- Add layered native, JVM, and Android verification and continuous integration.
- Add MIT licensing, contribution guidance, security reporting, and a signed draft-release workflow.
- Extend APK builds to ARMv7, ARM64, and x86_64 and check native packaging alignment.
- Preserve requested short-loop samples and source position through DSP preroll and loop wraps.
- Invalidate waveform peaks after middle-only source edits, including unchanged provider metadata.
- Bound native allocations and reject invalid JNI dimensions, rates, and time conversions.
- Flush paused OpenSL ES output synchronously so Android 8 can reset playback after pause.
