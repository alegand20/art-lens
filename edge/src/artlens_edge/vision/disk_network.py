"""The network DISK (Tyszkiewicz et al., 2020), which finds the points of a picture and describes them.

The names of the layers are those of the weights file, so they cannot be changed. The empty layers
(`Identity`) keep the numbers of the others.
"""

import torch
import torch.nn.functional as F
from torch import nn

# Numbers that describe each point. One more channel says where the points are.
DESCRIPTION = 128

_DOWN = (3, 16, 32, 64, 64, 64)
_UP = (64, 64, 64, DESCRIPTION + 1)


class Disk(nn.Module):
    """RGB pictures between 0 and 1, sides multiple of 16 -> 129 values for every pixel."""

    def __init__(self) -> None:
        super().__init__()
        self.model = nn.Module()
        self.model.unet = _Unet()

    def forward(self, pictures: torch.Tensor) -> torch.Tensor:
        return self.model.unet(pictures)


class _Unet(nn.Module):
    def __init__(self) -> None:
        super().__init__()
        self.path_down = nn.ModuleList(
            nn.Sequential(nn.AvgPool2d(2) if n else nn.Identity(), _block(_DOWN[n], _DOWN[n + 1], first=n == 0))
            for n in range(5)
        )
        # Every step up also receives the result of the step down of the same size.
        below = (_DOWN[5], *_UP)
        self.path_up = nn.ModuleList(_Up(below[n] + _DOWN[4 - n], _UP[n]) for n in range(4))

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        steps = []
        for down in self.path_down:
            x = down(x)
            steps.append(x)
        for up, same_size in zip(self.path_up, reversed(steps[:-1]), strict=True):
            x = up(x, same_size)
        return x


class _Up(nn.Module):
    def __init__(self, inputs: int, outputs: int) -> None:
        super().__init__()
        self.conv = _block(inputs, outputs)

    def forward(self, x: torch.Tensor, same_size: torch.Tensor) -> torch.Tensor:
        larger = F.interpolate(x, scale_factor=2, mode="bilinear", align_corners=False)
        return self.conv(torch.cat([larger, same_size], dim=1))


def _block(inputs: int, outputs: int, first: bool = False) -> nn.Sequential:
    return nn.Sequential(
        nn.Identity() if first else nn.InstanceNorm2d(inputs),
        nn.Identity() if first else nn.PReLU(inputs),
        nn.Identity(),
        nn.Conv2d(inputs, outputs, kernel_size=5, padding=2),
    )
