# Photo3D

Turn a photo into a solid 3D figure on your phone. The app shapes the photo into a
sculpture you can turn, then you export it as OBJ or STL.

- Kotlin + Jetpack Compose UI.
- Depth from **Depth Anything V2 (small)** as ONNX, run on the phone with ONNX Runtime.
  No server, no API key, no account.
- OpenGL ES 3 viewer with a studio backdrop, a matte clay material, auto-spin, drag to turn,
  pinch to zoom. Seven clay colours, an optional two-step museum base, and a photo finish.
- Collapsible tools panel: hide it to see the whole sculpture, show it to change the finish.
- Export: **OBJ** (`model.obj` + `model.mtl` + `texture.png` in one ZIP) and **STL** (binary),
  plus a **PNG** snapshot of the current view.
- Splash screen while the depth model loads, dark design tokens, and 48 dp touch targets.
- One code path for Android 8 to Android 16. The photo picker falls back to the system
  file picker on older phones, and "Browse files" is always there.

## How the model is made

1. The photo is decoded (JPG, PNG or WebP), turned upright with EXIF data, and capped at 1600 px.
2. The depth model reads the photo at 518 × 518 and gives one depth value per pixel.
3. The values are stretched to the full range, faded at the frame edge, and smoothed.
4. The mesh is built as a closed solid:
   - a front surface pushed forward by the depth, with the far background pressed flat
     so the subject stands out,
   - a flat back surface (a carved plaque, not a mirrored copy),
   - a rim that joins both edges,
   - an optional two-step museum base under the figure.
5. The GPU shades it in a studio: soft gradient backdrop, warm key light, cool fill and
   rim light, and matte specular. **Clay** mode uses the chosen clay colour. **Photo**
   mode puts the picture back on the front surface.

If the model file is missing or fails, the app falls back to a fast depth field built
from the photo, so it always makes a model.

## Build

The depth model is 27 MB and is not stored in git. Gradle downloads it into
`app/src/main/assets/models/` before the build (see `app/build.gradle.kts`).

```bash
gradle assembleDebug      # or ./gradlew assembleDebug if you generate the wrapper
```

The build makes one APK per CPU type. For most phones install the `arm64-v8a` APK:

```bash
adb install app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

Or push a tag and let the workflow publish the APKs:

```bash
git tag v1.2.0 && git push origin v1.2.0
```

GitHub Actions builds `main`, pull requests and tags. On a tag it creates a GitHub
release with **one APK per phone type**, already named with the version. The release
files are not zipped, so a user downloads only the file for their phone:

| Phone | File |
| --- | --- |
| Almost all phones from 2018 and newer (64-bit ARM) | `Photo3D-<version>-arm64-v8a.apk` |
| Older 32-bit phones | `Photo3D-<version>-armeabi-v7a.apk` |
| Emulator on a computer, Intel tablet | `Photo3D-<version>-x86_64.apk` |

## When a photo does not import

The app does not hide the reason. A failed import opens a dialog with the real
cause, for example "Permission denied" or "no data", plus the link, the phone model,
Android version and app version. **Copy** puts that text on the clipboard, so the
user can send it back.

## Versions

Version numbers are in `gradle.properties`:

```properties
VERSION_CODE=3
VERSION_NAME=1.2.0
```

Bump both for every release. `VERSION_CODE` must always go up.

## Release signing

The release APK is signed with your own key when the key is found. The key and its
passwords never go into git: `keystore.properties`, `*.jks` and `release/` are
ignored.

Local build:

```properties
# keystore.properties, next to settings.gradle.kts
storeFile=release/photo3d-release.jks
storePassword=…
keyAlias=photo3d
keyPassword=…
```

GitHub Actions reads these repository secrets instead:

| Secret | Value |
| --- | --- |
| `PHOTO3D_KEYSTORE_BASE64` | the keystore file, base64 encoded (`base64 -w0 release/photo3d-release.jks`) |
| `PHOTO3D_KEYSTORE_PASSWORD` | the keystore password |
| `PHOTO3D_KEY_ALIAS` | `photo3d` |
| `PHOTO3D_KEY_PASSWORD` | the key password |

If the secrets are missing the build still runs and signs with the debug key, and the
workflow prints a warning. Check the signature with:

```bash
apksigner verify --print-certs app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

## Files

| Path | What it does |
| --- | --- |
| `app/src/main/java/com/photo3d/app/ui/Photo3DScreen.kt` | Compose screen, picker, sliders, export |
| `app/src/main/java/com/photo3d/app/depth/DepthEstimator.kt` | ONNX depth model and fast fallback |
| `app/src/main/java/com/photo3d/app/mesh/MeshBuilder.kt` | Depth to closed sculpture shell |
| `app/src/main/java/com/photo3d/app/render/GlViewer.kt` | OpenGL ES 3 viewer and materials |
| `app/src/main/java/com/photo3d/app/export/Exporter.kt` | OBJ/MTL/ZIP and binary STL writers |

## Credits

- Depth Anything V2 (small, int8) — Apache-2.0.
- ONNX Runtime for Android — MIT.
