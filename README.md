# RW6-SmallFont-Patcher

레드미 워치 6 내수판(miwear.watch.p65)을 위한 개인 작업 저장소입니다.

- **글꼴 패처**: 워치에서 도는 Lua 패처(`lua/rw6-patcher.lua`)와 그 시작 워치페이스(`lua/patcher/RW6_Font_Patcher_V1.bin`).
  패치 묶음은 `pack/<기기>/<펌웨어>/` 에 있고, 형식과 만드는 도구는 `tools/fontpatch/rw6patch.py` 에 설명돼 있습니다.
  `_restore` 는 원래 글꼴로 되돌리는 묶음입니다.
- **Mi Manager**(`hub/`): 폰 앱. 워치 연결·알림·메모·카메라 셔터·건강 기록·설치.
- **워치 앱**: 메신저 알림(`noti/watch`), RW6 메모(`memo/watch`), 카메라 셔터(`cam/watch`).
- **Lua 워치페이스**: `lua/face7/` (DoubleK's 7 Lua), 만드는 도구 `tools/luaface/make_lua_bin.py`.

## 글꼴 묶음

| 묶음 | MiSans-Regular | MiSans-Medium | MiSans-Demibold |
| --- | --- | --- | --- |
| NanumSmall85Body | 나눔고딕 85% | 나눔고딕 | 나눔고딕 |
| NanumSmall80Body | 나눔고딕 80% | 나눔고딕 | 나눔고딕 |
| NanumSmall85Medium / 80Medium | 나눔고딕 | 85% / 80% | 나눔고딕 |
| NanumSmall85Both | 85% | 85% | 나눔고딕 |
| NanumSmallBody85Menu80 | 85% | 80% | 나눔고딕 |
| BinggraeBody85Menu80 | 빙그레체 85% | 80% | 빙그레체 |

지원 펌웨어: 3.100.043. 축소 글꼴은 `make_small_font.py` 로 만들고 `rw6patch.py make` 로 묶음을 만듭니다.
글꼴 라이선스는 `font/License/` 를 보세요(나눔고딕 SIL OFL 1.1).

## 출처

- `pack/…/AppName-*` (워치 앱 목록 이름표 조각)은 **룽즈님 한글패치**의 번역표를 바탕으로, 한 줄(`wechat.appname`)만 바꾼 것입니다.

영감을 준 룽즈님께 감사드립니다.
