# Photo3D server

The phone app calls this small server to generate a real 3D model (GLB) from
photos. The server uses **Hunyuan3D 2.1** or **TRELLIS.2**. The API key stays on
the server, never on the phone.

## Option A: hosted API (fal.ai), quickest

1. Get a key at https://fal.ai (dashboard -> API keys).
2. Run:

```bash
cd server
python -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt
export FAL_KEY=...
uvicorn server:app --host 0.0.0.0 --port 8000
```

3. In the app, set **Server address** to `http://<your-computer-ip>:8000`
   (for example `http://192.168.1.20:8000`) on the same Wi-Fi.

Engines the server can call:

| App choice | fal endpoint | Notes | Price per model |
| --- | --- | --- | --- |
| Hunyuan3D 2.1 | `fal-ai/hunyuan3d-v21` | untextured closed mesh | about $0.30 |
| TRELLIS.2 | `fal-ai/trellis-2` | remeshed, asks for about 150k vertices | $0.25 - $0.35 |

## Option B: your own GPU with Hunyuan3D 2.1

Use xinference, which serves Hunyuan3D 2.1 as a simple HTTP endpoint:

```bash
pip install "xinference[all]"
xinference launch --model-name hunyuan3d-2.1 --model-type image_to_mesh
# it prints the model UID, for example hunyuan-shape
```

Then start the Photo3D server:

```bash
export LOCAL_GEN_URL=http://127.0.0.1:9997/v1/meshes/generations
export LOCAL_GEN_MODEL=hunyuan-shape
uvicorn server:app --host 0.0.0.0 --port 8000
```

The model runs on your own GPU. There is no per-call cost. The server POSTs
`model` + `image` (multipart) and gets GLB bytes back.

You can also run the official Tencent Hunyuan3D-2.1 repository and put a small
HTTP wrapper in front of it that accepts `image` and returns GLB bytes, then
point `LOCAL_GEN_URL` at that wrapper.

## API

- `GET /health` -> `{"ok": true, "engine_default": "hunyuan3d", "fal": true, "local": false}`
- `POST /generate` (multipart form)
  - `engine`: `hunyuan3d` or `trellis2`
  - `views`: comma list, e.g. `front,back,left,right`
  - files: `front`, and optional `back`, `left`, `right` (JPEG/PNG)
  - response: GLB bytes (`model/gltf-binary`), or `{"error": "..."}` with a 4xx/5xx code

## Photos

One photo (front) is enough. Add back, left and right for a better back shape.
The front photo is the main view for the model; keep the whole subject in frame
on a plain background for the best shape.

## Test without the phone

```bash
curl http://localhost:8000/health
curl -X POST http://localhost:8000/generate \
  -F engine=hunyuan3d -F views=front \
  -F front=@front.jpg -o model.glb
```

## Real server for the public internet

Put the server behind HTTPS (Caddy, Nginx or a tunnel) if phones connect over
mobile data. For home Wi-Fi, plain HTTP on the local network is enough; the app
allows cleartext traffic for this.
