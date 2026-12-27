#!/usr/bin/env python3
"""Export DINOv2 Small to ONNX with 8-bit weights, for the benchmark on the phone.

Needs: pip install torch==2.16.0 timm==1.0.32 onnx onnxscript onnxruntime==1.32.0
Usage: python3 tools/export_dinov2.py OUTPUT_FOLDER
The weights are downloaded from Hugging Face. ONNX files are not in Git.
"""

import sys
from pathlib import Path

import timm
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic

SIDE = 224


class Encoder(torch.nn.Module):
    """Returns a vector of length 1, so that a dot product is the cosine similarity."""

    def __init__(self) -> None:
        super().__init__()
        self.model = timm.create_model(
            "vit_small_patch14_dinov2.lvd142m", pretrained=True, num_classes=0, img_size=SIDE
        )
        for block in self.model.blocks:
            block.attn.fused_attn = False

    def forward(self, image: torch.Tensor) -> torch.Tensor:
        return torch.nn.functional.normalize(self.model(image), dim=-1)


def main() -> None:
    output = Path(sys.argv[1])
    output.mkdir(parents=True, exist_ok=True)
    full = output / f"dinov2s_{SIDE}.onnx"
    torch.onnx.export(
        Encoder().eval(), torch.zeros(1, 3, SIDE, SIDE), str(full),
        input_names=["image"], output_names=["embedding"], opset_version=17, dynamo=False,
    )
    quantize_dynamic(
        str(full), str(output / f"dinov2s_{SIDE}_int8.onnx"),
        weight_type=QuantType.QInt8, op_types_to_quantize=["MatMul"], per_channel=True,
    )


if __name__ == "__main__":
    main()
