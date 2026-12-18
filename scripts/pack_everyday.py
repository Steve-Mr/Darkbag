#!/usr/bin/env python3
"""Pack the frozen Everyday v1 F-Log2/Rec.2020 → sRGB calibration as RGB16_UNORM.

Usage: python3 scripts/pack_everyday.py Everyday_FLog2_64.cube [--check]
No Python interpreter or external .cube is needed at Android build time.
Calibration: Darkbag contributors, derived from spektrafilm by Andrea Volpato,
https://github.com/andreavolpato/spektrafilm (CC BY-SA 4.0). See assets/film/CHANGELOG.txt.
"""

import argparse
from array import array
from hashlib import sha256
from pathlib import Path
import sys


SOURCE_SHA256 = '23b44df45cc064b7e1e4454d41c68b6f8408849a0c718bc15563bcfc54b31622'
OUTPUT = Path(__file__).resolve().parents[1] / 'app/src/main/cpp/color/everyday-v1.rgb16le'


def pack(source: bytes) -> bytes:
    if sha256(source).hexdigest() != SOURCE_SHA256:
        raise ValueError('Unexpected calibration. Use the original Everyday v1 .cube; version new looks separately.')
    samples = array('H')
    for line in source.splitlines():
        if line.startswith(b'#') or line == b'LUT_3D_SIZE 64':
            continue
        channels = line.split()
        if len(channels) != 3:
            raise ValueError('Expected exactly three channels per lattice node')
        for channel in channels:
            value = float(channel)
            if not 0 <= value <= 1:
                raise ValueError('Everyday output outside the unit interval')
            samples.append(round(value * 65535))
    if samples.itemsize != 2 or len(samples) != 64 ** 3 * 3:
        raise ValueError('Expected 64³ RGB16 nodes')
    if sys.byteorder != 'little':
        samples.byteswap()
    return samples.tobytes()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('cube', type=Path)
    parser.add_argument('--check', action='store_true', help='verify the checked-in binary without writing it')
    args = parser.parse_args()
    payload = pack(args.cube.read_bytes())
    if args.check:
        if OUTPUT.read_bytes() != payload:
            raise SystemExit('Everyday v1 binary does not match its source')
    else:
        OUTPUT.write_bytes(payload)
    print(f'{OUTPUT.name}: {len(payload)} bytes, SHA256 {sha256(payload).hexdigest()}')
