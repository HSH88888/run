//! MyTape 판단 엔진 (순수 Rust, 외부 크레이트 없음)
//!
//! 두 가지 일만 한다.
//!  1. `refine_query` — "아이유 좋은날 틀어줘" → "아이유 좋은날"
//!     말로 시킨 껍데기("틀어줘·재생해줘·노래")를 떼어 유튜브에 넣을 검색어로 만든다.
//!  2. `pick_best` — 검색 결과 후보들 중에서 지금 들을 만한 **원곡·공식 음원** 하나를 고른다.
//!     리액션·쇼츠·10시간 반복·가사 낭독·커버·플레이리스트를 깎고, 공식 채널·음원 채널·
//!     적당한 길이(1분 40초~8분)를 올린다.
//!
//! 폰(arm64)에서는 JNI 로 부르고(jni_shim.c), 컴퓨터 시험에서는 같은 함수를 직접 부른다.

use std::os::raw::c_int;
use std::sync::Mutex;

pub mod deck;
pub mod layout;
pub mod tilt;

/// 앱 전체에 데크 두뇌는 하나
static DECK: Mutex<Option<deck::Deck>> = Mutex::new(None);

/// 기준 자세(ref) 대비 지금 자세(cur)의 상대 기울기 — [pitch, roll] (도).
/// 화면 법선만 쓰므로 짐벌락이 없고, 어느 자세에서 시작해도 0 에서 출발한다.
#[no_mangle]
pub extern "C" fn mytape_tilt(refq: *const f32, curq: *const f32, out: *mut f32) {
    if refq.is_null() || curq.is_null() || out.is_null() {
        return;
    }
    let r = unsafe { [*refq, *refq.add(1), *refq.add(2), *refq.add(3)] };
    let c = unsafe { [*curq, *curq.add(1), *curq.add(2), *curq.add(3)] };
    let (pitch, roll) = tilt::tilt(r, c);
    unsafe {
        *out = pitch;
        *out.add(1) = roll;
    }
}

/// 데크 두뇌에 사건 한 줄을 넘기고 할 일을 받는다 (UTF-16). 돌려준 메모리는 mytape_free16 으로 푼다.
#[no_mangle]
pub extern "C" fn mytape_deck16(ptr: *const u16, len: c_int, out_len: *mut c_int) -> *mut u16 {
    let input = String::from_utf16_lossy(unsafe { u16_slice(ptr, len) });
    let reply = {
        let mut guard = match DECK.lock() {
            Ok(g) => g,
            Err(poisoned) => poisoned.into_inner(),
        };
        let d = guard.get_or_insert_with(deck::Deck::new);
        d.handle(&input)
    };
    // 길이 = 용량이 되도록 상자에 담아 넘긴다 (mytape_free16 이 같은 크기로 푼다)
    let boxed: Box<[u16]> = reply.encode_utf16().collect::<Vec<u16>>().into_boxed_slice();
    let n = boxed.len();
    if !out_len.is_null() {
        unsafe { *out_len = n as c_int };
    }
    if n == 0 {
        return std::ptr::null_mut();
    }
    Box::into_raw(boxed) as *mut u16
}

pub const VERSION: &str = "1.0.0";

/// 검색어에서 떼어 낼 말 — 사용자가 "시키는" 말이지 곡 이름이 아니다.
const COMMANDS: &[&str] = &[
    "틀어줘", "틀어", "틀어줄래", "틀어주세요", "틀어줘요", "틀어봐",
    "재생해줘", "재생해", "재생", "재생해줄래", "재생해주세요", "재생시켜줘",
    "플레이해줘", "플레이", "play", "please", "좀", "제발", "빨리",
    "들려줘", "들려", "들려줄래", "들려주세요", "듣고싶어", "듣고", "싶어",
    "켜줘", "켜", "찾아줘", "찾아", "검색해줘", "검색해", "검색", "불러줘", "불러와",
    "유튜브", "유튜브에서", "youtube", "유튭", "노래좀", "곡좀",
];

/// 내용어가 따로 있을 때만 떼는 껍데기 명사
const SHELL_NOUNS: &[&str] = &[
    "노래", "음악", "곡", "동영상", "영상", "뮤직", "music", "song", "songs", "video",
];

