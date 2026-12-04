#!/usr/bin/env python3
"""
rw6patch.py — RW6 폰트·이름표 패치 묶음(우리 형식, RW6PATCH 1)을 만들고 검사하는 도구.

묶음 하나 = 항목 폴더(예: NanumSmall85Body) 안에 칸(slot)마다 폴더 하나:
    <항목>/<칸>/info.txt   설명서(글자)
    <항목>/<칸>/pNN        조각(그 자리에 그대로 쓸 바이트)

info.txt (한 줄에 하나, 워치 Lua 가 그대로 읽음):
    RW6PATCH 1
    slot Regular
    target /font/MiSans-Regular.ttf
    device /dev/resource
    range <시작> <끝(제외)>
    romfs <항목 머리 자리> <내용 자리> <자리 끝>        (폰트 칸만; 새 폰트를 만들 때 씀)
    pieces <개수>
    piece <이름> <장치 자리> <길이> <블록> <sha256>   (쓰는 순서대로; 머리가 든 조각은 맨 끝)
    end

조각 나누기: 64KiB 경계까지의 앞 토막·뒤 토막은 따로(블록 16), 가운데는 64KiB 경계에 맞춘
512KiB 덩어리(블록 65536). 머리(ROMFS 항목 머리)가 든 앞 토막을 맨 마지막에 써서, 중간에
끊겨도 머리는 원래대로 남게 한다.

명령:
  make   <되돌리기 항목> -o <새 항목> --regular R.ttf [--medium M.ttf] [--demibold D.ttf]
  check  <항목>                          조각·sha·자리 확인
  image  <항목>                          칸마다 범위 전체 바이트를 다시 만들어 sha 출력
"""
import argparse, hashlib, os, struct, sys

FONT_SLOTS = {"Regular": "/font/MiSans-Regular.ttf", "Medium": "/font/MiSans-Medium.ttf",
              "Demibold": "/font/MiSans-Demibold.ttf"}
ORDER = ["Medium", "Demibold", "Regular", "messages"]   # 워치가 쓰는 순서(크기 변화가 보이는 Regular 를 끝에)
BIG, ALIGN, EDGE = 512 * 1024, 64 * 1024, 16


def sha(b):
    return hashlib.sha256(b).hexdigest()


