Place shap_e_int8.onnx here (INT8 quantized Shap-E, under 100 MB).

The app works without this file: "CREATE FROM 1 PHOTO" then shows a small
demo idea mesh and says the model file is missing.

Build the file on a PC:
  pip install torch onnx onnxruntime shap_e
  python scripts/export_shap_e.py --checkpoint shap_e.pt --output shap_e_fp32.onnx --opset 14
  python scripts/quantize_shap_e.py --input shap_e_fp32.onnx --output app/src/main/assets/models/shap_e_int8.onnx
