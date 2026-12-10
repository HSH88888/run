# MyTape 📼

카세트 테이프 모양의 **유튜브 오디오 플레이어** (안드로이드, 패키지 `com.hsh.mytape`).
갤럭시 Z 폴드8의 **접은 화면 / 펼친 화면**에 맞춰 화면이 바뀐다.

```
검색(마이크/글자) → 테이프 장착 → 재생·제어
```

이 세 가지만 한다. 메뉴도, 설정 화면도, 로그인도 없다.

## 화면 (1.1.0 — 사진 데크)

사용자가 고른 카세트 플레이어 사진(`res/drawable-nodpi/deck_base.jpg`, 941×1672)을 그대로 화면으로 쓰고,
움직이는 것만 위에 얹는다 (`PhotoDeck.kt`): 라벨 손글씨 제목 · 도는 두 릴 · 카운터 숫자 ·
버튼 5개(눌림 + 주황 불빛) · RESET · 검색창 · 마이크. 사진에서 원래 제목·숫자·글자는 미리 지웠고,
오른쪽 아래는 `MADE IN HSH`.

| 화면 | 배치 |
|---|---|
| 접은 화면 (< 560dp) | 사진 한 장, 아래 손잡이를 밀어 올리면 랙(내 테이프)이 올라오고 내리면 들어간다 |
| 펼친 세로 | 위는 테이프(검색+데크), 아래는 버튼 — 폭을 크게. 랙은 아래에서 올림 |
| 펼친 가로 | 왼쪽 사진, 오른쪽 랙 |

- 버튼: `REW`(−10초) · `PLAY` · `PAUSE` · `STOP`(처음으로) · `FF`(+10초), `RESET`(카운터만 0).
- 상표권: SONY·WALKMAN·SAMSUNG·유튜브 로고를 쓰지 않는다.

## 데크 두뇌 (Rust, `rust/engine/src/deck.rs`) — 1.2.0

재생에 관한 **판단과 상태는 전부 Rust** 가 한다. Kotlin(`TapeController`)은 사건을 한 줄로 보내고
(`poll`·`ended`·`toggle`·`play`·`stop`·`hidden`·`fullscreen` …) Rust 가 돌려준 할 일
(`LOAD`·`JS play/pause`·`SEEK`·`SERVICE`·`POLL`·`MSG`·`FULLSCREEN`·`BACKGROUND` …)을 그대로 한다.

- 듣고 싶은지(want): 곡 바뀜·광고·버퍼링에 잠깐 멈칫해도 유지 → 알림·잠금이 풀리지 않는다
- 곡 끝 신호 판정(광고·곡 끝에서 먼 자리·막 튼 직후는 무시) → 다음 곡 / 한 장이면 처음부터
- 카운터(RESET 기준점), 폴링 켜고 끄기, 15초 무영상 알림, 전체 화면, 끊김 기록(최근 120줄, 한국 시각)
- JNI 는 `NativeEngine.deck(String): String` 하나. 시험 16개(`cargo test`).

- `prev`(3초 넘게 들었으면 지금 곡 처음, 아니면 이전 곡) · `next`(다음 곡, 한 장이면 처음부터)
- 화면 맞춤 (`layout.rs`): 화면 폭·높이로 배치 후보(사진 한 장 / 띠 쌓기 / 오른쪽 랙)마다 점수를 매겨 고른다
  — 채운 정도 − 너무 작은 건반 벌점 + 배치별 덤(가로로 넓을수록 오른쪽 랙 덤)

맨 위 건반 3개: `BACKGROUND` · `FULL SCREEN` · `SHUFFLE` (LED·기호 같은 자리, 글자 같은 폭).
카운터 줄: `REPEAT`(한 곡 반복, 버튼 가운데 LED) — `SHUFFLE`(랜덤 — 한 바퀴 안에 같은 곡 안 겹침, PREV 는 방금 들은 곡) — 둘 다 켜면 REPEAT 우선.
카운터 숫자 창 길게 누르기 = 카운터 0, `COUNTER` 글자·`MADE IN HSH` 길게 누르기 = 끊김 기록.

건반: `PREV ⏮`(누르면 이전 곡 · 길게 누르면 10초 되감기) · `NEXT ⏭`(다음 곡 · 길게 누르면 10초 빨리감기).

재생기 다툼 방지(`player.js`): 음소거 해제 버튼을 누르지 않고 유튜브 재생기 명령(playVideo·pauseVideo·unMute)을 쓴다.
소리 켜기는 곡마다 3번까지 2초 간격, 억지로 틀기 직후 멈춤이 5초에 3번이면 4초 물러선다.

맨 위 건반: `BACKGROUND`(홈으로, 노래 계속 · 재생 중이면 LED) · `FULL SCREEN`(상태바·내비 바 숨김 · 켜지면 LED).
`MADE IN HSH` 나 카운터 창을 길게 누르면 끊김 기록 창.

## 판단 엔진 (Rust, `rust/`)

폰 안에서 두 가지를 판단한다 — 서버 없음, 외부 크레이트 없음, `.so` 335KB.

1. **검색어 다듬기** — `"아이유 좋은날 틀어줘"` → `"아이유 좋은날"`.
   시키는 말(틀어줘·재생해줘·플레이·들려줘·유튜브…)과 껍데기 명사(노래·음악·영상)를 떼고,
   내용어가 남지 않으면 원래 말을 그대로 쓴다.
