//! 데크 두뇌 — 재생에 관한 판단과 상태를 전부 여기서 정한다 (Kotlin 은 시키는 대로 할 뿐).
//!
//! 들어오는 것(사건) 한 줄: `이름\t값\t값…`
//! 나가는 것(할 일) 여러 줄: `할일\t값` … 그리고 맨 끝에 늘 `STATE\t…` 한 줄.
//!
//! 판단하는 것:
//!  · 듣고 싶은지(want) — 곡이 바뀌거나 광고·버퍼링으로 잠깐 멈칫해도 true 로 남아
//!    알림·잠금(폰·와이파이 깨움)을 유지한다
//!  · 곡 끝 신호가 진짜인지 — 광고 끝, 곡 끝에서 먼 자리, 막 튼 직후는 무시
//!  · 다음 곡 — 재생 목록에서 다음 장(한 장뿐이면 처음부터 다시)
//!  · 재생/일시정지/정지/되감기/빨리감기, 카운터(RESET 기준점)
//!  · 상태 확인(폴링)을 켤지 끌지 — 화면을 떠나도 듣는 중이면 계속
//!  · 15초가 지나도 영상이 안 잡히면 알림
//!  · 전체 화면 켜고 끄기, 백그라운드로 보내기
//!  · 끊김 기록(최근 120줄)

use std::collections::VecDeque;
use std::fmt::Write as _;

const LOG_MAX: usize = 120;
/// 곡 끝 신호를 받아 줄 '곡 끝 근처' (밀리초)
const END_SLACK_MS: i64 = 5_000;
/// 곡을 막 튼 직후에는 곡 끝 신호를 믿지 않는다
const JUST_STARTED_MS: i64 = 5_000;
/// 영상이 이만큼 안 잡히면 알린다
const NO_VIDEO_MS: i64 = 15_000;
/// PREV 를 눌렀을 때 이만큼 넘게 들었으면 이전 곡이 아니라 지금 곡 처음으로
const PREV_RESTART_MS: i64 = 3_000;
/// 카세트 한 면 길이 — 60분. 다 감기면 B면으로 뒤집혀 반대로 감긴다 (오토리버스)
pub const SIDE_MS: i64 = 60 * 60 * 1000;
/// 한 번에 이보다 크게 뛴 위치는 테이프 감김으로 치지 않는다 (곡 바뀜·처음으로)
const JUMP_MS: i64 = 15_000;

#[derive(Debug, Default)]
pub struct Deck {
    queue: Vec<String>,
    current: Option<String>,
    /// 재생기에 실제로 실려 있는지 (랙에서 고르기만 한 것과 구분)
    loaded: bool,
    want: bool,
    service_on: bool,
    counter_base: i64,
    pos: i64,
    dur: i64,
    playing: bool,
    has_video: bool,
    ad: bool,
    loaded_at: i64,
    last_error_at: i64,
    polling: bool,
    fullscreen: bool,
    /// 백그라운드 재생 — 켜져 있으면 앱을 나가도 계속, 꺼져 있으면 앱을 나가면 멈춤
    bg_play: bool,
    /// 한 곡 반복 (REPEAT 버튼) — 곡이 끝나면 다음 곡 대신 처음부터
    repeat: bool,
    /// 숫자판에 남은 시간을 보이는지 (숫자판을 누르면 바뀜, 카운터 불이 꺼진다)
    remain: bool,
    /// 재생 방식 ONE WAY — 차례대로 끝까지 듣고 멈춤 (shuffle 과 함께 세 가지: SHUFFLE / REPEAT ALL / ONE WAY)
    once: bool,
    /// 낯선 영상(유튜브 자동재생)을 처리한 때 — 바로 다시 처리하지 않게
    foreign_at: i64,
    /// 이번 곡 길이를 앱에 알렸는지 (곡마다 한 번)
    dur_told: bool,
    /// 랜덤 (SHUFFLE 버튼) — 다음 곡을 아직 안 들은 곡 중에서 무작위로
    shuffle: bool,
    /// 랜덤일 때 들은 곡들 (PREV 로 되돌아가기 + 안 들은 곡 고르기)
    history: Vec<String>,
    rng: u64,
    /// 마이크로 듣느라 노래를 잠깐 멈췄는지
    listen_paused: bool,
    /// 말을 알아들어 검색 중 — 결과가 없으면 멈췄던 노래를 다시
    resume_if_empty: bool,
    /// 지금 면에서 감긴 양 (밀리초, 0 ~ SIDE_MS)
    tape_ms: i64,
    /// B면인지 (false = A면)
    side_b: bool,
    /// 감김 계산용 직전 곡 위치
    last_pos: i64,
    tz_offset_min: i64,
    log: VecDeque<String>,
}

/// 할 일 모음
#[derive(Default)]
struct Out {
    lines: Vec<String>,
}

impl Out {
    fn push(&mut self, action: &str, arg: &str) {
        if arg.is_empty() {
            self.lines.push(action.to_string());
        } else {
            self.lines.push(format!("{action}\t{arg}"));
        }
    }
}

fn num(s: Option<&&str>) -> i64 {
    s.and_then(|v| v.trim().parse::<i64>().ok()).unwrap_or(0)
}

fn flag(s: Option<&&str>) -> bool {
    matches!(s.map(|v| v.trim()), Some("1") | Some("true"))
}

fn ids(s: Option<&&str>) -> Vec<String> {
    s.map(|v| {
        v.split(',')
            .map(|x| x.trim().to_string())
            .filter(|x| !x.is_empty())
            .collect()
    })
    .unwrap_or_default()
}

impl Deck {
    pub fn new() -> Self {
        // 길쭉한 화면은 처음엔 세로 고정, 넓은 화면은 돌아감
        Deck { tz_offset_min: 9 * 60, bg_play: true, ..Default::default() }
    }

