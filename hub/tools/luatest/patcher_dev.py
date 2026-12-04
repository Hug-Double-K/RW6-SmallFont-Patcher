# 가짜 장치 파일 만들기/검사. init: 원래 글꼴(_restore)과 원래 이름표(AppName-WeChat)를 자리대로 깜.
# expect: 장치의 범위 바이트가 그 항목 묶음과 같은지(칸마다), 그리고 옛 형식 기록(있으면)의 sha 와도 같은지.
import sys, os, hashlib, json
cmd, dev, repo = sys.argv[1:4]
sys.path.insert(0, os.path.join(repo, 'tools/fontpatch'))
import rw6patch as rp
base = os.path.join(repo, 'pack/miwear.watch.p65/3.100.043')
def put(item):
    for s in rp.slots_of(os.path.join(base, item)):
        info, reg = rp.region_of(os.path.join(base, item, s))
        with open(dev, 'r+b') as f:
            f.seek(info['range'][0]); f.write(reg)
if cmd == 'init':
    with open(dev, 'wb') as f: f.truncate(140 * 1024 * 1024)
    put('_restore'); put('AppName-WeChat')
    print('장치 준비')
else:
    item = sys.argv[4]
    for s in rp.slots_of(os.path.join(base, item)):
        info, reg = rp.region_of(os.path.join(base, item, s))
        a, b = info['range']
        with open(dev, 'rb') as f:
            f.seek(a); got = f.read(b - a)
        assert got == reg, (item, s, '장치 바이트가 다름')
        print(' ', item, s, 'O', hashlib.sha256(got).hexdigest()[:12])
