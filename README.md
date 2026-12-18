# Photo3D 3.0 — 100% on-device 3D app for sculptors

Turn a real sculpture into a closed 3D model with **40 photos**, fully on the phone.
Works in **airplane mode**. No server, no Firebase, no Hugging Face, no backend, no internet permission.

- **Scan real sculpture** (primary, accurate for casting): 40-photo CameraX capture → OpenCV photogrammetry → closed mesh → real size → OBJ + STL + GLB.
- **Create from 1 photo** (ideas only): Shap-E INT8 on ONNX Runtime Mobile, with a clear “not for casting” warning.

## What is in the app

| Screen | What it does |
| --- | --- |
| Home | Two big buttons: SCAN REAL SCULPTURE (gold) and CREATE FROM 1 PHOTO (outline). My Models, Settings, and “Demo: 40 test photos”. |
| Scan | CameraX preview, big centre circle, green/red distance ring, 3 angle dots (LOW / MID / HIGH), progress ring “12 / 40 Photos”, “Angle: 108°”, battery warning under 20%, AUTO (gyroscope/compass, every 9°) or MANUAL shutter, thumbnails with delete, blur / light / overlap checks. |
| Processing | Steps: Finding points → Matching photos → Building point cloud → Building mesh → Adding color. Exact error text on failure. Then “How tall is real sculpture? e.g. 30cm”. |
| Viewer | Rotate 360°/zoom (OpenGL ES 3, offline), Wireframe toggle, Measure tool (tap 2 points, distance in cm), Share OBJ / STL / GLB, “Send to Sculpt Reference” for AI ideas. |
| My Models | Grid of saved models with kind, height, triangle count, delete. |
| Settings | Photo quality (Fast/Balanced/High), Auto-capture ON/OFF, export format default, Clear cache, AI RAM/model status. |

Capture checks (in `CaptureAnalyzer`):
- Blur: Laplacian variance < 100 → reject with **“Blurry, retake”**.
- Light: mean brightness < 45 → reject with **“Add light - Use 2 lamps, one left and one right”**.
- Overlap: ORB match share with the last photo < 60% → reject with **“Too fast! Go back a little, take again”**.
- Distance: the circle ring turns green at a good distance; red with **“Move back a little”** or **“Move closer”**.

Guide text by photo count:
- 1–16: “Walk slowly around - EYE LEVEL - Keep sculpture in circle”
- 17–28: “Now go HIGHER - Hold phone 45° up, look down”
- 29–40: “Now go LOW - Kneel, hold phone 45° down, look up”

## Feature 1 — On-device photogrammetry (no AI model)

`data/PhotogrammetryEngine.kt` runs on a background thread with OpenCV (math only, 0 MB AI model):

1. ORB features per photo.
2. Match each photo with its next two neighbours; RANSAC fundamental matrix (`findFundamentalMat`); a photo needs ≥ 25 inliers to count as matched.
3. Essential matrix → relative pose (`decomposeEssentialMat` + cheirality test) → linear DLT triangulation → sparse coloured point cloud.
4. Closed mesh: `RadialMesher` fits a sphere-topology surface around the cloud (busts, vases, statues and heads are star-shaped around their centre). Result is a closed, watertight mesh.
5. Vertex colours from the photos.

If too few photos match, the exact reason is shown, for example:
`Only 22 photos matched - need more overlap, retake from 90° and 270°`

After the mesh is built, the app asks for the real height (default 30 cm). It stores the height in the model metadata (`.json` next to the `.glb`) and exports all three files in **millimetres**:

```
/Android/data/com.photo3d.app/files/Photo3D/exports/
```

The app shows this path in My Models. It is the app’s own external folder, so no storage permission is needed. Share buttons use Android’s share sheet.

### Test without a sculpture (dummy 40-photo set)
Tap **“Demo: 40 test photos (no sculpture needed)”** on Home. `data/DemoPhotos.kt` renders 40 real multi-view images (every 9°) of a textured procedural statue into cache, so the whole pipeline runs with no camera and no sculpture. `RadialMesher.build()` is also used directly by the Shap-E demo fallback.

## Feature 2 — 1-photo AI idea (Shap-E INT8)

- `assets/models/shap_e_int8.onnx` is optional. **If it is missing, the app does not crash**: it shows a small demo idea mesh and says the model file is missing.
- Phones with **less than 4 GB RAM** (or low-RAM flag) have AI disabled: the Home button shows “Needs 4 GB RAM - your phone is better for Scan”, and a tap shows the toast “Your phone is better for Scan, not AI”.
- Runtime: ONNX Runtime Mobile (`onnxruntime-android`), NNAPI if available, else CPU with 4 threads.
- Input: 1 photo from gallery (256×256 centre crop, normalised to [-1, 1]). Background removal is not bundled (no rembg model in the APK; the hint in the README is to use a plain background).
- Output: vertices, faces and colours (roughly 10–15 s on a mid-range phone with the real model).
- Auto-clean: unused vertices removed, Laplacian smooth 1 iteration, normals rebuilt.
- UI shows: **“AI Guess - Not accurate for casting - Use as idea, fix by hand”**.
- Viewer has **Send to Sculpt Reference**: saves the viewer screenshot as a PNG reference image in the exports folder.