/// 점수를 올리는 표시 — 공식·음원·뮤직비디오
const GOOD: &[(&str, i32)] = &[
    ("official", 20), ("공식", 16), ("topic", 26), ("audio", 14), ("음원", 16),
    ("mv", 16), ("뮤직비디오", 16), ("music video", 16), ("1thek", 18), ("오피셜", 16),
];

/// 무대·라이브 — 원곡 다음으로 좋다
const LIVE: &[(&str, i32)] = &[("live", 6), ("라이브", 6), ("콘서트", 4), ("concert", 4)];

/// 깎는 표시 (강한 것부터)
const BAD: &[(&str, i32)] = &[
    ("reaction", -80), ("리액션", -80), ("리액", -80), ("reacts", -70), ("리액트", -60),
    ("1시간", -58), ("10시간", -58), ("한시간", -58), ("1 hour", -58), ("10 hours", -58),
    ("hours", -50), ("hour loop", -58), ("반복", -50), ("무한", -50), ("loop", -40),
    ("커버", -52), ("cover", -52), ("covered", -50),
    ("노래방", -52), ("karaoke", -52), ("반주", -48), ("instrumental", -48), ("inst.", -40),
    ("mr", -30), ("엠알", -40),
    ("튜토리얼", -45), ("tutorial", -45), ("레슨", -45), ("lesson", -45),
    ("안무", -45), ("choreography", -45), ("dance practice", -45), ("강의", -45),
    ("플레이리스트", -38), ("playlist", -38), ("모음", -30), ("compilation", -38),
    ("선곡", -35), ("mix", -28), ("bgm", -35), ("라디오", -30), ("radio", -30),
    ("slowed", -32), ("reverb", -32), ("8d", -28), ("sped up", -30), ("speed up", -30),
    ("nightcore", -35), ("틱톡", -30), ("tiktok", -30), ("shorts", -60), ("#short", -50),
    ("가사", -12), ("lyrics", -12), ("lyric", -12), ("해석", -15), ("자막", -12),
    ("remix", -14), ("리믹스", -14), ("parody", -40), ("패러디", -40),
    ("ai ", -40), ("ai커버", -55), ("ai cover", -55),
];

/// 한 후보 — 앱이 검색 결과에서 뽑아 넘긴다.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Candidate {
    pub title: String,
    pub channel: String,
    pub duration: i32, // 초. 모르면 0
    pub short: bool,   // /shorts/ 링크로 찾은 것
}

// ------------------------------------------------------------------ 검색어 다듬기

/// 사용자가 말한 그대로에서 시키는 말을 떼고 검색어만 남긴다.
pub fn refine_query(input: &str) -> String {
    let cleaned = strip_noise(input);
    let trimmed = cleaned.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let tokens: Vec<String> = trimmed.split_whitespace().map(|s| s.to_string()).collect();
    let content: Vec<String> = tokens
        .iter()
        .filter(|t| !is_command(&t.to_lowercase()))
        .cloned()
        .collect();

    // 시키는 말만 있었다면 원래 말을 그대로 쓴다
    if content.is_empty() {
        return trimmed.to_string();
    }
    let without_shell: Vec<String> = content
        .iter()
        .filter(|t| !SHELL_NOUNS.contains(&t.to_lowercase().as_str()))
        .cloned()
        .collect();
    // "그 노래" 처럼 껍데기만 남는 경우를 막는다 — 남는 말에 두 글자 이상이 있어야 뺀다
    let usable = !without_shell.is_empty()
        && without_shell.iter().any(|t| t.chars().count() >= 2);
    let result = if usable { without_shell } else { content };
    result.join(" ")
}

fn is_command(low: &str) -> bool {
    if COMMANDS.contains(&low) {
        return true;
    }
    // "틀어줄래요·재생해주세요" 처럼 동사 + 부탁 꼬리
    let stems = [
        "틀어", "재생", "플레이", "들려", "켜", "찾아", "검색", "불러", "play", "켜줘",
    ];
    let tails = ["줘", "줄래", "주세요", "줘요", "봐", "줄", "달라", "주라"];
    if low.chars().count() > 7 {
        return false;
    }
    stems.iter().any(|s| low.starts_with(s)) && tails.iter().any(|t| low.ends_with(t))
}

