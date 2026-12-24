#!/usr/bin/env python3
"""Convert the game's sound effects to plain 16-bit WAV for Android.

Usage: convert_sounds.py <game SE folder> <output folder>

The originals are WAV files in Microsoft ADPCM (4 bits per sample, mono,
11 or 22 kHz), which Android does not reliably play. This decodes them and
writes se01.wav ... as ordinary PCM.
"""
import os, struct, sys

ADAPT = [230, 230, 230, 230, 307, 409, 512, 614, 768, 614, 512, 409, 307, 230, 230, 230]


def chunks(d):
    p = 12
    while p + 8 <= len(d):
        tag, size = d[p:p + 4], struct.unpack_from('<I', d, p + 4)[0]
        yield tag, d[p + 8:p + 8 + size]
        p += 8 + size + (size & 1)


def decode(d):
    fmt = data = None
    for tag, body in chunks(d):
        if tag == b'fmt ':
            fmt = body
        elif tag == b'data':
            data = body
    tag, channels, rate, _, align, bits = struct.unpack_from('<HHIIHH', fmt, 0)
    if tag == 1 and bits == 16:
        return rate, channels, data
    if tag != 2 or channels != 1:
        raise ValueError('unsupported WAV format %d, %d channels' % (tag, channels))
    ncoef = struct.unpack_from('<H', fmt, 20)[0]
    coef = [struct.unpack_from('<hh', fmt, 22 + 4 * i) for i in range(ncoef)]
    out = []

    def clamp(v):
        return -32768 if v < -32768 else 32767 if v > 32767 else v

    for b in range(0, len(data) - 6, align):
        block = data[b:b + align]
        c1, c2 = coef[block[0]]
        delta, s1, s2 = struct.unpack_from('<hhh', block, 1)
        out += [s2, s1]
        for byte in block[7:]:
            for nib in (byte >> 4, byte & 15):
                pred = int((s1 * c1 + s2 * c2) / 256)
                s = clamp(pred + (nib - 16 if nib >= 8 else nib) * delta)
                s2, s1 = s1, s
                out.append(s)
                delta = max(16, (ADAPT[nib] * delta) >> 8)
    return rate, 1, struct.pack('<%dh' % len(out), *out)


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    src, dst = sys.argv[1:]
    os.makedirs(dst, exist_ok=True)
    names = []
    for name in sorted(os.listdir(src)):
        if not name.upper().endswith('.WAV'):
            continue
        rate, channels, pcm = decode(open(os.path.join(src, name), 'rb').read())
        out = os.path.splitext(name)[0].lower()
        head = (b'RIFF' + struct.pack('<I', 36 + len(pcm)) + b'WAVEfmt '
                + struct.pack('<IHHIIHH', 16, 1, channels, rate, rate * channels * 2, channels * 2, 16)
                + b'data' + struct.pack('<I', len(pcm)))
        open(os.path.join(dst, out + '.wav'), 'wb').write(head + pcm)
        names.append((out, len(pcm) / 2 / channels / rate))
    return names


if __name__ == '__main__':
    for n, secs in main():
        print('%s %.2fs' % (n, secs))
