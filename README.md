# Custom Android Music App

A small native Android music player for local MP3/audio files.

## Features

- Create and delete named playlists.
- Add multiple MP3/audio files to a playlist with the Android file picker.
- Persist playlists and file access using content URIs.
- Assign reusable keywords to tracks for consistent labeling.
- Search tracks by title or keyword.
- Play, pause, previous, and next controls.
- Shuffle mode.
- Repeat off, repeat playlist, and repeat track modes.
- Seek bar and elapsed/duration display.

## Build

From this folder:

```powershell
.\gradlew.bat assembleDebug
```

The debug APK is written to:

```text
app\build\outputs\apk\debug\app-debug.apk
```

You can also open this folder in Android Studio and run the `app` configuration on a device or emulator.

## Requirements

- JDK 17.
- Android SDK Platform 37.0.
- Android SDK Build Tools 37.0.0.
- Android SDK Platform-Tools.
- Gradle 9.5.1, supplied by the project wrapper.
