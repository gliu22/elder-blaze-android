#!/usr/bin/env python3
"""Convert Elder Blaze .RX2 and .V10 images to PNG, and unpack "D1" data files.

Usage: rx2_v10_to_png.py <GRP folder> <output folder>

Writes  <out>/rx2/<NAME>_<frame>.png   one PNG per RX2 frame
        <out>/v10/<NAME>_<frame>.png   one PNG per V10 frame
        <out>/data/<NAME>.bin          unpacked D1 data files

Formats, read from the loader code in E_Blaze1.exe (addresses are for the
version 1.00 exe):

.RX2 image file (loader at 0x4492xx, frame decoder at 0x449680)
  optional palette block: 'P', u8 first, u8 last, RGB triplets
  'R2'
  u16  number of frames
  per frame:
      u32  size of the frame data
      u16  width
      u16  height
      u16  transparent colour index, 0xFFFF = none
      frame data, which decodes to width*height 8-bit pixels:
        first byte is a pixel and becomes "last"
        then, per byte c:
          10..245   a pixel; becomes "last"
          1..9      repeat "last" c times
          0, n      repeat "last" n times (u8)
          0xFE, n   repeat "last" n times (u16)
          0xFF, n   repeat "last" n times (u32)
          0xFD, n   repeat the previous two pixels n times; another
                    0xFD, n may follow to extend the repeat
          0xFC      nibble mode: each following byte gives two pixels,
                    last + high nibble and last + low nibble, until a
                    0xFF byte; "last" becomes the final pixel written
  Colours come from WR2_PDAT.WPP unless the file has its own 'P' block.

.V10 image file (loader at 0x44c1d0, group reader at 0x445c00,
drawing at 0x445c80)
  'V1'
  u16  number of groups
  per group:
      u16  number of frames
      256 x u16 palette, RGB555
      per frame: u16 width, u16 height, u32 size, frame data
  frame data is one stream over the whole image, rows joined end to end:
      [transparent count] [pixel count] [that many palette indexes] ...
      a count byte of 0xFF means "add 255 and read another byte";
      a pixel count of 0 ends the frame.

"D1" packed file (unpacker at 0x455e00). GA.RX2, GB.RX2, GD.RX2, VX.RX2
and NPC.DIO use this. They are data tables, not images.
  0    'D1'
  2    3-byte tag ('EB1' or 'dat')
  5    u32  unpacked size
  9    u8   block length B
  10   u32  length of the packed stream in bytes
  14   256-byte symbol table
  270  packed stream, read as bits, high bit first:
         3 bits n
         n == 0: 8 bits v, output v repeated B times
         else:   B values of n+1 bits each, output table[value]
"""
import os, struct, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from v8_to_png import read_wpp, write_png


def unpack_d1(d):
    raw = struct.unpack_from('<I', d, 5)[0]; B = d[9]
    clen = struct.unpack_from('<I', d, 10)[0]
    table = d[14:270]; s = d[270:] + b'\0\0'
    out = bytearray(); bp = 0; bo = 0

    def bits(n):
        nonlocal bp, bo
        al = (s[bp] << bo) & 0xFF; bo += n
        if bo >= 8:
            bo -= 8; bp += 1
            return (s[bp] >> (8 - bo)) | (al >> (8 - n))
        return al >> (8 - n)

    while clen > bp:
        n = bits(3)
        if n == 0:
            out += bytes([bits(8)]) * B
        else:
            for _ in range(B):
                out.append(table[bits(n + 1)])
    return bytes(out[:raw])


def read_rx2(d):
    pal = None; p = 0
    if d[:1] == b'P':
        first, last = d[1], d[2]
        pal = (first, last, d[3:3 + (last - first + 1) * 3])
        p = 3 + (last - first + 1) * 3
    if d[p:p + 2] != b'R2':
        raise ValueError('not an RX2 image')
    count = struct.unpack_from('<H', d, p + 2)[0]; p += 4; frames = []
    for _ in range(count):
        size, w, h, key = struct.unpack_from('<IHHH', d, p); p += 10
        frames.append((w, h, key, d[p:p + size])); p += size
    return pal, frames


