"""The MegaLoc network, for inference only: a DINOv2 ViT-B/14 followed by an aggregation layer.

Shortened from the code of the authors, https://github.com/gmberton/MegaLoc, MIT License, Copyright (c) 2024
Gabriele Berton, Carlo Masone (full text in LICENSE-megaloc.txt). `_assign` comes from OpenGlue, MIT License.
Paper: https://arxiv.org/abs/2502.17237. The names of the layers are those of the weights file.
"""

import math

import torch
import torch.nn.functional as F
from torch import Tensor, nn

_DIM = 768
_HEADS = 12
_PATCH = 14
# The network was trained on 518 x 518 pixels: 37 x 37 patches.
_TRAINED_GRID = 37


class _LayerScale(nn.Module):
    def __init__(self) -> None:
        super().__init__()
        self.gamma = nn.Parameter(torch.ones(_DIM))

    def forward(self, x: Tensor) -> Tensor:
        return x * self.gamma


class _Attention(nn.Module):
    def __init__(self) -> None:
        super().__init__()
        self.qkv = nn.Linear(_DIM, _DIM * 3)
        self.proj = nn.Linear(_DIM, _DIM)

    def forward(self, x: Tensor) -> Tensor:
        batch, tokens, _ = x.shape
        q, k, v = self.qkv(x).reshape(batch, tokens, 3, _HEADS, _DIM // _HEADS).permute(2, 0, 3, 1, 4)
        x = F.scaled_dot_product_attention(q, k, v)
        return self.proj(x.transpose(1, 2).reshape(batch, tokens, _DIM))


class _Mlp(nn.Module):
    def __init__(self) -> None:
        super().__init__()
        self.fc1 = nn.Linear(_DIM, _DIM * 4)
        self.fc2 = nn.Linear(_DIM * 4, _DIM)

    def forward(self, x: Tensor) -> Tensor:
        return self.fc2(F.gelu(self.fc1(x)))


class _Block(nn.Module):
    def __init__(self) -> None:
        super().__init__()
        self.norm1 = nn.LayerNorm(_DIM, eps=1e-6)
        self.attn = _Attention()
        self.ls1 = _LayerScale()
        self.norm2 = nn.LayerNorm(_DIM, eps=1e-6)
        self.mlp = _Mlp()
        self.ls2 = _LayerScale()

    def forward(self, x: Tensor) -> Tensor:
        x = x + self.ls1(self.attn(self.norm1(x)))
        return x + self.ls2(self.mlp(self.norm2(x)))


class _PatchEmbedding(nn.Module):
    def __init__(self) -> None:
        super().__init__()
        self.proj = nn.Conv2d(3, _DIM, kernel_size=_PATCH, stride=_PATCH)

    def forward(self, x: Tensor) -> Tensor:
        return self.proj(x).flatten(2).transpose(1, 2)


class _Backbone(nn.Module):
    def __init__(self) -> None:
        super().__init__()
        self.patch_embed = _PatchEmbedding()
        self.cls_token = nn.Parameter(torch.zeros(1, 1, _DIM))
        self.pos_embed = nn.Parameter(torch.zeros(1, _TRAINED_GRID**2 + 1, _DIM))
        self.blocks = nn.ModuleList(_Block() for _ in range(12))
        self.norm = nn.LayerNorm(_DIM, eps=1e-6)

    def _positions(self, rows: int, columns: int) -> Tensor:
        """Stretch the learned positions to the size of this picture, as DINOv2 does (also the 0.1)."""
        if rows == columns == _TRAINED_GRID:
            return self.pos_embed
        grid = self.pos_embed[:, 1:].reshape(1, _TRAINED_GRID, _TRAINED_GRID, _DIM).permute(0, 3, 1, 2)
        scale = ((rows + 0.1) / _TRAINED_GRID, (columns + 0.1) / _TRAINED_GRID)
        grid = F.interpolate(grid, scale_factor=scale, mode="bicubic")
        return torch.cat((self.pos_embed[:, :1], grid.flatten(2).transpose(1, 2)), dim=1)

    def forward(self, images: Tensor) -> tuple[Tensor, Tensor]:
        """The features of every patch, as a small picture, and the summary of the whole photo."""
        rows, columns = images.shape[2] // _PATCH, images.shape[3] // _PATCH
        x = torch.cat((self.cls_token.expand(len(images), -1, -1), self.patch_embed(images)), dim=1)
        x = x + self._positions(rows, columns)
        for block in self.blocks:
            x = block(x)
        x = self.norm(x)
        return x[:, 1:].transpose(1, 2).unflatten(2, (rows, columns)), x[:, 0]


def _assign(scores: Tensor, discarded: Tensor) -> Tensor:
    """Share the patches among the clusters (Sinkhorn). One more cluster takes the useless ones."""
    batch, clusters, patches = scores.shape
    scores = torch.cat((scores, discarded.expand(batch, 1, patches)), dim=1)
    norm = -math.log(patches + clusters)
    rows = torch.full((batch, clusters + 1), norm, device=scores.device)
    rows[:, -1] += math.log(patches - clusters)
    columns = torch.full((batch, patches), norm, device=scores.device)
    v = torch.zeros_like(columns)
    for _ in range(3):
        u = rows - torch.logsumexp(scores + v[:, None], dim=2)
        v = columns - torch.logsumexp(scores + u[:, :, None], dim=1)
    return (scores + u[:, :, None] + v[:, None] - norm).exp()[:, :-1]


class _FeatureAggregator(nn.Module):
    def __init__(self, clusters: int = 64, cluster_dim: int = 256, token_dim: int = 256, hidden: int = 512) -> None:
        super().__init__()
        self.token_features = nn.Sequential(nn.Linear(_DIM, hidden), nn.ReLU(), nn.Linear(hidden, token_dim))
        # The second layer is the dropout of the training: it does nothing, but it counts in the names.
        self.cluster_features = nn.Sequential(
            nn.Conv2d(_DIM, hidden, 1), nn.Identity(), nn.ReLU(), nn.Conv2d(hidden, cluster_dim, 1)
        )
        self.score = nn.Sequential(
            nn.Conv2d(_DIM, hidden, 1), nn.Identity(), nn.ReLU(), nn.Conv2d(hidden, clusters, 1)
        )
        self.dust_bin = nn.Parameter(torch.tensor(1.0))

    def forward(self, patches: Tensor, token: Tensor) -> Tensor:
        features = self.cluster_features(patches).flatten(2)
        shares = _assign(self.score(patches).flatten(2), self.dust_bin)
        clusters = F.normalize(features @ shares.transpose(1, 2), dim=1).flatten(1)
        return F.normalize(torch.cat((F.normalize(self.token_features(token), dim=1), clusters), dim=1), dim=1)


class _Aggregator(nn.Module):
    def __init__(self, size: int) -> None:
        super().__init__()
        self.agg = _FeatureAggregator()
        self.linear = nn.Linear(64 * 256 + 256, size)

    def forward(self, patches: Tensor, token: Tensor) -> Tensor:
        return self.linear(self.agg(patches, token))


class MegaLoc(nn.Module):
    """From N x 3 x H x W pictures, with sides multiple of 14, to N x 8448 embeddings of length 1."""

    size = 8448

    def __init__(self) -> None:
        super().__init__()
        self.backbone = _Backbone()
        self.aggregator = _Aggregator(self.size)

    def forward(self, images: Tensor) -> Tensor:
        return F.normalize(self.aggregator(*self.backbone(images)), dim=1)
