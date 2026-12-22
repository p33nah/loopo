# Playback ownership and test boundaries

Loopo keeps local-file study state in Kotlin and real-time audio output in C++. The baseline for release hardening is commit `ee71995`, which the owner tested on a Xiaomi phone. That device report establishes a useful behavior reference, not a cross-device compatibility guarantee.

```mermaid
flowchart LR
    UI[Compose study screen] --> Service[PlaybackService]
    Service --> VM[StudyViewModel]
    VM --> Session[DataStore session repository]
    VM --> Waveform[Waveform repository and cache]
    VM --> Playback[AndroidPlaybackController]
    Playback --> Decoder[WAV or MediaCodec decoder]
    Playback --> Cycle[Pure cached loop cycle]
    Playback --> JNI[Native bridge]
    JNI --> Engine[PlaybackEngine and Oboe adapter]
    Engine --> Producer[PlaybackProducer]
    Producer --> Stretch[Signalsmith time stretcher]
    Stretch --> Ring[SPSC PCM ring]
    Ring --> Oboe[Oboe output callback]
```

`StudyViewModel` owns the selected track, cancellation of obsolete opens, waveform jobs, viewport, and session saving. `AndroidPlaybackController` owns decoder and native-handle lifetime, command serialization, audio focus, seek generation, stretch priming, and the active loop cache. `PlaybackEngine` owns the Oboe stream lifecycle and playback state. `PlaybackProducer` owns native DSP, source-frame mapping, and the PCM ring shared by JNI playback and host signal tests. These owners remain separate. The UI receives state and callbacks, so its rendering tests do not require opening an audio stream.

Selected local audio and video share one `TrackInfo` and one study session. MediaExtractor detects the video track and identifies the embedded audio track. The existing MediaCodec PCM decoder feeds playback and waveform analysis. `MediaKind` remains part of the persisted source identity so a restored video session cannot match an audio-only source at the same URI.

The video decoder runs on an I/O dispatcher while the activity is resumed. It compares each picture timestamp against the controller's source-frame cursor, relative to the first audio sample timestamp. The PCM decoder uses the same origin when it seeks. The video decoder discards obsolete pictures and seeks to a preceding keyframe after a backward jump or a large forward jump. It holds a future picture until audio reaches it and updates the displayed picture when the user seeks while paused.