def decode_rx2_frame(src, npix):
    if not src:
        return bytes(npix)
    size = len(src); last = src[0]; out = bytearray([last]); i = 1
    while i < size:
        c = src[i]; i += 1; n = 0
        if 10 <= c <= 245:
            last = c; out.append(c); continue
        if c == 0:
            n = src[i]; i += 1
        elif c < 10:
            n = c
        elif c == 0xFF:
            n = struct.unpack_from('<I', src, i)[0]; i += 4
        elif c == 0xFE:
            n = struct.unpack_from('<H', src, i)[0]; i += 2
        elif c == 0xFD:
            pair = bytes(out[-2:])
            while True:
                out += pair * src[i]; i += 1
                if i < size and src[i] == 0xFD:
                    i += 1; continue
                break
        elif c == 0xFC:
            while True:
                b = src[i]; i += 1
                out.append((last + (b >> 4)) & 0xFF)
                out.append((last + (b & 15)) & 0xFF)
                if src[i] == 0xFF:
                    break
            last = out[-1]; i += 1
        out += bytes([last]) * n
    # one frame in MESBOX.RX2 stops 256 pixels short; pad it
    return bytes(out[:npix]) + bytes(max(0, npix - len(out)))


def read_v10(d):
    if d[:2] != b'V1':
        raise ValueError('not a V10 image')
    groups = []; p = 4
    for _ in range(struct.unpack_from('<H', d, 2)[0]):
        nf = struct.unpack_from('<H', d, p)[0]; p += 2
        pal = struct.unpack_from('<256H', d, p); p += 512; frames = []
        for _ in range(nf):
            w, h, size = struct.unpack_from('<HHI', d, p); p += 8
            frames.append((w, h, d[p:p + size])); p += size
        groups.append((pal, frames))
    return groups


def decode_v10_frame(w, h, src, pal):
    n = w * h; out = bytearray(n * 4); pos = 0; i = 0; size = len(src)
    lut = [bytes(((c >> 10 & 31) * 255 // 31, (c >> 5 & 31) * 255 // 31,
                  (c & 31) * 255 // 31, 255)) for c in pal]
    while i < size:
        b = src[i]; i += 1
        if i >= size:
            break
        while b == 0xFF:
            pos += 255; b = src[i]; i += 1
        pos += b
        b = src[i]; i += 1
        if b == 0:
            break
        run = 0
        while b == 0xFF:
            run += 255; b = src[i]; i += 1
        run += b
        for k in range(run):
            if pos + k < n:
                out[(pos + k) * 4:(pos + k) * 4 + 4] = lut[src[i + k]]
        i += run; pos += run
    return bytes(out)


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    src, dst = sys.argv[1:]
    for sub in ('rx2', 'v10', 'data'):
        os.makedirs(os.path.join(dst, sub), exist_ok=True)
    base = read_wpp(os.path.join(src, 'WR2_PDAT.WPP'))
    for name in sorted(os.listdir(src)):
        stem, ext = os.path.splitext(name); ext = ext.upper()
        if ext not in ('.RX2', '.V10', '.DIO'):
            continue
        d = open(os.path.join(src, name), 'rb').read()
        if d[:2] == b'D1':
            d = unpack_d1(d)
            if d[:2] != b'R2' and d[:1] != b'P':
                open(os.path.join(dst, 'data', stem + '.bin'), 'wb').write(d)
                print('%-13s data, %d bytes' % (name, len(d)))
                continue
        if ext == '.V10':
            n = 0
            for pal, frames in read_v10(d):
                for w, h, data in frames:
                    write_png(os.path.join(dst, 'v10', '%s_%02d.png' % (stem, n)),
                              w, h, decode_v10_frame(w, h, data, pal))
                    n += 1
            print('%-13s %3d frames' % (name, n))
        else:
            own, frames = read_rx2(d)
            pal = list(base)
            if own:
                for k in range(own[0], own[1] + 1):
                    pal[k] = tuple(own[2][(k - own[0]) * 3:(k - own[0]) * 3 + 3])
            for n, (w, h, key, data) in enumerate(frames):
                pix = decode_rx2_frame(data, w * h)
                rgba = bytearray(w * h * 4)
                for k, c in enumerate(pix):
                    if c != key:
                        rgba[k * 4:k * 4 + 4] = bytes(pal[c]) + b'\xff'
                write_png(os.path.join(dst, 'rx2', '%s_%02d.png' % (stem, n)), w, h, bytes(rgba))
            print('%-13s %3d frames' % (name, len(frames)))


if __name__ == '__main__':
    main()