/// 따옴표·군더더기 문장부호를 턴다.
fn strip_noise(input: &str) -> String {
    let mut s = String::with_capacity(input.len());
    let mut last_space = true;
    for ch in input.chars() {
        let drop = matches!(
            ch,
            '"' | '\'' | '`' | '“' | '”' | '‘' | '’' | '「' | '」' | '『' | '』'
        );
        if drop {
            continue;
        }
        if ch.is_whitespace() {
            if !last_space {
                s.push(' ');
                last_space = true;
            }
            continue;
        }
        s.push(ch);
        last_space = false;
    }
    let s = s.trim();
    let trimmed = s.trim_end_matches(|c: char| {
        matches!(c, '.' | ',' | '!' | '?' | '~' | '…' | '·' | ':' | ';' | '。' | '、')
    });
    trimmed.trim().to_string()
}

// ------------------------------------------------------------------ 후보 고르기

fn has(haystack: &str, needle: &str) -> bool {
    haystack.contains(needle)
}

/// 띄어쓰기로 떨어진 낱말인지 (예: "mr" 이 "mr." 로만 있을 때)
fn has_word(haystack: &str, needle: &str) -> bool {
    let padded = format!(" {} ", haystack.replace(['.', ',', '(', ')', '[', ']', '-', '|', '/'], " "));
    padded.contains(&format!(" {} ", needle))
}

/// 후보 하나의 점수. 높을수록 지금 듣기 좋다.
pub fn score(c: &Candidate, query: &str) -> i32 {
    let title = c.title.to_lowercase();
    let channel = c.channel.to_lowercase();
    let tokens: Vec<String> = query
        .to_lowercase()
        .split_whitespace()
        .filter(|t| !t.is_empty())
        .map(|t| t.to_string())
        .collect();

    let mut s: i32 = 0;

    // 곡 이름이 제목에 들어 있는가 (제일 중요한 신호)
    let mut hits = 0;
    for t in &tokens {
        if title.contains(t.as_str()) {
            hits += 1;
        }
    }
    s += (hits.min(4) as i32) * 12;
    if let Some(first) = tokens.first() {
        if title.starts_with(first.as_str()) {
            s += 8;
        }
    }
    // 채널 이름이 검색어와 겹치면 (가수 채널일 가능성)
    let mut chits = 0;
    for t in &tokens {
        if channel.contains(t.as_str()) {
            chits += 1;
        }
    }
    s += (chits.min(3) as i32) * 6;

    if c.short {
        s -= 70;
    }

    for (k, v) in GOOD {
        if has(&title, k) || has(&channel, k) {
            s += v;
        }
    }
    // "Topic" 은 유튜브가 만들어 준 공식 음원 채널이다 — 가장 믿을 만하다
    if has(&channel, " - topic") || channel.ends_with("topic") {
        s += 10;
    }
    for (k, v) in LIVE {
        if has(&title, k) {
            s += v;
        }
    }
    for (k, v) in BAD {
        let hit = if k.len() <= 4 && k.chars().all(|c| c.is_ascii_alphabetic()) {
            has_word(&title, k)
        } else {
            has(&title, k)
        };
        if hit {
            s += v;
        }
    }

    // 길이 — 노래 한 곡은 대개 1분 40초에서 8분 사이
    s += match c.duration {
        0 => 0,
        1..=59 => -48,
        60..=99 => 6,
        100..=480 => 22,
        481..=900 => 4,
        901..=1800 => -18,
        _ => -44,
    };
    s
}

/// 가장 좋은 후보의 자리. 후보가 없으면 None. 같은 점수면 유튜브 순서(앞)를 따른다.
pub fn pick_best(candidates: &[Candidate], query: &str) -> Option<usize> {
    if candidates.is_empty() {
        return None;
    }
    let mut best = 0usize;
    let mut best_score = i32::MIN;
    for (i, c) in candidates.iter().enumerate() {
        let s = score(c, query);
        if s > best_score {
            best_score = s;
            best = i;
        }
    }
    Some(best)
}

