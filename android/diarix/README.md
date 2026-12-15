# Diarix for Android

Native Android app for selecting audio/video files, transcribing locally with
sherpa-onnx, editing transcript sections, and exporting text or selected audio
clips. No media or transcript is sent to a server. Android's document picker
is used instead of broad storage permissions.

## Build

From this directory, open the project in Android Studio or run:

```bash
./gradlew :app:assembleDebug
```

The first build downloads the pinned sherpa-onnx 2.0.4 Android AAR from its
official GitHub release and verifies its SHA-256 checksum. Subsequent builds
reuse it from `app/build/`. The native segment-result bridge requires Android
NDK 27.2.12479018 and CMake 3.22.1.

The app's first use also requires downloading a multilingual int8 Whisper model
from the sherpa-onnx Hugging Face model repository. Tiny is about 103 MB and
Base is about 161 MB. Large-v3 int8 is also available on demand and is about
1.78 GB; the app checks available app storage and asks for confirmation before
downloading. Large-v3 may be slow or fail on devices with limited memory.
All model choices include Romanian support; choose automatic detection or
Romanian, English, German, or French. Model files are stored in app-private
storage and can be removed from the app. Downloads can be canceled and resumed
by choosing Download again; completed files are checksum-verified and partial
files are retained for resuming after an interruption.

## Current scope

- Add multiple audio or video files through the Android document picker.
- Decode the selected media's audio track using Android media codecs.
- Transcribe on-device with sherpa-onnx after the model is installed.
- Edit individual Whisper transcript sections and export the edited transcript
  as a UTF-8 `.txt` file.
- Select transcript sections and export their audio as mono 16 kHz PCM WAV files
  in a ZIP archive.

Whisper segment timestamps are rebased across the app's 30-second decode
windows; they are segment-level rather than word-level alignment. Transcript
editing and selected audio-clip export are supported. Video preview, YouTube
downloads, and speaker diarization/renaming are not included yet. The app
currently uses sherpa-onnx's multilingual Whisper model because it has broad
language coverage for Romanian; sherpa-onnx is the inference runtime, rather
than a new acoustic model family.
