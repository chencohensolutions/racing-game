"""Paints the sky that lights the game and shows in reflections, as a Radiance .hdr picture.

    python tools/environment/build_sky.py sky.hdr     (needs numpy)
"""
import sys

import numpy as np

W, H = 512, 256
v, u = np.meshgrid((np.arange(H) + .5) / H, (np.arange(W) + .5) / W, indexing="ij")
up = np.cos(v * np.pi)
angle = (u - .5) * 2 * np.pi
side = np.sqrt(1 - up ** 2)
direction = np.stack([np.sin(angle) * side, up, np.cos(angle) * side], -1)


def mix(a, b, t):
    return a + (b - a) * np.clip(t, 0, 1)[..., None]


horizon, top = np.array([.62, .84, 1.0]), np.array([.16, .42, .95])
sky = mix(horizon, top, np.clip(up, 0, 1) ** .6)
grass = mix(np.array([.34, .62, .2]), np.array([.14, .36, .07]), -up * 2)
image = mix(grass, sky, (up + .01) / .02)
# A soft glow around the sun gives shiny toys a round highlight. The sun itself is a separate light.
sun = np.array([.5, .7, -.5])
sun /= np.linalg.norm(sun)
close = np.clip(direction @ sun, 0, 1)
image += np.array([1, .9, .7]) * (close ** 60 * 3 + close ** 6 * .25)[..., None]

top_value = image.max(-1)
mantissa, exponent = np.frexp(top_value)
scale = mantissa * 256 / np.maximum(top_value, 1e-9)
pixels = np.concatenate([image * scale[..., None], (exponent + 128)[..., None]], -1).astype(np.uint8)
with open(sys.argv[1], "wb") as file:
    file.write(f"#?RADIANCE\nFORMAT=32-bit_rle_rgbe\n\n-Y {H} +X {W}\n".encode())
    file.write(pixels.tobytes())