/// 앱이 넘긴 글자(한 줄에 한 후보: 제목\t채널\t길이\t쇼츠)를 읽는다.
pub fn decode_candidates(packed: &str) -> Vec<Candidate> {
    let mut out = Vec::new();
    for line in packed.split('\n') {
        if line.trim().is_empty() {
            continue;
        }
        let mut it = line.split('\t');
        let title = it.next().unwrap_or("").trim().to_string();
        let channel = it.next().unwrap_or("").trim().to_string();
        let duration = it.next().unwrap_or("0").trim().parse::<i32>().unwrap_or(0);
        let short = matches!(it.next().unwrap_or("0").trim(), "1" | "true" | "yes");
        if title.is_empty() {
            continue;
        }
        out.push(Candidate { title, channel, duration, short });
    }
    out
}

// ------------------------------------------------------------------ C / JNI 다리
// 글자는 UTF-16 으로 받고 돌려준다 (이모지·한글 모두 안전).

fn to_u16_vec(s: &str) -> Vec<u16> {
    s.encode_utf16().collect()
}

unsafe fn u16_slice<'a>(ptr: *const u16, len: c_int) -> &'a [u16] {
    if ptr.is_null() || len <= 0 {
        &[]
    } else {
        std::slice::from_raw_parts(ptr, len as usize)
    }
}

/// 검색어를 다듬어 UTF-16 으로 돌려준다. 돌려준 메모리는 mytape_free16 으로 푼다.
#[no_mangle]
pub extern "C" fn mytape_refine16(ptr: *const u16, len: c_int, out_len: *mut c_int) -> *mut u16 {
    let input = unsafe { u16_slice(ptr, len) };
    let text = String::from_utf16_lossy(input);
    let refined = refine_query(&text);
    let boxed: Box<[u16]> = to_u16_vec(&refined).into_boxed_slice();
    if !out_len.is_null() {
        unsafe { *out_len = boxed.len() as c_int };
    }
    if boxed.is_empty() {
        return std::ptr::null_mut();
    }
    Box::into_raw(boxed) as *mut u16
}

/// 가장 좋은 후보의 자리(0부터). 없으면 -1.
#[no_mangle]
pub extern "C" fn mytape_pick16(ptr: *const u16, len: c_int) -> c_int {
    let input = unsafe { u16_slice(ptr, len) };
    let packed = String::from_utf16_lossy(input);
    let candidates = decode_candidates(&packed);
    match pick_best(&candidates, "") {
        Some(i) => i as c_int,
        None => -1,
    }
}

/// 검색어까지 함께 넘겨 고르는 판 (앱이 쓰는 쪽)
#[no_mangle]
pub extern "C" fn mytape_pick_query16(ptr: *const u16, len: c_int, qptr: *const u16, qlen: c_int) -> c_int {
    let input = unsafe { u16_slice(ptr, len) };
    let query = String::from_utf16_lossy(unsafe { u16_slice(qptr, qlen) });
    let candidates = decode_candidates(&String::from_utf16_lossy(input));
    match pick_best(&candidates, &query) {
        Some(i) => i as c_int,
        None => -1,
    }
}

#[no_mangle]
pub extern "C" fn mytape_free16(ptr: *mut u16, len: c_int) {
    if ptr.is_null() || len <= 0 {
        return;
    }
    unsafe {
        let v = Vec::from_raw_parts(ptr, len as usize, len as usize);
        drop(v);
    }
}

#[no_mangle]
pub extern "C" fn mytape_version() -> c_int {
    // 1.1.0 → 10100 (데크 두뇌 추가)
    10_100
}

// ------------------------------------------------------------------ 시험

#[cfg(test)]
mod tests {
    use super::*;

    fn c(title: &str, channel: &str, duration: i32) -> Candidate {
        Candidate { title: title.into(), channel: channel.into(), duration, short: false }
    }

