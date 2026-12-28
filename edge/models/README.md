# Model files

The node reads this folder at start. The files are part of the project: nothing has to be copied by hand.

| File | Size | Use |
|---|---|---|
| `dinov2s_224_int8.onnx` | 23 MB | Embeddings for the phone, recipe `dinov2s-224-v1` of [`openapi.yaml`](../../contracts/openapi.yaml) |

It must be the same file used by the app: the node checks its SHA-256, written in the contract, and does not
start if it is different. A different file needs a new version of the recipe, agreed with the app.

Origin: [DINOv2](https://github.com/facebookresearch/dinov2) ViT-S/14 by Meta, [Apache License 2.0](LICENSE-dinov2.txt).
Changed by us: converted to ONNX for 224 x 224 pixels, output scaled to length 1, weights reduced to 8 bits.

`.gitignore` excludes `*.onnx`, so a new file is added with `git add -f`.
