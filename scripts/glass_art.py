#!/usr/bin/env python3
"""Recreate Audnext's two original abstract wave wallpapers. Requires numpy and Pillow."""
from pathlib import Path

import numpy as np
from PIL import Image

RES = Path(__file__).resolve().parents[1] / "mobile/src/main/res/drawable-nodpi"
W, H = 1080, 2220


def render(dark):
    x = np.linspace(0, 1, W, dtype=np.float32)[None, :]
    y = np.linspace(0, 1, H, dtype=np.float32)[:, None]
    out = np.empty((H, W, 3), dtype=np.float32)

    def color(values):
        return np.frombuffer(bytes.fromhex(values[dark]), dtype=np.uint8).astype(np.float32)

    def glaze(values, amount):
        out[:] += (color(values) - out) * np.clip(amount, 0, 1)[..., None]

    def glow(px, py, width, height):
        return np.exp(-(((x - px) / width) ** 2 + ((y - py) / height) ** 2))

    def smooth(v):
        v = np.clip(v, 0, 1)
        return v * v * (3 - 2 * v)

    # Above the waves, leave breathing room for the wordmark and the sign-in form.
    out[:] = color(("d7f3f7", "081a29"))
    glaze(("74d3dd", "06486a"), glow(.96, -.06, .65, .33))
    glaze(("999fe2", "352e72"), .52 * glow(-.16, .04, .74, .3))
    glaze(("fff3dc", "0d4440"), .96 * glow(.04, .38, .68, .21))
    glaze(("f7fffe", "0a1b29"), .8 * glow(.6, .37, .48, .23))
    glaze(("71cdd7", "004952"), .83 * glow(.95, .65, .64, .35))
    glaze(("f4bb91", "826782"), .73 * glow(-.04, .58, .45, .14))
    glaze(("5fa2e5", "102751"), smooth((y - .55) / .34))

    def wave(edge, width, tint, body, rim, strength, highlight, soften=.0015):
        # Distances are measured normal to each contour. A narrow reflection and
        # a wider, off-axis caustic sit on opposite sides of its curved shoulder.
        slope = np.gradient(edge[0]) * (H - 1) / (W - 1)
        dist = (y - edge) / (1 + slope**2) ** .5
        u = dist / width
        gate = smooth(.5 + dist / soften)
        shine = .12 + .88 * np.exp(-((x - highlight) / .34) ** 2)
        glaze(tint, strength * np.exp(-((u + .11) / .23) ** 2) * .22)
        glaze(body, strength * gate * (.77 + .23 * smooth(u)))
        glaze(tint, strength * gate * (.3 + .68 * np.exp(-((u - .13) / .32) ** 2)))
        glaze(rim, strength * (.48 + .45 * shine) * gate * np.exp(-((u - .46) / .18) ** 2))
        glaze(rim, (.26 + .6 * shine) * strength * gate * np.exp(-np.maximum(u, 0) * 26))
        glaze(("ffffff", "94f4fc"), strength * shine * .79 * np.exp(-(dist / soften) ** 2))
        glaze(("ffffff", "b9f4ff"), strength * shine * .4 * np.exp(-((u - .052) / .014) ** 2))

    wave(.17 - .16 * x + .055 * np.sin(x * 4.6), .165,
         ("72bacd", "063559"), ("e8ffff", "092938"), ("e7ffff", "26b8c6"), .35, .76, .003)
    wave(.30 - .144 * x + .069 * np.cos(3.95 * x), .17,
         ("7fbedc", "09365a"), ("defffb", "0e182c"), ("ffffff", "117074"), .26, .09, .002)
    wave(.53 + .084 * np.sin(3.91 * x + .65) - .055 * x, .165,
         ("72cecc", "0b4247"), ("f6e4d4", "081736"), ("dffdfd", "57b3ad"), .44, .80, .004)
    wave(.60 + .092 * np.sin(x * 4.63 + .3) - .057 * x, .138,
         ("37bfc1", "006566"), ("4baacd", "09243b"), ("cbfff5", "45f4d9"), .65, .68)
    glaze(("f0faff","3b63a2"), .45 * glow(.93, .632, .165, .12))
    wave(.65 + .084 * np.sin(x * 4.22 + .34) - .067 * x, .109,
         ("0e8eab", "0a3950"), ("19a2bf", "071d34"), ("78f2df", "04b390"), .83, .3)
    glaze(("fceeee", "503774"), .72 * glow(0, .78, .44, .13))
    wave(.726 - .097 * np.cos(x * 4.17 + .61), .135,
         ("75cbe2", "263e69"), ("0582a0", "092040"), ("e5f7fe", "5673b8"), .86, .26)
    glaze(("fcf2e4","11686f"), .62 * glow(.62,.851,.4,.139))
    wave(.91 - .165 * x + .075 * np.sin(x * 4.86 + 1.57), .14,
         ("14949f", "05404c"), ("004f77", "041426"), ("7bf2e3", "1fbaac"), .89, .68)
    wave(1.15 - .43 * x - .12 * np.sin(4.28 * x), .105,
         ("67bdda", "1c3f71"), ("095687", "06152a"), ("e5fffc", "3486ad"), .74, .49)
    glaze(("013064", "04131d"), .68 * smooth((y - .82) / .22))
    glaze(("93ebda", "021e35"), .5 * glow(1, 1, .62, .25))
    noise = np.random.default_rng(890).standard_normal((H, W, 1), dtype=np.float32)
    return Image.fromarray(np.uint8(np.clip(out + noise * .72 + .5, 0, 255)))


if __name__ == "__main__":
    RES.mkdir(exist_ok=True)
    for dark, name in enumerate(("tide_day", "tide_night")):
        render(dark).save(RES / f"{name}.webp", quality=94, method=6)