    /// 사건 하나를 받아 할 일을 돌려준다
    pub fn handle(&mut self, line: &str) -> String {
        let parts: Vec<&str> = line.split('\t').collect();
        let name = parts.first().copied().unwrap_or("");
        let now = num(parts.last());
        let mut out = Out::default();
        match name {
            "init" => {
                // init \t 시간대(분) \t 전체화면(0/1) \t 백그라운드재생(0/1) \t now
                self.tz_offset_min = num(parts.get(1));
                self.fullscreen = flag(parts.get(2));
                if parts.len() >= 5 {
                    self.bg_play = flag(parts.get(3));
                }
                if parts.len() >= 6 {
                    self.repeat = flag(parts.get(4));
                }
                if parts.len() >= 7 {
                    self.shuffle = flag(parts.get(5));
                }
                if parts.len() >= 9 {
                    self.tape_ms = num(parts.get(6)).clamp(0, SIDE_MS - 1);
                    self.side_b = parts.get(7).map(|v| v.trim() == "B").unwrap_or(false);
                }
                if parts.len() >= 10 {
                    self.remain = flag(parts.get(8));
                }
                // 재생 방식 S(셔플)·A(전체 반복)·O(ONE WAY)
                if parts.len() >= 11 {
                    self.set_mode(parts.get(9).map(|v| v.trim()).unwrap_or("A"));
                }
                self.rng = (now as u64) | 1;
            }
            // select \t id — 앱을 열었을 때 화면에 보일 마지막 테이프 (장착은 안 함)
            "select" => {
                if let Some(id) = parts.get(1) {
                    if !id.trim().is_empty() {
                        self.select(id.trim());
                    }
                }
            }
            // queue \t 목록(id,id) \t now — 내 테이프 순서를 바꿨다. 지금 곡이 들어 있으면 이 순서로 앞뒤 곡을 고른다
            "queue" => {
                let q = ids(parts.get(1));
                if let Some(cur) = self.current.clone() {
                    if q.contains(&cur) {
                        self.queue = q;
                    }
                }
            }
            // play \t id \t 목록(id,id) \t now — 사용자가 테이프를 골랐다
            "play" => {
                let id = parts.get(1).map(|s| s.trim().to_string()).unwrap_or_default();
                if !id.is_empty() {
                    let mut queue = ids(parts.get(2));
                    if queue.is_empty() {
                        queue.push(id.clone());
                    }
                    self.queue = queue;
                    self.load(&id, now, &mut out);
                }
            }
            // toggle \t 랙(id,…) \t now — PLAY/PAUSE 건반
            "toggle" => self.toggle(ids(parts.get(1)), now, &mut out),
            // media \t play|pause \t 랙 \t now — 알림창·잠금화면
            "media" => match parts.get(1).copied().unwrap_or("") {
                "play" => {
                    if self.playing {
                        self.set_want(true, now, &mut out);
                    } else {
                        self.toggle(ids(parts.get(2)), now, &mut out);
                    }
                }
                "pause" => {
                    if self.loaded {
                        self.set_want(false, now, &mut out);
                        out.push("JS", "pause");
                    }
                }
                _ => {}
            },
            "pause" => {
                if self.loaded {
                    self.set_want(false, now, &mut out);
                    out.push("JS", "pause");
                }
            }
            "resume" => {
                if self.loaded {
                    self.set_want(true, now, &mut out);
                    out.push("JS", "play");
                }
            }
            "stop" => {
                if self.loaded {
                    self.set_want(false, now, &mut out);
                    out.push("JS", "pause");
                    out.push("SEEKTO", "0");
                    self.pos = 0;
                    self.counter_base = 0;
                    self.playing = false;
                    self.note(now, "정지 (처음으로)");
                }
            }
            "rew" => {
                if self.loaded {
                    out.push("SEEK", "-10");
                }
            }
            "ff" => {
                if self.loaded {
                    out.push("SEEK", "10");
                }
            }
            "reset" => self.counter_base = self.pos,
            // prev — 3초 넘게 들었으면 지금 곡 처음으로, 아니면 이전 곡
            "prev" => {
                if self.loaded {
                    let current = self.current.clone().unwrap_or_default();
                    if self.pos > PREV_RESTART_MS || self.queue.len() <= 1 {
                        self.note(now, "PREV — 지금 곡 처음으로");
                        self.restart(&mut out);
                    } else if self.shuffle && !self.history.is_empty() {
                        let back = self.history.pop().unwrap_or_default();
                        self.note(now, "PREV — 랜덤으로 듣던 이전 곡");
                        self.load_keep_history(&back, now, &mut out);
                    } else if let Some(prev) = prev_in(&self.queue, &current) {
                        self.note(now, "PREV — 이전 곡");
                        self.load(&prev, now, &mut out);
                    }
                }
            }
            // next — 다음 곡 (한 장이면 처음부터)
            "next" => {
                if self.loaded {
                    let current = self.current.clone().unwrap_or_default();
                    match self.pick_next(&current) {
                        Some(n) if n != current => {
                            self.note(now, if self.shuffle { "NEXT — 랜덤 다음 곡" } else { "NEXT — 다음 곡" });
                            self.advance(&current, &n, now, &mut out);
                        }
                        _ => {
                            self.note(now, "NEXT — 한 장뿐, 처음부터");
                            self.restart(&mut out);
                        }
                    }
                }
            }
            // layout \t 폭dp \t 높이dp — 화면 비율에 맞는 배치를 고른다 (상태는 건드리지 않음)
            "layout" => {
                let w = num(parts.get(1)) as f32;
                let h = num(parts.get(2)) as f32;
                let l = crate::layout::choose(w, h);
                out.push("LAYOUT", &l.encode());
                // 화면 종류 — 길쭉한 화면(폰·폴드 앞면)인지 넓은 화면(폴드 안쪽·태블릿)인지 비율로 판단.
                // 세로 고정 여부는 앱이 화면 종류마다 따로 기억해 둔 값을 쓴다
                out.push("KIND", if crate::layout::allow_rotate(w, h) { "wide" } else { "long" });
            }
            // poll \t 위치ms \t 길이ms \t 재생중 \t 영상있음 \t 광고 \t now
            "poll" => self.poll(&parts, now, &mut out),
            // ended \t now — 재생기가 '곡 끝'을 알렸다
            "ended" => self.ended(now, &mut out),
            // page \t now — 새 영상 페이지가 열리기 시작
            "page" => {
                self.loaded_at = now;
                self.has_video = false;
            }
            "hidden" => {
                if !self.want && !self.playing && self.polling {
                    self.polling = false;
                    out.push("POLL", "0");
                }
                self.note(now, "화면 떠남");
            }
            "shown" => {
                if self.loaded && !self.polling {
                    self.polling = true;
                    out.push("POLL", "1");
                }
                self.note(now, "화면 보임");
            }
            // listen — 마이크로 듣기 시작: 노래가 나오고 있으면 잠깐 멈춘다 (듣고 싶은 마음은 그대로)
            "listen" => {
                if self.loaded && (self.playing || self.want) {
                    self.listen_paused = true;
                    out.push("JS", "pause");
                    self.note(now, "마이크 듣는 동안 노래 잠깐 멈춤");
                }
            }
            // listen_end \t 알아들음(0/1)
            "listen_end" => {
                if self.listen_paused {
                    if flag(parts.get(1)) {
                        // 검색 결과를 기다린다
                        self.resume_if_empty = true;
                    } else {
                        self.listen_paused = false;
                        self.resume_if_empty = false;
                        if self.want {
                            out.push("JS", "play");
                            self.note(now, "못 알아들음 — 멈췄던 노래 다시");
                        }
                    }
                }
            }
            // remain — 숫자판을 눌렀다: 지난 시간 ↔ 남은 시간
            "remain" => {
                self.remain = !self.remain;
                out.push("REMAIN", if self.remain { "1" } else { "0" });
            }
            // repeat — REPEAT 버튼: 한 곡 반복 켜고 끄기
            "repeat" => {
                self.repeat = !self.repeat;
                out.push("REPEAT", if self.repeat { "1" } else { "0" });
                self.note(now, if self.repeat { "한 곡 반복 켬" } else { "한 곡 반복 끔" });
            }
            // shuffle — SHUFFLE 버튼: 랜덤 켜고 끄기
            // mode — 재생 방식 건반: SHUFFLE → REPEAT ALL → ONE WAY → SHUFFLE …
            "mode" => {
                let next = match self.mode() {
                    "S" => "A",
                    "A" => "O",
                    _ => "S",
                };
                self.set_mode(next);
                self.history.clear();
                out.push("MODE", next);
                self.note(now, match next {
                    "S" => "재생 방식: 셔플",
                    "A" => "재생 방식: 전체 반복",
                    _ => "재생 방식: 한 번만 (끝나면 멈춤)",
                });
            }
            // foreign \t 영상id \t now — 재생기에 내가 꽂지 않은 영상이 걸렸다 (유튜브 자동재생)
            "foreign" => {
                let id = parts.get(1).map(|v| v.trim().to_string()).unwrap_or_default();
                if self.loaded && now - self.foreign_at > 4_000 {
                    self.foreign_at = now;
                    self.note(now, &format!("유튜브가 다른 영상({id})을 틀어서 되돌림"));
                    if let Some(cur) = self.current.clone() {
                        self.finish_song(&cur, now, true, &mut out);
                    }
                }
            }
            "shuffle" => {
                self.shuffle = !self.shuffle;
                self.history.clear();
                out.push("SHUFFLE", if self.shuffle { "1" } else { "0" });
                self.note(now, if self.shuffle { "랜덤 켬" } else { "랜덤 끔" });
            }
            // bgplay — BACKGROUND 건반: 백그라운드 재생 켜고 끄기
            "bgplay" => {
                self.bg_play = !self.bg_play;
                out.push("BGPLAY", if self.bg_play { "1" } else { "0" });
                self.note(now, if self.bg_play { "백그라운드 재생 켬 (앱을 나가도 계속)" } else { "백그라운드 재생 끔 (앱을 나가면 멈춤)" });
            }
            // left — 앱 화면을 떠났다 (홈·다른 앱·화면 끔·앱 닫기)
            "left" => {
                if !self.bg_play && self.loaded && (self.want || self.playing) {
                    self.note(now, "백그라운드 재생 꺼짐 — 앱을 떠나 멈춤");
                    self.set_want(false, now, &mut out);
                    out.push("JS", "pause");
                } else {
                    self.note(now, "앱 떠남");
                }
            }
            "fullscreen" => {
                self.fullscreen = !self.fullscreen;
                out.push("FULLSCREEN", if self.fullscreen { "1" } else { "0" });
                self.note(now, if self.fullscreen { "전체 화면 켬" } else { "전체 화면 끔" });
            }
            "background" => {
                out.push("BACKGROUND", "");
                self.note(now, if self.want { "백그라운드로 (노래 계속)" } else { "백그라운드로" });
            }
            // results \t 말로시킴(0/1) \t 개수 \t 첫id \t 목록 \t now
            "results" => {
                let auto = flag(parts.get(1));
                let count = num(parts.get(2));
                if count <= 0 {
                    out.push("MSG", "검색 결과가 없어요. 다른 말로 해 보세요");
                    out.push("RACK", "1");
                    if self.resume_if_empty {
                        self.resume_if_empty = false;
                        self.listen_paused = false;
                        if self.want {
                            out.push("JS", "play");
                            self.note(now, "검색 결과 없음 — 멈췄던 노래 다시");
                        }
                    }
                } else if auto {
                    let first = parts.get(3).map(|s| s.trim().to_string()).unwrap_or_default();
                    if !first.is_empty() {
                        let mut queue = ids(parts.get(4));
                        if queue.is_empty() {
                            queue.push(first.clone());
                        }
                        self.queue = queue;
                        self.load(&first, now, &mut out);
                    }
                }
            }
            // unload — 앱을 닫으며 재생기를 정리했다
            "unload" => {
                self.loaded = false;
                self.playing = false;
                self.has_video = false;
                self.polling = false;
                self.want = false;
                self.service_on = false;
                self.note(now, "재생기 정리");
            }
            // renderer — 재생기 렌더러가 죽었다
            "renderer" => {
                self.loaded = false;
                self.playing = false;
                self.has_video = false;
                self.note(now, "재생기 렌더러 멈춤");
                out.push("MSG", "재생기가 멈췄어요. PLAY 를 눌러 다시 틀어 주세요");
            }
            // log \t 글 \t now
            "log" => {
                let text = parts.get(1).copied().unwrap_or("");
                self.note(now, text);
            }
            "logdump" => {
                for l in &self.log {
                    out.push("LOG", l);
                }
            }
            _ => {}
        }
        self.finish(out)
    }

