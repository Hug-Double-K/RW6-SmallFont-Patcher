#!/bin/sh
# rw6-patcher.lua 시험: 가짜 장치 파일에 원래 글꼴을 깔고, 항목을 패치·되돌리기 한 뒤 장치 바이트를 묶음과 비교.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../../.." && pwd)/
T=$(mktemp -d)
python3 "$HERE/patcher_dev.py" init "$T/dev" "$REPO"
run() { (cd "$HERE" && mkdir -p "$T/w" && DEVICE="$T/dev" PACK="$REPO" WORK="$T/w" RW6P_TMP="$T/w/tmp" RW6P_DL="$T/w/dl" RW6P_STATE="$T/w/state" ITEM="$1" FAIL="$2" texlua patcher_run.lua); }
run NanumSmall85Body ""
python3 "$HERE/patcher_dev.py" expect "$T/dev" "$REPO" NanumSmall85Body
run _restore ""
python3 "$HERE/patcher_dev.py" expect "$T/dev" "$REPO" _restore
run BinggraeBody85Menu80 "list,info,dl3,dl9,w2,v5"
python3 "$HERE/patcher_dev.py" expect "$T/dev" "$REPO" BinggraeBody85Menu80
run AppName-MessengerNoti2 "dl1,w1"
python3 "$HERE/patcher_dev.py" expect "$T/dev" "$REPO" AppName-MessengerNoti2
run AppName-WeChat ""
python3 "$HERE/patcher_dev.py" expect "$T/dev" "$REPO" AppName-WeChat
run _restore "v1"
python3 "$HERE/patcher_dev.py" expect "$T/dev" "$REPO" _restore
(cd "$HERE" && mkdir -p "$T/w" && MIDBOOT=1 DEVICE="$T/dev" PACK="$REPO" WORK="$T/w" RW6P_TMP="$T/w/tmp" RW6P_DL="$T/w/dl" RW6P_STATE="$T/w/state" ITEM=NanumSmall80Medium FAIL="" texlua patcher_run.lua)
python3 "$HERE/patcher_dev.py" expect "$T/dev" "$REPO" NanumSmall80Medium
(cd "$HERE" && PACK="$REPO" RW6P_TMP="$T/x/tmp" RW6P_DL="$T/x/dl" RW6P_STATE="$T/x/state" texlua extra_run.lua)
(cd "$HERE" && DEVNAME="Mi Band" PACK="$REPO" RW6P_TMP="$T/y/tmp" RW6P_DL="$T/y/dl" RW6P_STATE="$T/y/state" texlua extra_run.lua)
(cd "$HERE" && PACK="$REPO" RW6P_TMP="$T/z/tmp" RW6P_DL="$T/z/dl" RW6P_STATE="$T/z/state" texlua loader_run.lua)
rm -rf "$T"
echo "모두 통과"
