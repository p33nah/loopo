# Generated media fixtures

The MP3 and FLAC files contain one second of a synthetic 440 Hz sine at 48 kHz in mono. The MP4 fixtures contain four seconds of solid blue H.264 video, with and without a mono AAC track of the same sine. The fixtures are covered by Loopo's MIT license and are packaged only in the test APK.

Generate the files with FFmpeg 7.1. The MP3 and FLAC fixtures use the executable from the `imageio-ffmpeg` 0.7.0 Windows wheel. The MP4 fixtures use the executable from the 0.6.0 wheel.

```sh
ffmpeg -f lavfi -i sine=frequency=440:sample_rate=48000:duration=1 -c:a libmp3lame -b:a 128k sine-440hz.mp3
ffmpeg -f lavfi -i sine=frequency=440:sample_rate=48000:duration=1 -c:a flac sine-440hz.flac
ffmpeg -f lavfi -i color=c=blue:s=64x64:r=10:d=4 -f lavfi -i sine=frequency=440:sample_rate=48000:duration=4 -map 0:v:0 -map 1:a:0 -c:v libx264 -pix_fmt yuv420p -c:a aac sine-440hz.mp4
ffmpeg -i sine-440hz.mp4 -map 0:v:0 -c:v copy video-without-audio.mp4
```

| File | SHA-256 |
| --- | --- |
| sine-440hz.mp3 | dff173087f613b9180f29e46e476eb91f0caa11604278d0ebb96e1b9bbe2bb7e |
| sine-440hz.flac | c2610d143646e7140e41e7ef5a9c096a7bff63ae458adf32e3f45622a8189abd |
| sine-440hz.mp4 | 6061541a19d34cad82d1b4b8d4695cd6cb8bbcfbcbd1b20d2ee49b0147e87a14 |
| video-without-audio.mp4 | 179ecf38f98ed37aa9d4ab3fed84f2a16a2d0d867f55fe3ba0375eee4de7dfd0 |