2. **한 곡 고르기** — 검색 후보(제목·채널·길이·쇼츠 여부)를 점수로 매겨 가장 알맞은 **원곡/공식 음원**을 고른다.
   - 올림: 공식·음원 채널(`- Topic`) +26, `공식/뮤직비디오/audio` +14~20, 1분 40초~8분 +22, 곡명이 제목에 +12
   - 내림: 리액션 −80, 쇼츠 −70, 1/10시간 반복 −58, 커버 −52, 노래방·반주 −48, 튜토리얼·안무 −45,
     플레이리스트·모음 −38, 8D·slowed −30, 가사 영상 −12, 30초 이하 −48, 30분 이상 −44

`.so` 가 없는 곳(다른 CPU·컴퓨터 시험)에서는 Kotlin 쪽 단순 대신(`Smart.fallbackRefine`)이 검색만 되게 한다.

### 빌드

```sh
sh rust/build.sh          # arm64-v8a → app/src/main/jniLibs/arm64-v8a/libmytape.so
sh rust/build.sh --host   # 컴퓨터 시험용 → build/host-lib/libmytape.so
sh rust/build.sh --test   # cargo test (11개)
```

JNI 다리는 `rust/engine/jni_shim.c` (jni.h) 이고, Rust 는 `staticlib` 으로 만들어 NDK clang 으로 직접 잇는다.
문자열은 전부 UTF-16 으로 넘겨 한글·이모지가 깨지지 않는다.

## 빌드 · 시험

```sh
export JAVA_HOME=/workspace/toolchain/jdk-17.0.21+9
export GRADLE_USER_HOME=/workspace/toolchain/gradle-home
./gradlew :app:assembleRelease        # → app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest      # 15개 (계산 10 · JNI 4 · 화면 사진 2 중 일부)
```

화면 사진은 `app/src/test/java/com/hsh/mytape/PreviewTest.kt` 가 Robolectric 가상 폰(Skia)에서 실제로 그려
`/workspace/downloads/mytape-cover-preview.png`(1233×2745) ·
`/workspace/downloads/mytape-unfolded-preview.png`(2100×2331) 로 남긴다.

## 폰에서의 재생

- 재생기(웹뷰)와 재생 상태는 `TapeController`(앱 전체 하나)가 들고 있다. 폴드를 열고 닫아 화면이 새로 만들어져도 같은 웹뷰를 새 화면에 옮겨 붙여 노래가 이어진다. 정말 앱을 닫고 듣지도 않을 때만 정리한다.
- 광고가 끝날 때 생기는 `ended` 는 곡 끝으로 치지 않는다(곡 끝 2초 안·광고 4초 뒤일 때만). 광고가 30초 넘게 버티면 한 번 새로고침하되 듣던 자리에서 이어 튼다.
- 유튜브의 "계속 시청하시겠습니까?" 창은 자동으로 '예'.
- 알림·wake/wifi lock 은 영상 순간 상태가 아니라 '듣고 싶은지(wantPlay)'를 따른다 — 곡 바뀜·버퍼링에 잠금이 풀리지 않는다.
- 화면이 꺼져도 웹뷰가 스스로 멈추지 않게 `onWindowVisibilityChanged` 를 늘 VISIBLE 로 넘긴다.
- 화면을 떠나도 재생 중이면 상태 확인(폴링)을 계속해 곡이 끝나면 다음 테이프로 넘어간다.
- 화면에는 보이지 않는 WebView(240×135dp)가 데크 뒤에서 `m.youtube.com/watch?v=…` 를 튼다.
- `assets/js/player.js`
  - 광고: `#movie_player.ad-showing` 등이 1초 넘게 보이면 **음소거 + 끝으로 + 16배속**으로 그 자리에서 넘긴다
    (10초 넘게 붙으면 한 번 새로고침).
  - 화면이 가려져도(`document.hidden`) 유튜브가 스스로 멈추지 않게 해 **잠금화면·화면 꺼짐 재생**이 된다.
  - 유튜브가 음소거로 틀면 소리를 되살린다(사용자가 직접 소리를 건드리면 그대로 둔다).
  - `__mtState()` / `__mt('play'|'pause'|'seek'|'seekTo')` 로 앱이 제어·확인한다.
- `assets/js/search.js` — 검색 결과 페이지에서 제목·채널·길이·쇼츠 여부를 뽑아 앱에 넘긴다
  (DOM 실패 시 `ytInitialData` 로 대신).
- 백그라운드: `PlaybackService`(포그라운드 서비스 + MediaSession + wake/wifi lock)로 알림창·잠금화면에서
  재생/일시정지. 곡이 끝나면 목록의 다음 테이프로 넘어간다.

## 권한

`INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `FOREGROUND_SERVICE(_MEDIA_PLAYBACK)`,
`POST_NOTIFICATIONS`, `RECORD_AUDIO`(음성 검색), `MODIFY_AUDIO_SETTINGS`.

## 서명

`app/mytape.keystore` (alias `mytape`, store/key `mytape2026`) — 개인용 고정 키라 업데이트 설치가 된다.

## 라이선스

- 코드: 이 저장소의 소유자용.
- 손글씨 글꼴: **나눔손글씨 펜** (OFL) — `app/src/main/res/font/nanum_pen.ttf`, 라이선스 전문 `app/src/main/assets/licenses/`.
