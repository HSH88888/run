//! 화면 맞춤 판단 — 화면 폭·높이(dp)를 받아 카세트 사진을 어떻게 놓을지 고른다.
//!
//! 후보 배치마다 점수를 매겨 가장 좋은 것을 고른다 (검색 후보 고르기와 같은 방식):
//!  · full       사진 한 장 통째로            + 랙은 아래에서 올림
//!  · stack      검색 · 데크 · 버튼 띠만 쌓기  + 랙은 아래에서 올림
//!  · side       사진 한 장 + 오른쪽 랙
//!  · side_stack 띠 쌓기     + 오른쪽 랙
//! 점수 = 화면을 채운 정도 − 너무 작아진 버튼·글자 벌점 + 배치별 덤.

/// 사진 크기 (픽셀 = 단위)
pub const PHOTO_W: f32 = 941.0;
pub const PHOTO_H: f32 = 1672.0;
/// 띠 (위, 아래)
pub const FULL: (f32, f32) = (0.0, PHOTO_H);
pub const SEARCH: (f32, f32) = (24.0, 268.0);
pub const DECK: (f32, f32) = (290.0, 1142.0);
pub const KEYS: (f32, f32) = (1168.0, 1482.0);

/// 아래 랙 손잡이 높이(dp), 여백(dp)
const PEEK: f32 = 46.0;
const PAD: f32 = 10.0;
/// 오른쪽 랙의 최소 폭(dp) — 이보다 좁으면 테이프 제목이 안 읽힌다
const RACK_MIN: f32 = 300.0;
/// 버튼(건반) 높이가 이보다 작으면 누르기 힘들다(dp)
const KEY_MIN_DP: f32 = 52.0;

#[derive(Debug, Clone, PartialEq)]
pub struct Layout {
    pub mode: &'static str,
    /// 랙을 오른쪽에 두는지 (false = 아래에서 올림)
    pub side: bool,
    /// 사진(띠) 폭 dp
    pub photo_w: f32,
    pub bands: Vec<(f32, f32)>,
    pub score: f32,
}

impl Layout {
    /// mode \t side(0/1) \t 사진폭dp \t 위-아래;위-아래…
    pub fn encode(&self) -> String {
        let bands: Vec<String> = self.bands.iter().map(|(a, b)| format!("{}-{}", *a as i32, *b as i32)).collect();
        format!("{}\t{}\t{:.1}\t{}", self.mode, self.side as u8, self.photo_w, bands.join(";"))
    }
}

fn height_of(bands: &[(f32, f32)]) -> f32 {
    bands.iter().map(|(a, b)| b - a).sum()
}

/// 주어진 칸(w×h dp)에 띠들을 맞춰 넣었을 때의 사진 폭과 점수
fn fit(mode: &'static str, side: bool, bands: Vec<(f32, f32)>, box_w: f32, box_h: f32, screen: f32, bonus: f32) -> Option<Layout> {
    if box_w <= 0.0 || box_h <= 0.0 {
        return None;
    }
    let units_h = height_of(&bands);
    let scale = (box_w / PHOTO_W).min(box_h / units_h); // dp / 단위
    let photo_w = PHOTO_W * scale;
    let area = photo_w * units_h * scale;
    let fill = area / screen;
    // 건반(210 단위) 높이·라벨 글자(17 단위) 크기
    let key_dp = 210.0 * scale;
    let label_dp = 17.0 * scale;
    let mut score = fill + bonus;
    if key_dp < KEY_MIN_DP {
        score -= (KEY_MIN_DP - key_dp) / KEY_MIN_DP;
    }
    if label_dp < 7.0 {
        score -= 0.3;
    }
    Some(Layout { mode, side, photo_w, bands, score })
}

/// 화면이 이보다 길쭉하면(긴 쪽 ÷ 짧은 쪽) 돌려도 카세트가 너무 작아진다 — 세로로 고정
pub const ROTATE_MAX_RATIO: f32 = 1.6;

/// 화면 돌리기를 허락할지 — 일반 폰·폴드 접은 화면(약 2.2)은 세로 고정, 폴드 펼친 화면(약 1.1)·태블릿은 돌아감
pub fn allow_rotate(w: f32, h: f32) -> bool {
    if w <= 0.0 || h <= 0.0 {
        return true;
    }
    w.max(h) / w.min(h) <= ROTATE_MAX_RATIO
}