On Android 8 through 10, Loopo reads the MP4 track start edits that the platform extractor omits. It applies the difference between the audio and video edits when translating audio time to video timestamps. Newer extractors apply the start edits themselves. [Android 8 extractor source](https://android.googlesource.com/platform/frameworks/av/+/android-8.0.0_r36/media/libstagefright/MPEG4Extractor.cpp)

Mini-player and fullscreen share the same texture and playback session. Compose keeps the mini-player corner and the fullscreen framing per selected source. Gesture transforms apply to the picture and leave overlays at their original size. The activity suspends video decoding in the background. The service continues audio and voice using the same lifecycle as an audio file. When the activity resumes, video decoding starts at the current audio cursor.

`PlaybackService` retains the study view model while the activity is bound or playback is active. A Play command promotes the service to the Android `mediaPlayback` foreground type before the controller requests audio focus. The service holds a partial wake lock and publishes the current track and Pause action through its media notification. When the activity stops, it saves a checkpoint and leaves playback running. A new activity binds to the same study session while playback continues.

Optional Italian voice commands are also owned by PlaybackService. The user explicitly arms or disarms them from the study screen; the service's Vosk model is loaded once and shared by sequential wake and command captures. Playback and study state keep their existing owners. See [voice architecture](voice-ai-architecture.md) for download, lifecycle, and microphone details.

When Android removes Loopo's task from Recents, `PlaybackService.onTaskRemoved()` closes voice capture, marks the service for terminal shutdown, and pauses playback. After pending commands finish, the service skips its final session save, removes its notification, releases the wake lock, and stops even if Android has not yet cleared its audio-focus or voice-listening state. A new Play or voice-arm command clears the terminal-shutdown state. Home and screen lock do not trigger this task-removal path.

The controller retains audio focus through seek, rate changes, and temporary focus loss when it can resume playback. When focus is abandoned and playback commands have finished, the service saves the session, removes the notification, and releases the wake lock. A service recreated after process death restores a paused session through the existing storage flow.

`AndroidPlaybackController` also observes Android output-device removals for its loaded engine. Before each start it records Oboe's output device ID; a generation-tagged removal pauses only when it matches that ID. If the backend reports no ID, removal of any external sink pauses conservatively to avoid continuing through an unintended route. The controller captures position, abandons focus, and publishes `OUTPUT_UNAVAILABLE`; adding a device never resumes playback. A real Oboe stream error is latched atomically by `onErrorAfterClose` and consumed by the controller monitor. On explicit Play, the controller reopens only the closed output stream off callback threads, stops the producer, resets queued audio, seeks the still-open decoder to the saved source frame, and primes before starting. Neither path reopens the selected file.

Decoding and DSP happen before the output ring. `PlaybackProducer` runs `TimeStretcher`, maps each output frame to its source position, and queues both in the ring. `PlaybackEngine` forwards producer operations and owns the Oboe callback. The callback reads prepared PCM, converts channel layout, tracks source frames, and supplies silence on underrun. It must not decode, allocate, wait for a coroutine, or access storage.

The cached loop is a deterministic value containing prepared PCM and the mapping between source position and cycle phase. It retains the full source head for an initial seek, mixes the tail with the head, and wraps later cycles past the already-overlapped head. Its cursor keeps the DSP input position separate from the audible output position. Priming advances input while the first output metadata stays at the requested frame. JVM tests verify those samples and positions across multiple wraps. Platform-specific decoder reads and native writes stay with the controller. A pure cycle test cannot prove Android focus or output-device recovery.

Frame budgets use integer percent units. Each input frame contributes 100 units, and each output frame consumes the selected playback percentage. `PlaybackFrameBudgetCalculator` computes output counts and the controller-owned remainder without floating-point rounding. `PlaybackEngine::write` returns accepted input frames through `PlaybackProducer`; a valid call can consume input through Signalsmith while producing zero output. `TimeStretcher::process` reports acceptance separately from the requested output count. The host native signal test compiles the same `PlaybackProducer` implementation used by `PlaybackEngine` and observes its queued PCM and source anchors.

`SourceFrameMapper` retains only the source spans not yet represented by output. It uses the same integer units, preserves each span's source anchor and loop bounds, and resolves source positions before the ring receives PCM. Three fixed span slots include the incoming span; less than two source frames can remain pending at the supported rates. This preserves the first source position after a fractional delay and the jump past an overlapped crossfade head. The callback reads prepared samples and positions. A native write checks capacity and plans mapping before DSP changes; it commits mapping only after all output is queued.

Seek and rate changes stop and join the producer before resetting DSP and publishing the new rate, remainder, and source position. A successful paused seek starts a fresh producer to prebuffer. This uses the same stop/reset/restart ownership as loop edits. Native finish uses the same integer budget and resolves the remaining DSP output. Kotlin PCM coalescing was rejected because it would add another sample buffer and lifecycle owner to the controller.

The renderer reports a consumed-frame cursor, which can equal the loop's exclusive B boundary. `LoopRegion.normalizePlaybackPosition` translates it to the active audible cycle, wrapping B to A plus the effective crossfade. The controller uses this policy when it reads position for monitoring, pause, rate changes, and loop edits. Initial positions inside the loop head remain valid, and disabled loops keep their linear cursor. This keeps loop policy outside the output callback.

The waveform cache identifies source content separately from the short-loop PCM cache. Comparing a full `LoopRegion` already invalidates the loop cache when markers or crossfade change. Hashing only the endpoints of a source file does not detect all waveform changes, even when size and modification time are unchanged.

Two designs were compared for this hardening pass. The selected design extracts deterministic loop logic and tests the existing storage and UI boundaries. The alternative injects decoder, native-output, focus, inspector, and clock ports into the controller and view model. That alternative enables more deterministic orchestration tests but adds a large protocol and fake implementation. Keep it available for a later change justified by uncovered controller behavior, rather than moving all responsibilities before the first release.

The design review used the configured `gpt-6-luna` model for both alternatives and the independent judge. It therefore provides independent reads, not model diversity. The judge selected the smaller loop seam and retained the alternative's Android integration test scenarios.

Remaining architectural risk is concentrated in the large controller and view model. See [Testing](testing.md) for uncovered platform behavior and [release readiness](release-readiness.md) for the gates that prevent declaring the first public release ready prematurely.