def plan(start, end):
    """(자리, 길이, 블록) 목록을 쓰는 순서로. 머리 토막이 맨 끝."""
    out, head = [], None
    a = -(-start // ALIGN) * ALIGN          # start 다음 64KiB 경계
    b = end // ALIGN * ALIGN                # end 앞 64KiB 경계
    if a >= b:                              # 범위가 경계를 못 넘는 작은 칸
        return [(start, end - start, EDGE)]
    if a > start:
        head = (start, a - start, EDGE)
    pos = a
    while pos < b:
        n = min(BIG - pos % BIG, b - pos)   # 512KiB 경계에서 끊음
        out.append((pos, n, ALIGN))
        pos += n
    if end > b:
        out.append((b, end - b, EDGE))
    if head:
        out.append(head)
    for at, n, bs in out:
        assert at % bs == 0 and n % bs == 0, (at, n, bs)
    return out


def write_slot(out_dir, slot, target, start, end, region, romfs=None):
    assert len(region) == end - start
    os.makedirs(out_dir, exist_ok=True)
    lines = ["RW6PATCH 1", "slot " + slot, "target " + target, "device /dev/resource",
             "range %d %d" % (start, end)]
    if romfs:
        lines.append("romfs %d %d %d" % romfs)
    pieces = plan(start, end)
    lines.append("pieces %d" % len(pieces))
    for i, (at, n, bs) in enumerate(pieces):
        name = "p%02d" % i
        data = region[at - start:at - start + n]
        with open(os.path.join(out_dir, name), "wb") as f:
            f.write(data)
        lines.append("piece %s %d %d %d %s" % (name, at, n, bs, sha(data)))
    lines.append("end")
    with open(os.path.join(out_dir, "info.txt"), "w", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


def read_info(slot_dir):
    info = {"pieces": [], "romfs": None}
    with open(os.path.join(slot_dir, "info.txt")) as f:
        rows = [l.split() for l in f.read().splitlines() if l.strip()]
    assert rows[0] == ["RW6PATCH", "1"] and rows[-1] == ["end"], slot_dir
    for r in rows[1:-1]:
        k = r[0]
        if k in ("slot", "target", "device"):
            info[k] = r[1]
        elif k == "range":
            info["range"] = (int(r[1]), int(r[2]))
        elif k == "romfs":
            info["romfs"] = tuple(int(x) for x in r[1:4])
        elif k == "pieces":
            info["count"] = int(r[1])
        elif k == "piece":
            info["pieces"].append((r[1], int(r[2]), int(r[3]), int(r[4]), r[5]))
    assert info["count"] == len(info["pieces"])
    return info


def region_of(slot_dir):
    """조각을 자리대로 붙여 범위 전체를 만든다(겹침·빈틈 없음 확인)."""
    info = read_info(slot_dir)
    start, end = info["range"]
    buf = bytearray(end - start)
    seen = bytearray(end - start)
    for name, at, n, bs, h in info["pieces"]:
        data = open(os.path.join(slot_dir, name), "rb").read()
        assert len(data) == n and sha(data) == h, (slot_dir, name)
        assert at % bs == 0 and n % bs == 0 and bs in (16, 65536)
        assert start <= at and at + n <= end
        assert not any(seen[at - start:at - start + n]), "겹침"
        buf[at - start:at - start + n] = data
        seen[at - start:at - start + n] = b"\1" * n
    assert all(seen), "빈틈"
    # 머리가 든 조각(범위 시작)은 맨 끝에 써야 함
    assert info["pieces"][-1][1] == start
    return info, bytes(buf)


def slots_of(item_dir):
    return [s for s in ORDER if os.path.isfile(os.path.join(item_dir, s, "info.txt"))]


def be32sum(b):
    return sum(struct.unpack(">%dI" % (len(b) // 4), b)) & 0xffffffff


def make_font_region(info, base, ttf):
    """되돌리기(원래) 범위에 새 폰트를 넣은 범위를 만든다: 크기·검사합만 고치고 남는 자리는 0."""
    start, end = info["range"]
    ent, dat, alloc = (x - start for x in info["romfs"])
    if dat + len(ttf) > alloc:
        raise SystemExit("%s: 폰트가 자리보다 큼 (%d > %d)" % (info["target"], len(ttf), alloc - dat))
    buf = bytearray(base)
    assert be32sum(bytes(buf[ent:dat])) == 0, "원래 머리 검사합이 맞지 않음"
    buf[ent + 8:ent + 12] = struct.pack(">I", len(ttf))
    buf[ent + 12:ent + 16] = b"\0\0\0\0"
    buf[ent + 12:ent + 16] = struct.pack(">I", (-be32sum(bytes(buf[ent:dat]))) & 0xffffffff)
    assert be32sum(bytes(buf[ent:dat])) == 0
    buf[dat:dat + len(ttf)] = ttf
    buf[dat + len(ttf):alloc] = bytes(alloc - dat - len(ttf))
    return bytes(buf)


def cmd_make(a):
    fonts = {"Regular": a.regular, "Medium": a.medium, "Demibold": a.demibold}
    if not any(fonts.values()):
        raise SystemExit("폰트를 하나 이상 주세요")
    for slot, path in fonts.items():
        bdir = os.path.join(a.base, slot)
        info, base = region_of(bdir)
        ttf = open(path, "rb").read() if path else None
        region = make_font_region(info, base, ttf) if ttf else base
        start, end = info["range"]
        write_slot(os.path.join(a.out, slot), slot, info["target"], start, end, region, info["romfs"])
        print(slot, "새 폰트" if ttf else "원래 그대로", len(ttf) if ttf else "")


def cmd_check(a):
    for s in slots_of(a.item):
        info, region = region_of(os.path.join(a.item, s))
        print(s, info["target"], info["range"], len(info["pieces"]), "조각", sha(region)[:16])


def main():
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest="cmd", required=True)
    m = sub.add_parser("make")
    m.add_argument("base")
    m.add_argument("-o", "--out", required=True)
    m.add_argument("--regular")
    m.add_argument("--medium")
    m.add_argument("--demibold")
    c = sub.add_parser("check")
    c.add_argument("item")
    a = p.parse_args()
    {"make": cmd_make, "check": cmd_check}[a.cmd](a)


if __name__ == "__main__":
    main()