    fn finish(&self, mut out: Out) -> String {
        let counter = (self.pos - self.counter_base).max(0);
        out.push(
            "STATE",
            &format!(
                "{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}",
                counter,
                self.dur,
                self.playing as u8,
                self.want as u8,
                (self.loaded && !self.has_video) as u8,
                self.fullscreen as u8,
                self.current.as_deref().unwrap_or(""),
                self.loaded as u8,
                self.bg_play as u8,
                self.repeat as u8,
                self.shuffle as u8,
                self.tape_ms,
                if self.side_b { "B" } else { "A" },
                self.remain as u8,
                // 숫자판에 보일 시간 — 남은 시간이면 곡 길이에서 뺀다 (길이를 모르면 지난 시간)
                if self.remain && self.dur > 0 { (self.dur - counter).max(0) } else { counter },
                self.mode(),
            ),
        );
        out.lines.join("\n")
    }

    /// 재생 방식 글자 — S 셔플, A 전체 반복, O 한 번만
    fn mode(&self) -> &'static str {
        if self.shuffle {
            "S"
        } else if self.once {
            "O"
        } else {
            "A"
        }
    }

    fn set_mode(&mut self, m: &str) {
        self.shuffle = m == "S";
        self.once = m == "O";
    }

    /// 곡 하나가 끝났다 — 재생 방식대로 다음 곡 / 처음부터 / 멈춤.
    /// reload: 유튜브가 다른 영상으로 넘어가 버린 때라 같은 곡도 다시 실어야 한다
    fn finish_song(&mut self, current: &str, now: i64, reload: bool, out: &mut Out) {
        if self.repeat {
            self.note(now, "한 곡 반복 — 처음부터 다시");
            if reload {
                self.load(current, now, out);
            } else {
                self.restart(out);
            }
            return;
        }
        // ONE WAY: 목록 끝(또는 한 장뿐)이면 멈춘다
        if self.once {
            let last = self.queue.last().map(|x| x == current).unwrap_or(true);
            if last || self.queue.len() <= 1 {
                self.note(now, "ONE WAY — 목록 끝, 멈춤");
                if reload {
                    // 내 곡을 다시 걸어 두되 틀지는 않는다
                    out.push("CUE", current);
                    self.last_pos = 0;
                    self.dur_told = true;
                }
                self.set_want(false, now, out);
                return;
            }
        }
        match self.pick_next(current) {
            Some(next) if next == current => {
                self.note(now, "한 장뿐 — 처음부터 다시");
                if reload {
                    self.load(current, now, out);
                } else {
                    out.push("SEEKTO", "0");
                    out.push("JS", "play");
                    self.pos = 0;
                    self.counter_base = 0;
                }
            }
            Some(next) => {
                self.note(now, if self.shuffle { "랜덤 다음 곡으로" } else { "다음 곡으로" });
                self.advance(current, &next, now, out);
            }
            None => {
                self.note(now, "다음 곡 없음 — 멈춤");
                self.set_want(false, now, out);
            }
        }
    }

    fn load(&mut self, id: &str, now: i64, out: &mut Out) {
        self.last_pos = 0;
        self.dur_told = false;
        self.listen_paused = false;
        self.resume_if_empty = false;
        self.current = Some(id.to_string());
        self.loaded = true;
        self.counter_base = 0;
        self.pos = 0;
        self.dur = 0;
        self.playing = false;
        self.has_video = false;
        self.ad = false;
        self.loaded_at = now;
        out.push("LOAD", id);
        self.note(now, &format!("테이프 장착 {id}"));
        out.push("NOTIF", "");
        self.set_want(true, now, out);
        if !self.polling {
            self.polling = true;
            out.push("POLL", "1");
        }
    }

    fn toggle(&mut self, rack: Vec<String>, now: i64, out: &mut Out) {
        match self.current.clone() {
            None => {
                // 꽂힌 테이프가 없으면 말로 찾게 한다
                if let Some(first) = rack.first().cloned() {
                    self.queue = rack;
                    self.load(&first, now, out);
                } else {
                    out.push("MIC", "");
                }
            }
            Some(id) if !self.loaded => {
                // 랙에서 고르기만 한 테이프 — 여기서 장착
                self.queue = if rack.is_empty() { vec![id.clone()] } else { rack };
                self.load(&id, now, out);
            }
            Some(_) => {
                if self.playing {
                    self.set_want(false, now, out);
                    out.push("JS", "pause");
                } else {
                    self.set_want(true, now, out);
                    out.push("JS", "play");
                }
            }
        }
    }

    /// 다음 곡 고르기 — 랜덤이면 아직 안 들은 곡 중 무작위 (다 들었으면 처음부터 다시 섞음)
    fn pick_next(&mut self, current: &str) -> Option<String> {
        if !self.shuffle || self.queue.len() <= 1 {
            return next_in(&self.queue, current);
        }
        let mut pool: Vec<&String> = self
            .queue
            .iter()
            .filter(|id| id.as_str() != current && !self.history.contains(id))
            .collect();
        if pool.is_empty() {
            pool = self.queue.iter().filter(|id| id.as_str() != current).collect();
        }
        if pool.is_empty() {
            return Some(current.to_string());
        }
        // xorshift — 외부 크레이트 없이
        let mut x = if self.rng == 0 { 0x9E37_79B9_7F4A_7C15 } else { self.rng };
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.rng = x;
        Some(pool[(x % pool.len() as u64) as usize].clone())
    }

    /// 다음 곡으로 넘어가며 들은 곡을 기억 (랜덤 PREV 용)
    fn advance(&mut self, current: &str, next: &str, now: i64, out: &mut Out) {
        if self.shuffle {
            self.history.push(current.to_string());
            if self.history.len() > 200 {
                self.history.remove(0);
            }
            if self.history.len() >= self.queue.len() {
                // 한 바퀴 다 돌았다 — 다시 섞되 방금 곡은 기억
                let last = self.history.pop();
                self.history.clear();
                if let Some(l) = last {
                    self.history.push(l);
                }
            }
        }
        self.load(next, now, out);
    }

    fn load_keep_history(&mut self, id: &str, now: i64, out: &mut Out) {
        self.load(id, now, out);
    }

    /// 테이프 감기 — 한 면이 다 감기면 뒤집어 반대로
    fn wind(&mut self, d: i64, now: i64) {
        self.tape_ms += d;
        if self.tape_ms >= SIDE_MS {
            self.tape_ms -= SIDE_MS;
            self.side_b = !self.side_b;
            self.note(now, if self.side_b { "테이프 끝 — B면으로 뒤집어 반대로 감기" } else { "테이프 끝 — A면으로 뒤집어 반대로 감기" });
        }
        if self.tape_ms < 0 {
            self.tape_ms = 0;
        }
    }

    fn restart(&mut self, out: &mut Out) {
        out.push("SEEKTO", "0");
        out.push("JS", "play");
        self.pos = 0;
        self.counter_base = 0;
        self.want = true;
        self.sync_service(out);
    }

    /// 화면이 보여 줄 테이프만 바꾼다(장착하지 않음) — 앱을 처음 열었을 때 마지막 테이프
    pub fn select(&mut self, id: &str) {
        if !self.loaded {
            self.current = Some(id.to_string());
        }
    }

    fn set_want(&mut self, v: bool, now: i64, out: &mut Out) {
        if self.want != v {
            self.note(now, if v { "듣는 중으로" } else { "듣기 멈춤 (사용자)" });
        }
        self.want = v;
        self.sync_service(out);
    }

    /// 알림·잠금은 영상의 순간 상태가 아니라 '듣고 싶은지'를 따른다
    fn sync_service(&mut self, out: &mut Out) {
        if self.current.is_none() || self.service_on == self.want {
            return;
        }
        self.service_on = self.want;
        out.push("SERVICE", if self.want { "1" } else { "0" });
    }

    fn poll(&mut self, p: &[&str], now: i64, out: &mut Out) {
        let pos = num(p.get(1));
        let dur = num(p.get(2));
        let playing = flag(p.get(3));
        let has_video = flag(p.get(4));
        let ad = flag(p.get(5));
        if has_video && playing != self.playing {
            let msg = if playing {
                format!("재생 중 ({}초)", pos / 1000)
            } else {
                format!("멈춤 감지 ({}초, 광고={})", pos / 1000, ad as u8)
            };
            self.note(now, &msg);
        }
        if ad != self.ad && has_video {
            self.note(now, if ad { "광고 시작" } else { "광고 끝" });
        }
        // 곡 길이 — 광고가 아닐 때 처음 안 길이를 한 번 알린다 (목록에 3:05 처럼 적는다)
        if self.loaded && has_video && !ad && dur > 0 && !self.dur_told {
            if let Some(id) = self.current.clone() {
                out.push("DUR", &format!("{}\t{}", id, (dur + 500) / 1000));
                self.dur_told = true;
            }
        }
        // 테이프 감기 — 실제로 흐른 만큼 (되감기·빨리감기도 그만큼), 광고는 빼고
        if self.loaded && has_video && !ad {
            let d = pos - self.last_pos;
            if d.abs() < JUMP_MS {
                self.wind(d, now);
            }
            self.last_pos = pos;
        }
        self.pos = pos;
        self.dur = dur;
        self.playing = playing;
        self.has_video = has_video;
        self.ad = ad;
        // 유튜브가 스스로 다시 틀었으면(예: 계속 시청 '예') 듣는 중으로 본다
        if playing && !self.want && self.loaded {
            self.want = true;
            self.note(now, "다시 듣는 중 (재생기가 스스로 재생)");
        }
        self.sync_service(out);
        if self.loaded && !has_video && now - self.loaded_at > NO_VIDEO_MS && now - self.last_error_at > NO_VIDEO_MS {
            self.last_error_at = now;
            self.note(now, "15초째 영상이 안 잡힘");
            out.push("MSG", "유튜브 재생을 시작하지 못했어요");
        }
    }

    /// 곡 끝 신호가 진짜인지 판단하고, 진짜면 다음 곡으로
    fn ended(&mut self, now: i64, out: &mut Out) {
        let near_end = self.dur <= 0 || self.pos >= self.dur - END_SLACK_MS;
        let just_started = now - self.loaded_at < JUST_STARTED_MS;
        if !self.loaded || self.ad || !near_end || just_started {
            let msg = format!(
                "곡 끝 신호 무시 (광고={} 위치={}/{}초 막튼직후={})",
                self.ad as u8,
                self.pos / 1000,
                self.dur / 1000,
                just_started as u8
            );
            self.note(now, &msg);
            return;
        }
        let current = match self.current.clone() {
            Some(c) => c,
            None => return,
        };
        self.finish_song(&current, now, false, out);
    }

    fn note(&mut self, now: i64, text: &str) {
        let line = format!("{}  {}", clock(now, self.tz_offset_min), text.chars().take(160).collect::<String>());
        self.log.push_back(line);
        while self.log.len() > LOG_MAX {
            self.log.pop_front();
        }
    }
}