    #[test]
    fn refines_voice_command() {
        assert_eq!(refine_query("아이유 좋은날 틀어줘"), "아이유 좋은날");
        assert_eq!(refine_query("틀어줘 아이유 좋은날"), "아이유 좋은날");
        assert_eq!(refine_query("새벽 드라이브 노래 재생해줘"), "새벽 드라이브");
        assert_eq!(refine_query("유튜브에서 play dynamite please"), "dynamite");
        assert_eq!(refine_query("  \"밤편지\"  들려줘  "), "밤편지");
        assert_eq!(refine_query("재생해주세요"), "재생해주세요"); // 시키는 말뿐이면 그대로
        assert_eq!(refine_query(""), "");
    }

    #[test]
    fn keeps_real_titles_that_look_like_noise() {
        // '노래' 가 곡 이름의 일부이고 다른 내용어가 없으면 남긴다
        assert_eq!(refine_query("노래"), "노래");
        assert_eq!(refine_query("그 노래"), "그 노래");
    }

    #[test]
    fn official_audio_beats_reaction_and_loops() {
        let list = vec![
            c("IU 좋은날 리액션 (reaction)", "리액션하는사람", 402),
            c("IU - 좋은날 1시간 반복", "루프맨", 3600),
            c("IU (아이유) - 좋은날 Official MV", "1thek", 221),
            c("좋은날 커버 by 김가수", "김가수", 230),
        ];
        assert_eq!(pick_best(&list, "아이유 좋은날"), Some(2));
    }

    #[test]
    fn shorts_are_demoted() {
        let list = vec![
            Candidate { title: "좋은날 #shorts".into(), channel: "shorts남".into(), duration: 22, short: true },
            c("아이유 좋은날 공식 오디오", "IU - Topic", 218),
        ];
        assert_eq!(pick_best(&list, "아이유 좋은날"), Some(1));
    }

    #[test]
    fn ten_hour_loop_loses_to_a_real_song() {
        let list = vec![
            c("lofi hip hop 10 hours", "Radio", 36000),
            c("lofi hip hop radio - beats to relax", "Lofi Girl", 1800),
            c("Nujabes - Feather (Official Audio)", "Nujabes - Topic", 254),
        ];
        assert_eq!(pick_best(&list, "nujabes feather"), Some(2));
    }

    #[test]
    fn title_match_matters() {
        let list = vec![
            c("Some other song", "Channel", 200),
            c("Dynamite (Official Audio)", "BTS - Topic", 199),
        ];
        assert_eq!(pick_best(&list, "dynamite"), Some(1));
    }

    #[test]
    fn duration_band_scores() {
        let song = c("A", "B", 240);
        let short = c("A", "B", 30);
        let long = c("A", "B", 4000);
        assert!(score(&song, "a") > score(&short, "a"));
        assert!(score(&song, "a") > score(&long, "a"));
        // 길이를 모르면 깎지 않는다
        let unknown = c("A", "B", 0);
        assert!(score(&unknown, "a") > score(&short, "a"));
    }

    #[test]
    fn karaoke_and_cover_ranks_below_original() {
        let list = vec![
            c("좋은날 노래방", "금영", 250),
            c("좋은날 (커버)", "커버하는사람", 250),
            c("좋은날", "IU - Topic", 250),
        ];
        assert_eq!(pick_best(&list, "좋은날"), Some(2));
    }

    #[test]
    fn empty_list_has_no_pick() {
        assert_eq!(pick_best(&[], "bts"), None);
    }

    #[test]
    fn decodes_packed_candidates() {
        let packed = "좋은날\tIU - Topic\t221\t0\n\n노래방\t금영\t250\t0\n";
        let list = decode_candidates(packed);
        assert_eq!(list.len(), 2);
        assert_eq!(list[0].title, "좋은날");
        assert_eq!(list[0].duration, 221);
        assert!(!list[0].short);
    }

    #[test]
    fn utf16_bridge_round_trip() {
        let s: Vec<u16> = "아이유 좋은날 틀어줘".encode_utf16().collect();
        let mut out_len: c_int = 0;
        let p = mytape_refine16(s.as_ptr(), s.len() as c_int, &mut out_len);
        assert!(!p.is_null());
        let out = unsafe { std::slice::from_raw_parts(p, out_len as usize) };
        assert_eq!(String::from_utf16_lossy(out), "아이유 좋은날");
        mytape_free16(p, out_len);
    }
}
