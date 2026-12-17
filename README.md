# Photo3D

Turn one photo into a real solid 3D model on your phone, then sculpt it and
prepare it for carving or casting.

- **Generate** with **Hunyuan3D 2.1** or **TRELLIS.2** through your own server.
  The result is a closed 3D mesh (GLB), not a depth plane.
- **Offline viewer and tools**: drag to turn 360 left/right and 360 up/down,
  pinch to zoom, auto-turntable. Open GLB, OBJ or STL files from your phone.
- **SculptForge tools**: Smooth, Push/Pull, Carve/Chisel, Flatten, Pinch,
  Inflate, with brush size, strength, Invert, Undo and Reset.
- **Materials**: Clay, Ivory, Stone and Bronze preview (for planning a cast).
- **Casting**: Base / Plinth, Make Watertight, Hollow, height in mm or cm,
  export STL in millimetres for a 3D printer, CNC or a mould.
- **Carve reference**: export the front, side and top orthographic views as one
  PNG blueprint with a grid, to carve from wood or clay.
- **Export**: GLB, OBJ (+ MTL in a ZIP), STL and Blueprint PNG.
- Kotlin + Jetpack Compose UI, OpenGL ES 3 viewer. Android 8 to Android 16.

No Depth Anything model is used. The app has no AI model inside; generation
calls your server (see `server/README.md`). Everything else works offline.

## The workflow

1. **Generate** - add the front photo (and back, left, right if you have them),
   pick Hunyuan3D 2.1 or TRELLIS.2, tap **Generate 3D model**. The server returns
   a GLB mesh.
2. **Clean in SculptForge** - use the Sculpt tab: orbit, then pick a tool and
   drag one finger over the surface. Two fingers always pinch-zoom.
3. **Carve reference** - Export tab -> **Blueprint PNG**. You get front, side
   and top views with a 10 x 10 grid and the size in millimetres.
4. **Casting** - Casting tab: Base / Plinth, Make Watertight, Hollow, set the
   height in mm or cm. Then Export -> **STL**. The STL is in millimetres and
   sits on the print bed.

To clean in the desktop SculptForge app or Blender: Export -> OBJ or GLB, open
that file there, remesh/clean, and come back with STL from Photo3D.

## Generation server

The server is in `server/`. It wraps fal.ai (`fal-ai/hunyuan3d-v21`,
`fal-ai/trellis-2`) or your own GPU running Hunyuan3D 2.1 through xinference.
Read `server/README.md` for the exact steps. In the app, set the **Server
address** to your server, for example `http://192.168.1.20:8000`.

Request: `POST /generate` with multipart fields `engine`, `views` and photos
`front`, `back`, `left`, `right`. Response: GLB bytes.

## Offline

Open the app and tap **Offline sample** to try the viewer and every tool with
no network. Or tap **Open GLB/OBJ/STL** and pick a model from the phone. Sculpt
strokes, materials, casting options, exports and blueprints all run on the
phone.

## Build

```bash
gradle assembleDebug
```

One APK per CPU type:

```bash
adb install app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

Or push a tag and let the workflow publish the APKs:

```bash
git tag v2.0.0 && git push origin v2.0.0
```

The release has **one APK per phone type**, not zipped:

| Phone | File |
| --- | --- |
| Almost all phones from 2018 and newer (64-bit ARM) | `Photo3D-<version>-arm64-v8a.apk` |
| Older 32-bit phones | `Photo3D-<version>-armeabi-v7a.apk` |
| Emulator on a computer, Intel tablet | `Photo3D-<version>-x86_64.apk` |

## Versions

Version numbers are in `gradle.properties`:

```properties
VERSION_CODE=4
VERSION_NAME=2.0.0
```

Bump both for every release. `VERSION_CODE` must always go up.

## Release signing

The release APK is signed with your own key (`CN=Photo3D`) when the key is
found. The key and its passwords never go into git.

GitHub Actions reads these **repository secrets** in the Photo3D repo
(Settings -> Secrets and variables -> Actions -> Repository secrets):

| Secret | Value |
| --- | --- |
| `PHOTO3D_KEYSTORE_BASE64` | the keystore file, base64 encoded (`base64 -w0 release/photo3d-release.jks`) |
| `PHOTO3D_KEYSTORE_PASSWORD` | the keystore password |
| `PHOTO3D_KEY_ALIAS` | `photo3d` |
| `PHOTO3D_KEY_PASSWORD` | the key password |

If the secrets are missing the build still runs, signs with the debug key, and
the workflow prints a warning. When the keystore is present but the APK is not
signed with `CN=Photo3D`, the workflow fails on purpose. Check locally with:

```bash
apksigner verify --print-certs app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

## Files

| Path | What it does |
| --- | --- |
| `app/src/main/java/com/photo3d/app/ui/Photo3DScreen.kt` | Compose UI: home, photos, exports |
| `app/src/main/java/com/photo3d/app/ui/ToolsPanel.kt` | Collapsible tools panel: sculpt, material, casting, export |
| `app/src/main/java/com/photo3d/app/render/GlViewer.kt` | OpenGL ES 3 viewer, orbit camera, sculpt brush input, materials |
| `app/src/main/java/com/photo3d/app/sculpt/Sculpt.kt` | Raycast and the six sculpt tools |
| `app/src/main/java/com/photo3d/app/mesh/Mesh.kt`, `MeshOps.kt` | Mesh data, weld, watertight, hollow, plinth, scale |
| `app/src/main/java/com/photo3d/app/io/ModelLoader.kt` | GLB, OBJ, STL reader and offline sample |
| `app/src/main/java/com/photo3d/app/export/Exporter.kt`, `Blueprint.kt` | STL, OBJ+MTL, GLB writers and the blueprint sheet |
| `app/src/main/java/com/photo3d/app/net/GeneratorClient.kt` | Calls the generation server |
| `server/server.py` | Hunyuan3D 2.1 / TRELLIS.2 API server |

## Credits

- Hunyuan3D 2.1 - Tencent Hunyuan (Hunyuan3D 2.1 Community License).
- TRELLIS.2 - Microsoft (MIT).
- fal.ai - hosted inference (optional).
- xinference - self-hosted inference (optional).
