"""
Photo3D generation server.

Turns 1 to 4 photos into a real closed 3D mesh (GLB) with Hunyuan3D 2.1 or
TRELLIS.2. The phone sends the photos here; this server keeps the API key and
returns the GLB file.

Two ways to run the model:

  A) Hosted API (fal.ai) -- easiest. Set FAL_KEY and start the server:
         pip install -r requirements.txt
         export FAL_KEY=...
         uvicorn server:app --host 0.0.0.0 --port 8000

     Engines:
       hunyuan3d -> fal-ai/hunyuan3d-v21   (Hunyuan3D 2.1, untextured mesh, $0.30)
       trellis2  -> fal-ai/trellis-2       (TRELLIS.2, remeshed, $0.25-$0.35)

  B) Your own GPU server running Hunyuan3D 2.1 -- no per-call cost. Set:
         export LOCAL_GEN_URL=http://127.0.0.1:9997/v1/meshes/generations
         export LOCAL_GEN_MODEL=hunyuan-shape
     This uses the xinference API (POST multipart "model" + "image",
     response body = GLB bytes):
         pip install "xinference[all]"
         xinference launch --model-name hunyuan3d-2.1 --model-type image_to_mesh
     The official Hunyuan3D-2.1 repository can also be wrapped behind the same
     endpoint; see server/README.md.

Endpoints:
  GET  /health    -> {"ok": true, "engine_default": ...}
  POST /generate  -> multipart form: engine, views, front/back/left/right files
                     returns model/gltf-binary (GLB bytes)
"""

import base64
import os

import httpx
from fastapi import FastAPI, File, Form, UploadFile
from fastapi.responses import JSONResponse, Response

app = FastAPI(title="Photo3D generator", version="2.0.0")

FAL_KEY = os.environ.get("FAL_KEY", "").strip()
LOCAL_GEN_URL = os.environ.get("LOCAL_GEN_URL", "").strip()
LOCAL_GEN_MODEL = os.environ.get("LOCAL_GEN_MODEL", "hunyuan-shape").strip()
DEFAULT_ENGINE = os.environ.get("DEFAULT_ENGINE", "hunyuan3d").strip()

FAL_ENDPOINTS = {
    "hunyuan3d": "fal-ai/hunyuan3d-v21",
    "trellis2": "fal-ai/trellis-2",
}


def engine_default() -> str:
    if LOCAL_GEN_URL:
        return "hunyuan3d"
    if FAL_KEY:
        return DEFAULT_ENGINE
    return "none"


@app.get("/health")
def health():
    return {
        "ok": True,
        "engine_default": engine_default(),
        "fal": bool(FAL_KEY),
        "local": bool(LOCAL_GEN_URL),
    }


def _pick_primary(files: dict) -> bytes:
    # The front photo drives the shape. Back/left/right are accepted and kept for
    # providers that support multi-view input; Hunyuan3D 2.1 and TRELLIS.2 here
    # take the clearest single view as the main condition.
    for name in ("front", "back", "left", "right"):
        data = files.get(name)
        if data:
            return data
    raise ValueError("Send at least the front photo.")


async def _fal_generate(engine: str, image_bytes: bytes) -> bytes:
    import fal_client

    endpoint = FAL_ENDPOINTS.get(engine)
    if not endpoint:
        raise ValueError(f"Unknown engine '{engine}'. Use hunyuan3d or trellis2.")

    # Upload the main photo to fal storage so the model gets a URL.
    image_url = fal_client.upload(image_bytes, "image/jpeg")

    if engine == "trellis2":
        arguments = {
            "image_url": image_url,
            "resolution": "1024",
            "decimation_target": 150000,  # friendly for phones and sculpting
            "remesh": True,
            "texture_size": "1024",
        }
    else:
        arguments = {
            "input_image_url": image_url,
            "octree_resolution": 256,
            "num_inference_steps": 50,
            "textured_mesh": False,
        }

    result = fal_client.subscribe(endpoint, arguments=arguments, with_logs=False)
    return result


def _download(url: str) -> bytes:
    with httpx.Client(timeout=180.0, follow_redirects=True) as client:
        response = client.get(url)
        response.raise_for_status()
        return response.content


async def _local_generate(image_bytes: bytes) -> bytes:
    with httpx.Client(timeout=300.0) as client:
        response = client.post(
            LOCAL_GEN_URL,
            data={"model": LOCAL_GEN_MODEL, "num_inference_steps": "50"},
            files={"image": ("front.jpg", image_bytes, "image/jpeg")},
        )
        if response.status_code >= 400:
            raise RuntimeError(f"Local generator error {response.status_code}: {response.text[:300]}")
        content = response.content
        content_type = response.headers.get("content-type", "")
        if content_type.startswith("application/json"):
            body = response.json()
            url = (body.get("url") or (body.get("data") or {}).get("url")
                   or (body.get("output") or {}).get("url"))
            if url:
                return _download(url)
            if body.get("glb_base64"):
                return base64.b64decode(body["glb_base64"])
            raise RuntimeError("Local generator returned no GLB.")
        return content


@app.post("/generate")
async def generate(
    engine: str = Form("hunyuan3d"),
    views: str = Form(""),
    front: UploadFile | None = File(None),
    back: UploadFile | None = File(None),
    left: UploadFile | None = File(None),
    right: UploadFile | None = File(None),
):
    files = {}
    for name, upload in (("front", front), ("back", back), ("left", left), ("right", right)):
        if upload is not None:
            data = await upload.read()
            if data:
                files[name] = data
    try:
        primary = _pick_primary(files)
    except ValueError as exc:
        return JSONResponse({"error": str(exc)}, status_code=400)

    try:
        if engine == "trellis2" and FAL_KEY:
            result = await _fal_generate("trellis2", primary)
            url = ((result or {}).get("model_glb") or {}).get("url")
            if not url:
                raise RuntimeError("fal returned no model_glb link.")
            glb = _download(url)
        elif engine == "hunyuan3d" and FAL_KEY:
            result = await _fal_generate("hunyuan3d", primary)
            url = ((result or {}).get("model_glb") or {}).get("url") or ((result or {}).get("model_mesh") or {}).get("url")
            if not url:
                raise RuntimeError("fal returned no model link.")
            glb = _download(url)
        elif LOCAL_GEN_URL:
            glb = await _local_generate(primary)
        else:
            return JSONResponse(
                {"error": "No generator is configured. Set FAL_KEY or LOCAL_GEN_URL on the server."},
                status_code=503,
            )
    except Exception as exc:  # noqa: BLE001 - report the real cause to the phone
        return JSONResponse({"error": f"{type(exc).__name__}: {exc}"}, status_code=502)

    if not glb or len(glb) < 12 or glb[:4] != b"glTF":
        return JSONResponse({"error": "The generator did not return a GLB model."}, status_code=502)

    return Response(
        content=glb,
        media_type="model/gltf-binary",
        headers={"Content-Disposition": 'attachment; filename="photo3d-model.glb"'},
    )