/// 화면에 가장 알맞은 배치 고르기
pub fn choose(w: f32, h: f32) -> Layout {
    let w = if w > 0.0 { w } else { 400.0 };
    let h = if h > 0.0 { h } else { 800.0 };
    let screen = w * h;
    let stack = vec![SEARCH, DECK, KEYS];
    let mut cands: Vec<Layout> = Vec::new();

    // 아래 랙: 손잡이만큼 높이를 비운다
    let bottom_w = w - 2.0 * PAD;
    let bottom_h = h - PEEK - PAD;
    // 사진 한 장은 바닥(PHONES·MADE IN HSH)까지 보여 완성도가 높다 — 작은 덤
    cands.extend(fit("full", false, vec![FULL], bottom_w, bottom_h, screen, 0.04));
    cands.extend(fit("stack", false, stack.clone(), bottom_w, bottom_h, screen, 0.0));

    // 오른쪽 랙: 남는 폭이 RACK_MIN 이상일 때만
    let side_h = h - 2.0 * PAD;
    for (mode, bands) in [("side", vec![FULL]), ("side_stack", stack.clone())] {
        let units_h = height_of(&bands);
        let photo_w = (side_h * PHOTO_W / units_h).min(w - RACK_MIN - 3.0 * PAD);
        // 작아도 후보에서 빼지 않는다 — 작아진 만큼은 fit 의 벌점이 깎는다
        // (예전엔 240dp 미만이면 뺐더니, 더 작은 '아래 랙' 배치가 뽑혔다)
        if photo_w <= 0.0 {
            continue;
        }
        // 랙이 늘 보이니 손잡이를 끌어 올릴 필요가 없다 — 덤.
        // 단, 가로로 넓은 화면일수록 덤이 크다 (세로 화면에서 옆에 두면 카세트가 너무 작아진다)
        let wide = ((w / h) - 0.95).clamp(0.0, 1.0);
        let bonus = (if mode == "side" { 0.10 } else { 0.06 }) * wide;
        if let Some(mut l) = fit(mode, true, bands, photo_w, side_h, screen, bonus) {
            // 랙까지 화면을 쓴다
            l.score += ((w - l.photo_w - 3.0 * PAD) * side_h / screen) * 0.25 * wide;
            cands.push(l);
        }
    }

    cands
        .into_iter()
        .max_by(|a, b| a.score.partial_cmp(&b.score).unwrap_or(std::cmp::Ordering::Equal))
        .unwrap_or(Layout { mode: "full", side: false, photo_w: w, bands: vec![FULL], score: 0.0 })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cover_screen_uses_whole_photo() {
        // 폴드 전면 (세로로 긴 화면)
        let l = choose(411.0, 915.0);
        assert_eq!(l.mode, "full");
        assert!(!l.side);
    }

    #[test]
    fn unfolded_portrait_stacks_big() {
        // 폴드 펼친 세로 (거의 정사각형)
        let l = choose(750.0, 832.0);
        assert_eq!(l.mode, "stack", "{l:?}");
        assert!(l.photo_w > 500.0, "{l:?}");
    }

    #[test]
    fn unfolded_landscape_puts_rack_beside() {
        let l = choose(1088.0, 727.0);
        assert!(l.side, "{l:?}");
    }

    #[test]
    fn narrow_landscape_phone_still_works() {
        let l = choose(915.0, 411.0);
        assert!(l.photo_w > 0.0);
    }

    #[test]
    fn phone_landscape_prefers_bigger_deck() {
        // S25 를 가로로 (화면 분할처럼 세로 고정이 안 먹힐 때)
        // 아래 랙 배치면 데크가 약 200dp — 옆 랙 배치가 더 크다
        let l = choose(743.0, 352.0);
        assert!(l.side, "{l:?}");
        assert!(l.photo_w > 210.0, "{l:?}");
    }

    #[test]
    fn rotation_by_screen_ratio() {
        assert!(!allow_rotate(411.0, 915.0), "일반 폰·폴드 접은 화면은 세로 고정");
        assert!(!allow_rotate(915.0, 411.0), "가로로 돌린 상태로 와도 같은 판단");
        assert!(allow_rotate(750.0, 832.0), "폴드 펼친 화면은 돌아감");
        assert!(allow_rotate(800.0, 1280.0), "태블릿은 돌아감");
    }

    #[test]
    fn show_choices() {
        for (w, h) in [(750.0, 832.0), (411.0, 915.0), (1088.0, 727.0), (832.0, 750.0), (915.0, 411.0)] {
            let l = choose(w, h);
            println!("{w}x{h} -> {} 사진폭 {:.0}dp 점수 {:.3}", l.mode, l.photo_w, l.score);
        }
    }

    #[test]
    fn encode_is_parsable() {
        let s = choose(411.0, 915.0).encode();
        let p: Vec<&str> = s.split('\t').collect();
        assert_eq!(p.len(), 4);
        assert_eq!(p[3], "0-1672");
    }
}