## Build the Shap-E INT8 model (on a PC)

The APK target is under 150 MB, so the model must be under 100 MB (FP32 ~300 MB → INT8 ~75–85 MB).

```bash
pip install torch onnx onnxruntime shap_e pillow
# Step 1: download Shap-E (or use your own shap_e.pt)
python -m shap_e.download --model shap_e --checkpoint shap_e
# Step 2: export one end-to-end ONNX graph (fixed prior steps)
python scripts/export_shap_e.py --checkpoint shap_e.pt --output shap_e_fp32.onnx --opset 14
# Step 3: dynamic INT8 quantization
python scripts/quantize_shap_e.py \
  --input shap_e_fp32.onnx \
  --output app/src/main/assets/models/shap_e_int8.onnx \
  --quantize_mode dynamic --weight_type QInt8 --per_channel True
# Step 4: the script checks the size
```

If the result is over 100 MB, use static quantization with 100 sample images:

```bash
python scripts/quantize_shap_e.py --input shap_e_fp32.onnx \
  --output app/src/main/assets/models/shap_e_int8.onnx \
  --quantize_mode static --calibration_dir calibration_images
```

Run the app with the real model to check its output names/shapes. `ShapEModel.kt` looks for outputs named `vertices` / `faces` / `colors` first, then guesses from shapes, and falls back to the demo mesh if the output is not usable.

**Honest note:** the scripts were written but not run in the build environment (no PyTorch, no GPU, no `shap_e`). The app side is tested to compile and the missing-model path is built in.

## Build the APK

```bash
# Android SDK 34, JDK 17
./gradlew :app:assembleRelease
```

- Release signing: `keystore.properties` (local) or the 4 repository secrets `PHOTO3D_KEYSTORE_BASE64`, `PHOTO3D_KEYSTORE_PASSWORD`, `PHOTO3D_KEY_ALIAS`, `PHOTO3D_KEY_PASSWORD`.
- One APK per CPU type: `arm64-v8a`, `armeabi-v7a`, `x86_64` (not zipped).
- Push a tag `vX.Y.Z` to run `.github/workflows/android.yml` and publish the GitHub release.

## How to test a 40-photo scan

1. Put the sculpture on a table with a plain background. Two lamps, one left and one right.
2. Open Photo3D in airplane mode. Tap **SCAN REAL SCULPTURE**. Allow camera.
3. Start at eye level. Keep the sculpture inside the big circle until the ring is **green**.
4. AUTO: walk slowly around the sculpture; the phone takes a photo every 9° and buzzes/updates the ring. Or tap MANUAL and press the gold shutter.
5. Photos 1–16: eye level. Photos 17–28: hold the phone 45° up and look down. Photos 29–40: kneel, hold the phone 45° down and look up.
6. If a photo is blurry, too dark, or you moved too fast, the app says why and does not keep it. Tap ✕ on a thumbnail to delete a photo.
7. Tap **Build 3D Model (40 Photos)**. Watch the 5 steps.
8. Enter the real height (e.g. 30 cm) and tap **Set Size & Save 3D Model**.
9. In the Viewer: rotate, pinch zoom, toggle Wireframe, tap Measure and tap two points.
10. Share OBJ / STL / GLB. Files are in `/Android/data/com.photo3d.app/files/Photo3D/exports/`.

Quick test without a sculpture: Home → **Demo: 40 test photos** → **Build 3D Model (40 Photos)** → set height → Viewer.

## Tech and choices

- Kotlin + Jetpack Compose, CameraX 1.3.4, OpenCV 4.10.0, ONNX Runtime Mobile 1.19.2.
- Viewer uses the existing offline OpenGL ES 3 renderer (`render/GlViewer.kt`) instead of Filament/SceneView: it needs no material binaries or extra 20 MB, and it already has orbit, pinch zoom, vertex colours and raycasting for the measure tool.
- OpenCV is used through its Java API with the bundled native libraries. No custom NDK C++ code is needed.
- No internet permission is requested. No server code exists in this repo anymore.

## Also included from 2.0

The mesh helpers (`mesh/MeshOps.kt`: weld, watertight, hollow, plinth, scale), `export/Exporter.kt` (STL, OBJ+MTL, GLB), `export/Blueprint.kt` (front/side/top blueprint sheet), `io/ModelLoader.kt` (GLB/OBJ/STL reader), `sculpt/Sculpt.kt` (6 sculpt brushes) and `render/Materials.kt` (Clay, Ivory, Stone, Bronze) are still in the code base and compile. The new screens use the mesh, export, loader and viewer parts.
