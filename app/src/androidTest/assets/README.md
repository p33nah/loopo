# Generated media fixtures

The MP3 and FLAC files contain one second of a synthetic 440 Hz sine at 48 kHz in mono. The first two MP4 fixtures pair solid blue H.264 with and without AAC audio. The timeline fixtures show red, green, blue, and yellow for one second each. Their audio starts half a second after the pictures so a seek can detect a mismatch between the audio and video time origins. The fixtures are covered by Loopo's MIT license and are packaged only in the test APK.

Generate the files with FFmpeg 7.1. The MP3 and FLAC fixtures use the executable from the `imageio-ffmpeg` 0.7.0 Windows wheel. The MP4 fixtures use the executable from the 0.6.0 wheel.

```sh
ffmpeg -f lavfi -i sine=frequency=440:sample_rate=48000:duration=1 -c:a libmp3lame -b:a 128k sine-440hz.mp3
ffmpeg -f lavfi -i sine=frequency=440:sample_rate=48000:duration=1 -c:a flac sine-440hz.flac
ffmpeg -f lavfi -i color=c=blue:s=64x64:r=10:d=4 -f lavfi -i sine=frequency=440:sample_rate=48000:duration=4 -map 0:v:0 -map 1:a:0 -c:v libx264 -pix_fmt yuv420p -c:a aac sine-440hz.mp4
ffmpeg -i sine-440hz.mp4 -map 0:v:0 -c:v copy video-without-audio.mp4
ffmpeg -f lavfi -i color=c=red:s=160x90:r=20:d=1 -f lavfi -i color=c=lime:s=160x90:r=20:d=1 -f lavfi -i color=c=blue:s=160x90:r=20:d=1 -f lavfi -i color=c=yellow:s=160x90:r=20:d=1 -itsoffset 0.5 -f lavfi -i sine=frequency=440:sample_rate=48000:duration=3.5 -filter_complex '[0:v][1:v][2:v][3:v]concat=n=4:v=1:a=0[v]' -map '[v]' -map 4:a:0 -c:v libx264 -pix_fmt yuv420p -g 80 -sc_threshold 0 -c:a aac video-timeline.mp4
ffmpeg -i video-timeline.mp4 -map 0:v:0 -map 0:a:0 -c:v libvpx -b:v 100k -c:a libvorbis video-timeline.webm
```

| File | SHA-256 |
| --- | --- |
| sine-440hz.mp3 | dff173087f613b9180f29e46e476eb91f0caa11604278d0ebb96e1b9bbe2bb7e |
| sine-440hz.flac | c2610d143646e7140e41e7ef5a9c096a7bff63ae458adf32e3f45622a8189abd |
| sine-440hz.mp4 | 6061541a19d34cad82d1b4b8d4695cd6cb8bbcfbcbd1b20d2ee49b0147e87a14 |
| video-without-audio.mp4 | 179ecf38f98ed37aa9d4ab3fed84f2a16a2d0d867f55fe3ba0375eee4de7dfd0 |
| video-timeline.mp4 | df3917d57e8d57636d7a4d7abdb6f4482daca168aa17de257eae67bc08179b27 |
| video-timeline.webm | 229330f75aeca6b11e7e8c9caee660c86eed322a77a2dc5fea87e69a13a02de9 |
