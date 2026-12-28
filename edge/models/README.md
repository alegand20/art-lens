# Model files

The node reads this folder at start, checks the SHA-256 of both files and does not start if one is different.

| File | Size | Use | How it gets here |
|---|---|---|---|
| `dinov2s_224_int8.onnx` | 23 MB | Embeddings for the phone, recipe `dinov2s-224-v1` of [`openapi.yaml`](../../contracts/openapi.yaml) | It is part of the project |
| `megaloc.safetensors` | 915 MB | Recognition on the edge | `docker compose run --rm --build get-models` |

## `dinov2s_224_int8.onnx`

It must be the same file used by the app: its SHA-256 is written in the contract. A different file needs a new
version of the recipe, agreed with the app.

Origin: [DINOv2](https://github.com/facebookresearch/dinov2) ViT-S/14 by Meta, [Apache License 2.0](LICENSE-dinov2.txt).
Changed by us: converted to ONNX for 224 x 224 pixels, output scaled to length 1, weights reduced to 8 bits.

`.gitignore` excludes `*.onnx`, so a new file is added with `git add -f`.

## `megaloc.safetensors`

Too big for GitHub, so it is downloaded from [Hugging Face](https://huggingface.co/gberton/MegaLoc), always the same
version. It can also be copied here by hand from another node.

Origin: [MegaLoc](https://github.com/gmberton/MegaLoc) by Gabriele Berton and Carlo Masone,
[MIT License](../src/artlens_edge/vision/LICENSE-megaloc.txt), not changed.
