#!/usr/bin/env python3
"""
export_shap_e.py - Export OpenAI Shap-E (image conditional) to one ONNX graph.

Usage:
    pip install torch onnx onnxruntime shap_e
    python scripts/export_shap_e.py --checkpoint shap_e.pt --output shap_e_fp32.onnx --opset 14

What the app expects inside shap_e_int8.onnx:
    input   image      float32 [1, 3, 256, 256]   centre crop, values in [-1, 1]
    output  vertices   float32 [1, N, 3]          N between 4 and 50,000
    output  faces      int64   [1, F, 3]          zero-based vertex indices
    output  colors     float32 [1, N, 3]          optional, values 0..1

The graph is end-to-end: image encoder -> conditional prior (fixed number of
steps) -> latent decoder -> mesh. ONNX Runtime Mobile runs it on the phone.

IMPORTANT
  * Shap-E is a research model. Its diffusion prior is a loop over many steps.
    This script wraps that loop for a FIXED number of steps (--prior-steps, 16
    by default) so the graph is static and can be quantized and run on a phone.
  * The OEM checkpoints are large. Only the INT8 result goes into the APK
    (assets/models/shap_e_int8.onnx, target under 100 MB).
  * This script was NOT run in the build environment (no torch / no GPU).
    Treat it as a starting point: check output names and shapes with
    scripts/quantize_shap_e.py and a quick onnxruntime run on your PC.
"""
import argparse
import os
import sys


def load_pipeline(checkpoint: str):
    try:
        from shap_e.models.download import load_model
        from shap_e.diffusion.gaussian_diffusion import diffusion_from_config
        from shap_e.util.notebooks import decode_latent_mesh
    except Exception as exc:  # noqa: BLE001
        sys.exit(
            "shap_e is not installed. Run: pip install torch onnx onnxruntime shap_e\n"
            f"Details: {exc}"
        )

    device = "cpu"
    xm = load_model("transmitter", device=device)
    model = load_model("image300M", device=device) if checkpoint in ("", "shap_e") else None
    if model is None:
        # --checkpoint can point to a local .pt created with shap_e.download.
        import torch

        model = load_model("image300M", device=device)
        state = torch.load(checkpoint, map_location=device)
        if isinstance(state, dict) and "state_dict" in state:
            state = state["state_dict"]
        try:
            model.load_state_dict(state, strict=False)
        except Exception as exc:  # noqa: BLE001
            print(f"warning: could not load checkpoint weights: {exc}")
    diffusion = diffusion_from_config(load_model("diffusion").config)
    return model, diffusion, xm, decode_latent_mesh


class ShapEImageToMesh(object):
    """Torch module that turns one image tensor into vertices, faces and colours."""

    def __init__(self, model, diffusion, xm, decode_latent_mesh, prior_steps: int, guidance: float = 3.0):
        import torch
        import torch.nn as nn

        super().__init__()
        self.torch = torch
        self.model = model
        self.diffusion = diffusion
        self.xm = xm
        self.decode_latent_mesh = decode_latent_mesh
        self.prior_steps = prior_steps
        self.guidance = guidance

    def forward(self, image):
        torch = self.torch
        cond = self.model.encoder(image)
        batch = image.shape[0]
        latent = torch.randn(batch, self.model.latent_ctx, generator=torch.Generator().manual_seed(0))
        # Fixed-step DDIM-style sampling of the conditional prior.
        steps = self.prior_steps
        times = torch.linspace(1.0, 0.0, steps + 1)
        for i in range(steps):
            t = torch.full((batch,), float(times[i]), device=image.device)
            t_prev = float(times[i + 1])
            noise = torch.randn_like(latent)
            pred = self.diffusion.p_mean_variance(
                self.model.prior, latent, t, model_kwargs={"cond_ctx": cond}, clip_denoised=False
            )["mean"]
            latent = torch.sqrt(torch.tensor(max(t_prev, 0.0) / max(float(times[i]), 1e-5))) * pred + \
                torch.sqrt(torch.tensor(1.0 - max(t_prev, 0.0) / max(float(times[i]), 1e-5))) * noise

        latent_dec = self.model.decoder(latent) if hasattr(self.model, "decoder") else latent
        # Decoder returns triplane or latent depending on the Shap-E version.
        # decode_latent_mesh gives vertices, faces and vertex colours.
        meshes = self.decode_latent_mesh(self.xm, self.model.renderer, latent_dec)
        mesh = meshes[0]
        verts = torch.as_tensor(mesh.verts, dtype=torch.float32).unsqueeze(0)
        faces = torch.as_tensor(mesh.faces, dtype=torch.int64).unsqueeze(0)
        try:
            cols = torch.as_tensor(mesh.vertex_colors, dtype=torch.float32)
            if cols.shape[-1] == 4:
                cols = cols[:, :3]
            colors = cols.unsqueeze(0).clamp(0.0, 1.0)
        except Exception:  # noqa: BLE001
            colors = torch.full_like(verts, 0.78)
        return verts, faces, colors


def main():
    parser = argparse.ArgumentParser(description="Export Shap-E image -> mesh to ONNX")
    parser.add_argument("--checkpoint", default="shap_e.pt", help="checkpoint file or 'shap_e'")
    parser.add_argument("--output", default="shap_e_fp32.onnx", help="output ONNX file")
    parser.add_argument("--opset", type=int, default=14)
    parser.add_argument("--prior-steps", type=int, default=16, help="fixed diffusion steps inside the graph")
    parser.add_argument("--guidance", type=float, default=3.0)
    args = parser.parse_args()

    try:
        import torch
        import onnx  # noqa: F401
    except Exception as exc:  # noqa: BLE001
        sys.exit(f"Install torch and onnx first: pip install torch onnx onnxruntime\nDetails: {exc}")

    if not os.path.exists(args.checkpoint) and args.checkpoint not in ("shap_e", ""):
        sys.exit(f"checkpoint not found: {args.checkpoint}")

    model, diffusion, xm, decode_latent_mesh = load_pipeline(args.checkpoint)
    wrapper = ShapEImageToMesh(model, diffusion, xm, decode_latent_mesh, args.prior_steps, args.guidance)
    wrapper.eval()

    dummy = torch.zeros(1, 3, 256, 256, dtype=torch.float32)
    with torch.no_grad():
        torch.onnx.export(
            wrapper,
            dummy,
            args.output,
            input_names=["image"],
            output_names=["vertices", "faces", "colors"],
            opset_version=args.opset,
            dynamic_axes={"vertices": {1: "verts"}, "faces": {1: "faces"}, "colors": {1: "verts"}},
            do_constant_folding=True,
        )
    print(f"Wrote {args.output} ({os.path.getsize(args.output) / 1e6:.1f} MB)")
    print("Next: python scripts/quantize_shap_e.py --input %s --output app/src/main/assets/models/shap_e_int8.onnx" % args.output)


if __name__ == "__main__":
    main()
