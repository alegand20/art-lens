# Model files

The node reads this folder at start, checks the SHA-256 of the files it uses and does not start if one is different.

| File | Size | Use | How it gets here |
|---|---|---|---|
| `dinov2s_224_int8.onnx` | 23 MB | Embeddings for the phone, recipe `dinov2s-224-v1` of [`openapi.yaml`](../../contracts/openapi.yaml) | It is part of the project |
| `megaloc.safetensors` | 915 MB | Recognition on the edge | `docker compose run --rm --build get-models` |
| `lightglue_disk.safetensors` | 54 MB | Second look at the best artworks, only with a graphics card | The same command |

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

## `lightglue_disk.safetensors`

Downloaded in the same way from [Hugging Face](https://huggingface.co/ETH-CVG/lightglue_disk), not changed.

Origin: [LightGlue](https://github.com/cvg/LightGlue) by Philipp Lindenberger, Paul-Edouard Sarlin and Marc Pollefeys,
with the points of [DISK](https://github.com/cvlab-epfl/disk) by Michał Tyszkiewicz, Pascal Fua and Eduard Trulls.
Both have the Apache License 2.0.