/// 재생 목록에서 다음 장 — 한 장뿐이면 그 장, 목록에 없으면 첫 장
pub fn next_in(queue: &[String], current: &str) -> Option<String> {
    if queue.is_empty() {
        return None;
    }
    if queue.len() == 1 {
        return Some(queue[0].clone());
    }
    match queue.iter().position(|x| x == current) {
        Some(i) => Some(queue[(i + 1) % queue.len()].clone()),
        None => Some(queue[0].clone()),
    }
}

/// 재생 목록에서 이전 장 — 첫 장이면 마지막 장으로
pub fn prev_in(queue: &[String], current: &str) -> Option<String> {
    if queue.is_empty() {
        return None;
    }
    match queue.iter().position(|x| x == current) {
        Some(0) => queue.last().cloned(),
        Some(i) => Some(queue[i - 1].clone()),
        None => Some(queue[0].clone()),
    }
}

/// 시:분:초.밀리초 (now 는 1970년부터 밀리초, 시간대는 분)
fn clock(now: i64, tz_min: i64) -> String {
    if now <= 0 {
        return "--:--:--".to_string();
    }
    let local = now + tz_min * 60_000;
    let ms = local.rem_euclid(1000);
    let secs = local.div_euclid(1000).rem_euclid(86_400);
    let mut s = String::new();
    let _ = write!(s, "{:02}:{:02}:{:02}.{:03}", secs / 3600, (secs / 60) % 60, secs % 60, ms);
    s
}

