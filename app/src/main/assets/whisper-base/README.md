# Whisper base int8 (multilingual)

Los pesos **no se versionan** en Git porque el decoder supera el límite de 100 MB por archivo de
GitHub. Descárgalos antes de compilar:

```powershell
powershell -ExecutionPolicy Bypass -File tools\download-models.ps1
```

Archivos esperados en esta carpeta:

| Archivo | Bytes | SHA-256 |
|---|---:|---|
| `base-encoder.int8.onnx` | 29.120.534 | `0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11` |
| `base-decoder.int8.onnx` | 130.672.026 | `9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d` |
| `base-tokens.txt` | 816.730 | `b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126` |

Origen: `https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base` (licencia del modelo Whisper de
OpenAI, MIT). El script verifica los hashes después de descargar.
