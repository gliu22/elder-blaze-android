#!/usr/bin/env python3
"""Convert Elder Blaze .V8 sprite files to PNG sprite sheets.

Usage: v8_to_png.py <GRP folder> <output folder> [--frames]
  --frames  also write every frame as its own PNG

File format (worked out from the game's data files):

.V8 file
  0   'v8'
  2   u32  size of the data after decompression
  6   LZSS stream (4096-byte window, write position starts at 0xFEE,
      window pre-filled with zeros; flag byte read low bit first,
      1 = literal byte, 0 = two bytes: 12-bit window position and
      4-bit length, length + 3)

Decompressed data
  0   'V8'
  2   u16  number of frames
  then, per frame:
      u32  size of the row data in bytes
      u16  width
      u16  height
      row data: for each row, u8 byte count, then alternating
      [transparent run length] [opaque run length + that many pixels],
      starting with a transparent run. Runs in a row add up to width.
  The file is zero-padded to a multiple of 8 bytes.

Pixels are 8-bit palette indexes.

.WPP palette file
  0   'P'
  1   u8   first palette index (10)
  2   u8   last palette index (245)
  3   RGB triplets for first..last
  WR2_PDAT.WPP is the main palette. Indexes 224-239 are placeholders
  there; SC000-SC003.V8 use them, and each has its own SC00x.WPP with
  those 16 colours filled in.
"""
import os, struct, sys, zlib


def lzss(src, pos, outlen):
    buf = bytearray(4096); r = 0xFEE; out = bytearray(); i = pos; n = len(src)
    while i < n and len(out) < outlen:
        flags = src[i]; i += 1
        for b in range(8):
            if i >= n or len(out) >= outlen:
                break
            if flags >> b & 1:
                c = src[i]; i += 1
                out.append(c); buf[r] = c; r = (r + 1) & 0xFFF
            else:
                lo, hi = src[i], src[i + 1]; i += 2
                p = lo | ((hi & 0xF0) << 4)
                for k in range((hi & 0x0F) + 3):
                    c = buf[(p + k) & 0xFFF]
                    out.append(c); buf[r] = c; r = (r + 1) & 0xFFF
    return bytes(out)


def read_v8(path):
    d = open(path, 'rb').read()
    if d[:2] != b'v8':
        raise ValueError('not a v8 file')
    n = struct.unpack_from('<I', d, 2)[0]
    o = lzss(d, 6, n)
    if len(o) != n or o[:2] != b'V8':
        raise ValueError('bad v8 data')
    count = struct.unpack_from('<H', o, 2)[0]; p = 4; frames = []
    for _ in range(count):
        size, w, h = struct.unpack_from('<IHH', o, p); p += 8; end = p + size
        pix = bytearray(w * h); mask = bytearray(w * h)
        for y in range(h):
            row_end = p + 1 + o[p]; q = p + 1; x = 0; opaque = False
            while q < row_end:
                c = o[q]; q += 1
                if opaque:
                    pix[y * w + x:y * w + x + c] = o[q:q + c]
                    mask[y * w + x:y * w + x + c] = b'\xff' * c
                    q += c
                x += c; opaque = not opaque
            if x != w or q != row_end:
                raise ValueError('bad row')
            p = row_end
        if p != end:
            raise ValueError('bad frame size')
        frames.append((w, h, bytes(pix), bytes(mask)))
    return frames


def read_wpp(path):
    d = open(path, 'rb').read()
    if d[:1] != b'P':
        raise ValueError('not a WPP palette')
    first, last = d[1], d[2]
    pal = [(255, 0, 255)] * 256
    for i in range(first, last + 1):
        o = 3 + (i - first) * 3
        pal[i] = tuple(d[o:o + 3])
    return pal


def write_png(path, w, h, rgba):
    def chunk(t, data):
        c = t + data
        return struct.pack('>I', len(data)) + c + struct.pack('>I', zlib.crc32(c))
    raw = b''.join(b'\0' + rgba[y * w * 4:(y + 1) * w * 4] for y in range(h))
    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0))
                + chunk(b'IDAT', zlib.compress(raw, 6)) + chunk(b'IEND', b''))


def frame_rgba(frame, lut):
    w, h, pix, mask = frame
    out = bytearray(w * h * 4)
    for i in range(w * h):
        if mask[i]:
            out[i * 4:i * 4 + 4] = lut[pix[i]]
    return out


def sheet(frames, lut, cols=16):
    if not frames:
        return 1, 1, bytes(4)
    cw = max(f[0] for f in frames) or 1; ch = max(f[1] for f in frames) or 1
    cols = min(cols, len(frames)); rows = (len(frames) + cols - 1) // cols
    W, H = cw * cols, ch * rows
    out = bytearray(W * H * 4)
    for n, f in enumerate(frames):
        w, h = f[0], f[1]; px = frame_rgba(f, lut)
        ox, oy = (n % cols) * cw, (n // cols) * ch
        for y in range(h):
            o = ((oy + y) * W + ox) * 4
            out[o:o + w * 4] = px[y * w * 4:(y + 1) * w * 4]
    return W, H, bytes(out)


def main():
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    if len(args) != 2:
        sys.exit(__doc__)
    src, dst = args; each = '--frames' in sys.argv
    base = [bytes(c) + b'\xff' for c in read_wpp(os.path.join(src, 'WR2_PDAT.WPP'))]
    os.makedirs(dst, exist_ok=True)
    total = 0
    for name in sorted(os.listdir(src)):
        if not name.upper().endswith('.V8'):
            continue
        frames = read_v8(os.path.join(src, name)); total += len(frames)
        stem = os.path.splitext(name)[0]
        own = os.path.join(src, stem + '.WPP')
        lut = [bytes(c) + b'\xff' for c in read_wpp(own)] if os.path.exists(own) else base
        W, H, data = sheet(frames, lut)
        write_png(os.path.join(dst, stem + '.png'), W, H, data)
        if each:
            d = os.path.join(dst, stem); os.makedirs(d, exist_ok=True)
            for n, f in enumerate(frames):
                if f[0] and f[1]:
                    write_png(os.path.join(d, '%04d.png' % n), f[0], f[1], bytes(frame_rgba(f, lut)))
        print('%-14s %4d frames -> %dx%d' % (name, len(frames), W, H))
    print('done:', total, 'frames')


if __name__ == '__main__':
    main()
