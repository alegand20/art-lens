# Model files

The node reads this folder at start. `*.onnx` files are ignored by Git, so copy them here by hand.

| File | Size | Use |
|---|---|---|
| `dinov2s_224_int8.onnx` | 23 MB | Embeddings for the phone, recipe `dinov2s-224-v1` of [`openapi.yaml`](../../contracts/openapi.yaml) |

It must be the same file used by the app: the node checks its SHA-256, written in the contract, and does not
start if it is different.
