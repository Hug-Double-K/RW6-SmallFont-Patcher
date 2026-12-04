#!/usr/bin/env python3
"""
make_lua_bin.py — Lua 파일 하나(lua/main.lua)와 미리보기 그림으로 REDMI Watch 6 용 Lua 워치페이스 .bin 을 만든다.

짜임(이 워치의 워치페이스 파일 형식, Lua 한 개짜리):
  0x000  머리말 0x130 바이트 (표식 · ID · 이름 · 칸 표 · 항목 2개)
  0x130  Lua 덩어리  [내용 길이 3B LE][이름 길이 1B][0 ×16][이름][내용(4바이트 맞춤)]
  끝     미리보기 그림 [0x00, 4, 0, 0][폭 LE16][높이 LE16][압축 길이 LE32][압축 내용]
         압축 내용 = [E0 21 A5 5A][(원본 길이<<4)|4 LE32][한 점 4바이트(B,G,R,A) 단위 RLE]
         RLE: 조절 바이트 c < 0x80 이면 같은 점 c 번(뒤에 점 하나), c >= 0x80 이면 다른 점 c&0x7F 개가 이어짐.

쓰는 법:
  python3 make_lua_bin.py --lua main.lua --preview pv.png --id 687261408 --name "RW6 Font Patcher" -o out.bin
  python3 make_lua_bin.py --decode-preview some.bin -o pv.png     (확인용: bin 의 미리보기를 그림으로)
"""
import argparse, struct, sys

MAGIC = bytes.fromhex("5aa53412")
IMG_MAGIC = bytes.fromhex("e021a55a")
HEAD = 0x130
LUA_NAME = b"lua/main.lua"
W, H = 432, 514


def rle4_encode(px):
    out = bytearray()
    n = len(px) // 4
    i = 0
    lit = []

    def flush():
        while lit:
            chunk = lit[:127]
            del lit[:127]
            out.append(0x80 | len(chunk))
            for j in chunk:
                out.extend(px[j * 4:j * 4 + 4])

    while i < n:
        run = 1
        cur = px[i * 4:i * 4 + 4]
        while run < 127 and i + run < n and px[(i + run) * 4:(i + run) * 4 + 4] == cur:
            run += 1
        if run >= 2:
            flush()
            out.append(run)
            out += cur
            i += run
        else:
            lit.append(i)
            i += 1
    flush()
    return bytes(out)


def rle4_decode(data, n_px):
    out = bytearray()
    o = 0
    while o < len(data) and len(out) < n_px * 4:
        c = data[o]; o += 1
        if c < 0x80:
            out += data[o:o + 4] * c; o += 4
        else:
            k = c & 0x7F
            out += data[o:o + 4 * k]; o += 4 * k
    return bytes(out[:n_px * 4])


def preview_block(png):
    from PIL import Image
    im = Image.open(png).convert("RGBA")
    if im.size != (W, H):
        raise SystemExit("미리보기는 %dx%d 이어야 해요 (지금 %dx%d)" % (W, H, *im.size))
    r, g, b, a = im.split()
    bgra = Image.merge("RGBA", (b, g, r, a)).tobytes()
    cpr = IMG_MAGIC + struct.pack("<I", (len(bgra) << 4) | 4) + rle4_encode(bgra)
    assert rle4_decode(cpr[8:], W * H) == bgra
    return bytes([0, 4, 0, 0]) + struct.pack("<HHI", W, H, len(cpr)) + cpr


def lua_block(src):
    src = src + b"\n" * (-len(src) % 4)
    assert len(src) < (1 << 24)
    return len(src).to_bytes(3, "little") + bytes([len(LUA_NAME)]) + bytes(16) + LUA_NAME + src


def header(face_id, name, lua_len):
    h = bytearray(HEAD)
    h[0:4] = MAGIC
    struct.pack_into("<I", h, 0x10, 0x800)
    struct.pack_into("<I", h, 0x1C, 1)
    pv = HEAD + lua_len
    struct.pack_into("<I", h, 0x20, pv)
    fid = face_id.encode()
    assert fid.isdigit() and len(fid) == 9
    h[0x28:0x28 + 9] = fid
    nb = name.encode()
    assert len(nb) < 0x40
    h[0x68:0x68 + len(nb)] = nb
    struct.pack_into("<I", h, 0xAC, pv)
    # 칸 표 10개: (개수, 자리). 0번 칸 = 화면 항목 1개, 5번 칸 = Lua 파일 1개
    table = [(1, 0x100), (0, 0x110), (0, 0x110), (0, 0x110), (0, 0x110),
             (1, 0x110), (0, 0x120), (0, 0x120), (0, 0x120), (0, 0x120)]
    for i, (n, at) in enumerate(table):
        struct.pack_into("<II", h, 0xB0 + 8 * i, n, at)
    struct.pack_into("<IIII", h, 0x100, 0, 0, 0x120, 0x10)          # 화면 항목 → 0x120 의 16바이트
    struct.pack_into("<IIII", h, 0x110, 0x05000000, 0, HEAD, lua_len)  # Lua 파일
    struct.pack_into("<IIII", h, 0x120, 0x05000000, 0, 0, 0)          # 화면 = Lua
    return bytes(h)


def build(lua_src, png, face_id, name):
    lb = lua_block(lua_src)
    return header(face_id, name, len(lb)) + lb + preview_block(png)


def decode_preview(binfile, out_png):
    from PIL import Image
    d = open(binfile, "rb").read()
    pv = struct.unpack_from("<I", d, 0x20)[0]
    w, hh, n = struct.unpack_from("<HHI", d, pv + 4)
    cpr = d[pv + 12:pv + 12 + n]
    assert cpr[:4] == IMG_MAGIC
    bgra = rle4_decode(cpr[8:], w * hh)
    b, g, r, a = Image.frombytes("RGBA", (w, hh), bgra).split()
    Image.merge("RGBA", (r, g, b, a)).save(out_png)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--lua")
    p.add_argument("--preview")
    p.add_argument("--id")
    p.add_argument("--name")
    p.add_argument("--decode-preview")
    p.add_argument("-o", "--out", required=True)
    a = p.parse_args()
    if a.decode_preview:
        decode_preview(a.decode_preview, a.out)
        return
    data = build(open(a.lua, "rb").read(), a.preview, a.id, a.name)
    open(a.out, "wb").write(data)
    print(a.out, len(data), "bytes")


if __name__ == "__main__":
    main()
