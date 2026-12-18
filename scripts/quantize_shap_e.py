#!/usr/bin/env python3
"""
quantize_shap_e.py - Quantize Shap-E ONNX to INT8 for ONNX Runtime Mobile.

Usage (dynamic quantization, default):
    python scripts/quantize_shap_e.py \
        --input shap_e_fp32.onnx \
        --output app/src/main/assets/models/shap_e_int8.onnx \
        --quantize_mode dynamic --weight_type QInt8 --per_channel True

Usage (static quantization with calibration data, if dynamic is over 100 MB):
    python scripts/quantize_shap_e.py \
        --input shap_e_fp32.onnx \
        --output app/src/main/assets/models/shap_e_int8.onnx \
        --quantize_mode static --calibration_dir calibration_images

The script checks the result size. The APK target is under 150 MB, so the
model must be under 100 MB (about 75-85 MB for Shap-E FP32 ~300 MB).
"""
import argparse
import os
import sys

TARGET_MB = 100.0


def make_calibration_reader(onnx_model, calibration_dir):
    from onnxruntime.quantization import CalibrationDataReader
    import numpy as np

    class Reader(CalibrationDataReader):
        def __init__(self):
            self.items = []
            files = []
            if calibration_dir and os.path.isdir(calibration_dir):
                files = sorted(f for f in os.listdir(calibration_dir) if f.lower().endswith((".jpg", ".jpeg", ".png", ".npy")))
            self.files = files
            self.index = 0
            self.input_name = onnx_model.graph.input[0].name

        def _load(self, path):
            import numpy as np

            if path.endswith(".npy"):
                arr = np.load(path).astype(np.float32)
                if arr.ndim == 3:
                    arr = arr[None, ...]
                return arr
            try:
                from PIL import Image
            except Exception as exc:  # noqa: BLE001
                sys.exit(f"Static calibration needs Pillow: pip install pillow ({exc})")
            img = Image.open(path).convert("RGB").resize((256, 256))
            arr = np.asarray(img, dtype=np.float32) / 127.5 - 1.0
            return np.transpose(arr, (2, 0, 1))[None, ...]

        def get_next(self):
            if self.index >= len(self.files):
                return None
            path = os.path.join(calibration_dir, self.files[self.index])
            self.index += 1
            return {self.input_name: self._load(path)}

    return Reader()


def main():
    parser = argparse.ArgumentParser(description="INT8 quantization for Shap-E ONNX")
    parser.add_argument("--input", required=True, help="FP32 ONNX file")
    parser.add_argument("--output", required=True, help="INT8 ONNX file to write")
    parser.add_argument("--quantize_mode", choices=["dynamic", "static"], default="dynamic")
    parser.add_argument("--weight_type", choices=["QInt8", "QUInt8"], default="QInt8")
    parser.add_argument("--per_channel", type=str, default="True", help="True or False")
    parser.add_argument("--opset", type=int, default=14)
    parser.add_argument("--calibration_dir", default="", help="folder with up to 100 sample .jpg/.npy files")
    args = parser.parse_args()

    try:
        import onnx
        from onnxruntime.quantization import QuantType
        from onnxruntime.quantization.quantize import quantize_dynamic, quantize_static
    except Exception as exc:  # noqa: BLE001
        sys.exit(f"Install first: pip install onnx onnxruntime\nDetails: {exc}")

    if not os.path.exists(args.input):
        sys.exit(f"input not found: {args.input}")
    per_channel = args.per_channel.strip().lower() in ("1", "true", "yes")
    weight_type = QuantType.QInt8 if args.weight_type == "QInt8" else QuantType.QUInt8

    model = onnx.load(args.input)
    onnx.checker.check_model(model)
    os.makedirs(os.path.dirname(os.path.abspath(args.output)), exist_ok=True)

    if args.quantize_mode == "dynamic":
        quantize_dynamic(
            model_input=args.input,
            model_output=args.output,
            weight_type=weight_type,
            per_channel=per_channel,
            optimize_model=True,
        )
    else:
        if not args.calibration_dir or not os.path.isdir(args.calibration_dir):
            sys.exit("Static mode needs --calibration_dir with 100 sample images.")
        reader = make_calibration_reader(model, args.calibration_dir)
        quantize_static(
            model_input=args.input,
            model_output=args.output,
            calibration_data_reader=reader,
            quant_format=onnxruntime.quantization.QuantFormat.QDQ if False else None,
            per_channel=per_channel,
            activation_type=QuantType.QUInt8 if args.weight_type != "QInt8" else QuantType.QInt8,
            weight_type=weight_type,
        )

    out_mb = os.path.getsize(args.output) / 1e6
    print(f"INT8 model: {args.output} ({out_mb:.1f} MB)")
    if out_mb > TARGET_MB:
        print(f"WARNING: {out_mb:.1f} MB is over {TARGET_MB:.0f} MB. Use --quantize_mode static with 100 calibration images.")
        sys.exit(2)
    print("OK. Copy it to app/src/main/assets/models/shap_e_int8.onnx and rebuild the app.")


if __name__ == "__main__":
    main()
