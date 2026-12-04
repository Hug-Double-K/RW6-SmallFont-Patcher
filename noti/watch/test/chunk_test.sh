#!/bin/sh
# 카드 조각 형식 시험: 폰(WatchSender.java)의 실제 조각 만드는 줄로 조각을 만들고, 워치(index.ux)의 실제 onMsg 로 받아 봄.
set -e
HERE=$(cd "$(dirname "$0")" && pwd); REPO=$(cd "$HERE/../../.." && pwd); T=$(mktemp -d)
python3 - "$REPO" "$T" <<'PY'
import sys,re
repo,t=sys.argv[1:3]
src=open(repo+'/hub/android/app/src/main/java/io/github/hugdoublek/rw6hub/noti/WatchSender.java',encoding='utf-8').read()
a=src.index('        boolean text = base64.startsWith("{");'); b=src.index('        nodeApi.getConnectedNodes()',a)
chunk=re.search(r'CHUNK\s*=\s*(\d+)',src).group(1)
open(t+'/T.java','w').write('''import java.util.*; import java.nio.charset.StandardCharsets;
public class T { static final int CHUNK=%s; static void report(Object c, boolean ok, String m){ System.err.println(m); }
 static List<byte[]> build(String base64, String stamp){ Object cb=null; List<byte[]> chunks=new ArrayList<>();
%s return chunks; }
 public static void main(String[] a) throws Exception { String b64=new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(a[0])),StandardCharsets.UTF_8);
  java.io.PrintStream o=new java.io.PrintStream(System.out,true,"UTF-8"); for(byte[] x:build(b64,a[1])) o.println(new String(x,StandardCharsets.UTF_8)); } }'''%(chunk,src[a:b].replace('return;','return chunks;')))
import base64,os,json,random
random.seed(1)
open(t+'/text.txt','w').write(json.dumps({'a':'카톡','b':'안녕 '*3000},ensure_ascii=False))
open(t+'/jpg.txt','w').write('/9j/'+base64.b64encode(bytes(random.getrandbits(8) for _ in range(90000))).decode())
open(t+'/png.txt','w').write('iVBOR'+base64.b64encode(b'12345').decode())
open(t+'/huge.txt','w').write('iVBOR'+'A'*(4000*120))
PY
cd "$T" && javac T.java 2>/dev/null
for f in text jpg png huge; do java T $f.txt 1700000000123 > $f.out 2>/dev/null; done
node "$HERE/chunk_test.js" "$REPO/noti/watch/src/pages/index/index.ux"
rm -rf "$T"
