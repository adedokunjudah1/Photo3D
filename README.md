# Photo3D

Turn a photo into a solid 3D figure on your phone. The app shapes the photo into a
sculpture you can turn, then you export it as OBJ or STL.

- Kotlin + Jetpack Compose UI.
- Depth from **Depth Anything V2 (small)** as ONNX, run on the phone with ONNX Runtime.
  No server, no API key, no account.
- OpenGL ES 3 viewer with a matte clay material, auto-spin, drag to turn, pinch to zoom.
- Export: **OBJ** (`model.obj` + `model.mtl` + `texture.png` in one ZIP) and **STL** (binary).

## How the model is made

1. The photo is decoded (JPG, PNG or WebP), turned upright with EXIF data, and capped at 1600 px.
2. The depth model reads the photo at 518 x 518 and gives one depth value per pixel.
3. The values are stretched to the full range, faded at the frame edge, and smoothed.
4. The mesh is built as a closed shell:
   - a front surface pushed forward by the depth,
   - a mirrored back surface,
   - a rim that joins both edges,
   - an optional plinth under the figure.
5. The GPU shades it like plaster: soft key light, cool fill, rim light, and a light
   ground occlusion. "Sculpture" mode is plain clay. "Photo" mode puts the picture back
   on the front surface.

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
git tag v1.0.0 && git push origin v1.0.0
```

GitHub Actions builds `main`, pull requests and tags. On a tag it also creates a
GitHub release with the APKs attached. The release APK is signed with the debug key
so it can be installed directly; add your own keystore in `app/build.gradle.kts`
before you publish to a store.

## Files

| Path | What it does |
| --- | --- |
| `app/src/main/java/com/photo3d/app/ui/Photo3DScreen.kt` | Compose screen, picker, sliders, export |
| `app/src/main/java/com/photo3d/app/depth/DepthEstimator.kt` | ONNX depth model and fast fallback |
| `app/src/main/java/com/photo3d/app/mesh/MeshBuilder.kt` | Depth to closed sculpture shell |
| `app/src/main/java/com/photo3d/app/render/GlViewer.kt` | OpenGL ES 3 viewer and materials |
| `app/src/main/java/com/photo3d/app/export/Exporter.kt` | OBJ/MTL/ZIP and binary STL writers |

## Credits

- Depth Anything V2 (small, int8) - Apache-2.0.
- ONNX Runtime for Android - MIT.