/// 카운터 글자 MM:SS (99:59 에서 멈춤)
pub fn counter_text(ms: i64) -> String {
    let total = (ms.max(0) / 1000).min(99 * 60 + 59);
    format!("{:02}:{:02}", total / 60, total % 60)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn actions(out: &str) -> Vec<String> {
        out.lines().filter(|l| !l.starts_with("STATE")).map(|s| s.to_string()).collect()
    }

    fn state(out: &str) -> Vec<String> {
        out.lines().find(|l| l.starts_with("STATE")).unwrap().split('\t').map(|s| s.to_string()).collect()
    }

    const T0: i64 = 1_765_350_000_000;

    #[test]
    fn play_loads_and_keeps_awake() {
        let mut d = Deck::new();
        let out = d.handle(&format!("play\tAAA\tAAA,BBB\t{T0}"));
        let a = actions(&out);
        assert!(a.contains(&"LOAD\tAAA".to_string()));
        assert!(a.contains(&"SERVICE\t1".to_string()));
        assert!(a.contains(&"POLL\t1".to_string()));
        assert_eq!(state(&out)[7], "AAA");
    }

    #[test]
    fn brief_pause_does_not_release_lock() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA\t{T0}"));
        d.handle(&format!("poll\t5000\t200000\t1\t1\t0\t{}", T0 + 6000));
        // 버퍼링·광고로 잠깐 멈칫
        let out = d.handle(&format!("poll\t5000\t200000\t0\t1\t0\t{}", T0 + 7000));
        assert!(!actions(&out).iter().any(|l| l == "SERVICE\t0"), "잠금이 풀리면 안 된다");
        assert_eq!(state(&out)[4], "1"); // want
    }

    #[test]
    fn user_pause_releases_lock() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA\t{T0}"));
        d.handle(&format!("poll\t5000\t200000\t1\t1\t0\t{}", T0 + 6000));
        let out = d.handle(&format!("toggle\t\t{}", T0 + 7000));
        let a = actions(&out);
        assert!(a.contains(&"JS\tpause".to_string()));
        assert!(a.contains(&"SERVICE\t0".to_string()));
    }

    #[test]
    fn ad_end_is_not_song_end() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA,BBB\t{T0}"));
        d.handle(&format!("poll\t60000\t200000\t1\t1\t1\t{}", T0 + 60_000));
        let out = d.handle(&format!("ended\t{}", T0 + 61_000));
        assert!(!actions(&out).iter().any(|l| l.starts_with("LOAD")));
    }

    #[test]
    fn mid_song_end_signal_is_ignored() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA,BBB\t{T0}"));
        d.handle(&format!("poll\t60000\t200000\t1\t1\t0\t{}", T0 + 60_000));
        let out = d.handle(&format!("ended\t{}", T0 + 61_000));
        assert!(!actions(&out).iter().any(|l| l.starts_with("LOAD")));
    }

    #[test]
    fn real_end_goes_next() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA,BBB\t{T0}"));
        d.handle(&format!("poll\t198000\t200000\t1\t1\t0\t{}", T0 + 200_000));
        let out = d.handle(&format!("ended\t{}", T0 + 201_000));
        assert!(actions(&out).contains(&"LOAD\tBBB".to_string()));
        assert!(!actions(&out).iter().any(|l| l == "SERVICE\t0"), "다음 곡으로 넘어갈 때 잠금 유지");
    }

    #[test]
    fn single_tape_restarts() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA\t{T0}"));
        d.handle(&format!("poll\t199000\t200000\t1\t1\t0\t{}", T0 + 200_000));
        let out = d.handle(&format!("ended\t{}", T0 + 201_000));
        let a = actions(&out);
        assert!(a.contains(&"SEEKTO\t0".to_string()));
        assert!(a.contains(&"JS\tplay".to_string()));
    }

    #[test]
    fn just_started_end_is_ignored() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA,BBB\t{T0}"));
        let out = d.handle(&format!("ended\t{}", T0 + 1000));
        assert!(!actions(&out).iter().any(|l| l.starts_with("LOAD")));
    }

    #[test]
    fn hidden_keeps_polling_while_listening() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA\t{T0}"));
        let out = d.handle(&format!("hidden\t{}", T0 + 1000));
        assert!(!actions(&out).iter().any(|l| l == "POLL\t0"));
        d.handle(&format!("toggle\t\t{}", T0 + 2000)); // 아직 playing=false 라 재생 쪽으로
        d.handle(&format!("pause\t{}", T0 + 3000));
        let out = d.handle(&format!("hidden\t{}", T0 + 4000));
        assert!(actions(&out).iter().any(|l| l == "POLL\t0"));
    }

    #[test]
    fn counter_reset_and_stop() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA\t{T0}"));
        d.handle(&format!("poll\t84000\t200000\t1\t1\t0\t{}", T0 + 90_000));
        d.handle(&format!("reset\t{}", T0 + 90_100));
        let out = d.handle(&format!("poll\t86000\t200000\t1\t1\t0\t{}", T0 + 92_000));
        assert_eq!(state(&out)[1], "2000");
        let out = d.handle(&format!("stop\t{}", T0 + 93_000));
        assert_eq!(state(&out)[1], "0");
        assert!(actions(&out).contains(&"SEEKTO\t0".to_string()));
    }

    #[test]
    fn toggle_without_tape_asks_mic() {
        let mut d = Deck::new();
        let out = d.handle(&format!("toggle\t\t{T0}"));
        assert!(actions(&out).contains(&"MIC".to_string()));
    }

    #[test]
    fn toggle_with_selected_tape_loads_it() {
        let mut d = Deck::new();
        d.select("CCC");
        let out = d.handle(&format!("toggle\tCCC,DDD\t{T0}"));
        assert!(actions(&out).contains(&"LOAD\tCCC".to_string()));
    }

    #[test]
    fn no_video_warns_once_per_15s() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA\t{T0}"));
        let out = d.handle(&format!("poll\t0\t0\t0\t0\t0\t{}", T0 + 16_000));
        assert!(actions(&out).iter().any(|l| l.starts_with("MSG")));
        let out = d.handle(&format!("poll\t0\t0\t0\t0\t0\t{}", T0 + 17_000));
        assert!(!actions(&out).iter().any(|l| l.starts_with("MSG")));
    }

    #[test]
    fn fullscreen_toggles_and_log_dumps() {
        let mut d = Deck::new();
        let out = d.handle(&format!("fullscreen\t{T0}"));
        assert!(actions(&out).contains(&"FULLSCREEN\t1".to_string()));
        d.handle(&format!("log\t페이지 시작\t{T0}"));
        let out = d.handle("logdump\t0");
        assert!(out.contains("페이지 시작"));
    }

    #[test]
    fn prev_restarts_after_3s_else_previous() {
        let mut d = Deck::new();
        d.handle(&format!("play\tBBB\tAAA,BBB,CCC\t{T0}"));
        d.handle(&format!("poll\t60000\t200000\t1\t1\t0\t{}", T0 + 60_000));
        let out = d.handle(&format!("prev\t{}", T0 + 61_000));
        assert!(actions(&out).contains(&"SEEKTO\t0".to_string()));
        d.handle(&format!("poll\t1000\t200000\t1\t1\t0\t{}", T0 + 62_000));
        let out = d.handle(&format!("prev\t{}", T0 + 62_500));
        assert!(actions(&out).contains(&"LOAD\tAAA".to_string()));
    }

    #[test]
    fn next_goes_forward_and_wraps() {
        let mut d = Deck::new();
        d.handle(&format!("play\tCCC\tAAA,BBB,CCC\t{T0}"));
        let out = d.handle(&format!("next\t{}", T0 + 1000));
        assert!(actions(&out).contains(&"LOAD\tAAA".to_string()));
        assert!(!actions(&out).iter().any(|l| l == "SERVICE\t0"));
    }

    #[test]
    fn leaving_app_pauses_only_when_background_play_off() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA\t{T0}"));
        d.handle(&format!("poll\t5000\t200000\t1\t1\t0\t{}", T0 + 6000));
        let out = d.handle(&format!("left\t{}", T0 + 7000));
        assert!(!actions(&out).contains(&"JS\tpause".to_string()), "켜져 있으면 계속");
        let out = d.handle(&format!("bgplay\t{}", T0 + 8000));
        assert!(actions(&out).contains(&"BGPLAY\t0".to_string()));
        assert_eq!(state(&out)[9], "0");
        let out = d.handle(&format!("left\t{}", T0 + 9000));
        assert!(actions(&out).contains(&"JS\tpause".to_string()), "꺼져 있으면 멈춤");
        assert!(actions(&out).contains(&"SERVICE\t0".to_string()));
    }

    #[test]
    fn repeat_one_restarts_instead_of_next() {
        let mut d = Deck::new();
        d.handle(&format!("play\tAAA\tAAA,BBB\t{T0}"));
        let out = d.handle(&format!("repeat\t{}", T0 + 1000));
        assert!(actions(&out).contains(&"REPEAT\t1".to_string()));
        assert_eq!(state(&out)[10], "1");
        d.handle(&format!("poll\t198000\t200000\t1\t1\t0\t{}", T0 + 200_000));
        let out = d.handle(&format!("ended\t{}", T0 + 201_000));
        let a = actions(&out);
        assert!(a.contains(&"SEEKTO\t0".to_string()));
        assert!(!a.iter().any(|l| l.starts_with("LOAD")), "반복이면 다음 곡으로 가지 않는다");
        // NEXT 는 반복 중에도 다음 곡
        let out = d.handle(&format!("next\t{}", T0 + 202_000));
        assert!(actions(&out).contains(&"LOAD\tBBB".to_string()));
    }

    #[test]
    fn shuffle_plays_every_tape_once_before_repeating() {
        let mut d = Deck::new();
        d.handle(&format!("init\t540\t0\t1\t0\t0\t{T0}"));
        d.handle(&format!("play\tA\tA,B,C,D,E\t{T0}"));
        let out = d.handle(&format!("shuffle\t{}", T0 + 10));
        assert!(actions(&out).contains(&"SHUFFLE\t1".to_string()));
        assert_eq!(state(&out)[11], "1");
        let mut seen = vec!["A".to_string()];
        for i in 0..4 {
            let out = d.handle(&format!("next\t{}", T0 + 1000 * (i + 1)));
            let id = actions(&out).iter().find(|l| l.starts_with("LOAD")).unwrap().split('\t').nth(1).unwrap().to_string();
            assert!(!seen.contains(&id), "한 바퀴 안에서 같은 곡이 또 나오면 안 된다: {id} {seen:?}");
            seen.push(id);
        }
        assert_eq!(seen.len(), 5);
        // PREV(3초 안) → 방금 듣던 곡
        let before = seen[3].clone();
        let out = d.handle(&format!("prev\t{}", T0 + 9000));
        assert!(actions(&out).contains(&format!("LOAD\t{before}")));
    }

    #[test]
    fn repeat_beats_shuffle_at_song_end() {
        let mut d = Deck::new();
        d.handle(&format!("play\tA\tA,B,C\t{T0}"));
        d.handle(&format!("shuffle\t{}", T0 + 10));
        d.handle(&format!("repeat\t{}", T0 + 20));
        d.handle(&format!("poll\t198000\t200000\t1\t1\t0\t{}", T0 + 200_000));
        let out = d.handle(&format!("ended\t{}", T0 + 201_000));
        assert!(!actions(&out).iter().any(|l| l.starts_with("LOAD")));
    }

    #[test]
    fn mic_pauses_and_resumes_when_nothing_heard() {
        let mut d = Deck::new();
        d.handle(&format!("play\tA\tA\t{T0}"));
        d.handle(&format!("poll\t5000\t200000\t1\t1\t0\t{}", T0 + 6000));
        let out = d.handle(&format!("listen\t{}", T0 + 7000));
        assert!(actions(&out).contains(&"JS\tpause".to_string()));
        assert!(!actions(&out).iter().any(|l| l == "SERVICE\t0"), "듣는 동안 알림·잠금은 그대로");
        let out = d.handle(&format!("listen_end\t0\t{}", T0 + 9000));
        assert!(actions(&out).contains(&"JS\tplay".to_string()));
    }

    #[test]
    fn mic_found_but_no_results_resumes() {
        let mut d = Deck::new();
        d.handle(&format!("play\tA\tA\t{T0}"));
        d.handle(&format!("poll\t5000\t200000\t1\t1\t0\t{}", T0 + 6000));
        d.handle(&format!("listen\t{}", T0 + 7000));
        let out = d.handle(&format!("listen_end\t1\t{}", T0 + 9000));
        assert!(!actions(&out).contains(&"JS\tplay".to_string()));
        let out = d.handle(&format!("results\t1\t0\t\t\t{}", T0 + 10_000));
        assert!(actions(&out).contains(&"JS\tplay".to_string()));
    }

    #[test]
    fn mic_found_and_results_load_new_song() {
        let mut d = Deck::new();
        d.handle(&format!("play\tA\tA\t{T0}"));
        d.handle(&format!("poll\t5000\t200000\t1\t1\t0\t{}", T0 + 6000));
        d.handle(&format!("listen\t{}", T0 + 7000));
        d.handle(&format!("listen_end\t1\t{}", T0 + 9000));
        let out = d.handle(&format!("results\t1\t2\tB\tB,C\t{}", T0 + 10_000));
        assert!(actions(&out).contains(&"LOAD\tB".to_string()));
    }

    #[test]
    fn screen_kind_by_ratio() {
        let mut d = Deck::new();
        let out = d.handle(&format!("layout\t411\t915\t{T0}"));
        assert!(out.lines().any(|l| l == "KIND\tlong"), "{out}");
        let out = d.handle(&format!("layout\t750\t832\t{T0}"));
        assert!(out.lines().any(|l| l == "KIND\twide"), "{out}");
    }

    #[test]
    fn mode_cycles_shuffle_all_once() {
        let mut d = Deck::new();
        let out = d.handle(&format!("mode\t{T0}"));
        assert!(out.lines().any(|l| l == "MODE\tO"), "처음 A → O: {out}");
        assert_eq!(state(&out)[16], "O");
        let out = d.handle(&format!("mode\t{T0}"));
        assert!(out.lines().any(|l| l == "MODE\tS"));
        assert_eq!(state(&out)[11], "1", "셔플 켜짐");
        let out = d.handle(&format!("mode\t{T0}"));
        assert!(out.lines().any(|l| l == "MODE\tA"));
    }

    #[test]
    fn one_way_stops_at_list_end() {
        let mut d = Deck::new();
        d.handle(&format!("init\t540\t0\t1\t0\t0\t0\tA\t0\tO\t{T0}"));
        d.handle(&format!("play\tB\tA,B\t{T0}"));
        d.handle(&format!("poll\t199000\t200000\t1\t1\t0\t{}", T0 + 60_000));
        let out = d.handle(&format!("ended\t{}", T0 + 61_000));
        assert!(!out.contains("LOAD"), "마지막 곡 뒤엔 멈춤: {out}");
        assert_eq!(state(&out)[4], "0", "듣기 멈춤");
    }

    #[test]
    fn foreign_video_brings_back_my_tape() {
        let mut d = Deck::new();
        d.handle(&format!("play\tX\tX\t{T0}"));
        d.handle(&format!("poll\t5000\t200000\t1\t1\t0\t{}", T0 + 5000));
        // 한 장뿐 + 전체 반복 → 내 곡을 다시 싣는다
        let out = d.handle(&format!("foreign\tZZZ\t{}", T0 + 210_000));
        assert!(out.lines().any(|l| l == "LOAD\tX"), "{out}");
        // 곧바로 또 와도 한 번만
        let out = d.handle(&format!("foreign\tZZZ\t{}", T0 + 211_000));
        assert!(!out.contains("LOAD"), "{out}");
    }

    #[test]
    fn song_length_is_told_once_and_not_from_ads() {
        let mut d = Deck::new();
        d.handle(&format!("play\tX\tX\t{T0}"));
        // 광고 중 길이(30초)는 알리지 않는다
        let out = d.handle(&format!("poll\t1000\t30000\t1\t1\t1\t{}", T0 + 1000));
        assert!(!out.contains("DUR"), "{out}");
        let out = d.handle(&format!("poll\t2000\t185400\t1\t1\t0\t{}", T0 + 2000));
        assert!(out.lines().any(|l| l == "DUR\tX\t185"), "{out}");
        let out = d.handle(&format!("poll\t3000\t185400\t1\t1\t0\t{}", T0 + 3000));
        assert!(!out.contains("DUR"), "한 번만: {out}");
    }

    #[test]
    fn counter_tap_shows_remaining_time() {
        let mut d = Deck::new();
        d.handle(&format!("play\tX\tX\t{T0}"));
        d.handle(&format!("poll\t60000\t200000\t1\t1\t0\t{}", T0 + 1000));
        let out = d.handle(&format!("remain\t{}", T0 + 1100));
        assert!(out.lines().any(|l| l == "REMAIN\t1"));
        let st = state(&out);
        assert_eq!(st[14], "1");
        assert_eq!(st[15], "140000");
        let out = d.handle(&format!("remain\t{}", T0 + 1200));
        assert_eq!(state(&out)[15], "60000");
    }

    #[test]
    fn reordered_rack_changes_next_song() {
        let mut d = Deck::new();
        d.handle(&format!("play\tB\tA,B,C\t{T0}"));
        // 원래 순서면 B 다음은 C — 순서를 C,B,A 로 바꾸면 B 다음은 A
        d.handle(&format!("queue\tC,B,A\t{}", T0 + 10));
        let out = d.handle(&format!("next\t{}", T0 + 20));
        assert!(out.lines().any(|l| l == "LOAD\tA"), "{out}");
    }

    #[test]
    fn tape_winds_with_listening_and_flips_to_b() {
        let mut d = Deck::new();
        // 59분 59초까지 감긴 A면에서 시작
        d.handle(&format!("init\t540\t0\t1\t0\t0\t{}\tA\t{T0}", SIDE_MS - 2000));
        d.handle(&format!("play\tX\tX\t{T0}"));
        let mut t = T0;
        for k in 1..=6 {
            t += 1000;
            d.handle(&format!("poll\t{}\t200000\t1\t1\t0\t{t}", k * 1000));
        }
        let out = d.handle(&format!("poll\t6500\t200000\t1\t1\t0\t{}", t + 500));
        let st = state(&out);
        assert_eq!(st[13], "B", "다 감기면 B면");
        assert!(st[12].parse::<i64>().unwrap() < 10_000);
    }

    #[test]
    fn ads_and_song_jumps_do_not_wind_tape() {
        let mut d = Deck::new();
        d.handle(&format!("play\tX\tX,Y\t{T0}"));
        d.handle(&format!("poll\t3000\t200000\t1\t1\t0\t{}", T0 + 3000));
        d.handle(&format!("poll\t15000\t30000\t1\t1\t1\t{}", T0 + 4000));   // 광고
        let out = d.handle(&format!("poll\t180000\t200000\t1\t1\t0\t{}", T0 + 5000)); // 큰 점프
        assert_eq!(state(&out)[12], "3000");
    }

    #[test]
    fn prev_from_first_goes_last() {
        assert_eq!(prev_in(&["A".into(), "B".into()], "A"), Some("B".to_string()));
    }

    #[test]
    fn clock_is_korea_time() {
        // 2025-12-10 07:00:00 UTC → 16:00:00 KST
        assert_eq!(clock(1_765_350_000_000, 9 * 60), "16:00:00.000");
    }

    #[test]
    fn counter_text_caps() {
        assert_eq!(counter_text(84_000), "01:24");
        assert_eq!(counter_text(999_999_999), "99:59");
    }
}
