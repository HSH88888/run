//! 자이로 상대 기울기 — 센서 없이 시험할 수 있는 순수 계산.
//!
//! 폰을 켠 순간의 자세(`q_ref`)를 정면 0° 로 잡고, 지금 자세(`q_cur`)와의 **상대 회전**만 본다.
//!   `q_rel = q_ref⁻¹ · q_cur`
//! 지평선(중력)을 기준으로 삼지 않으므로 누워서 보든 책상에 두고 보든 똑같이 0° 에서 시작하고,
//! 오일러 각을 뽑지 않고 화면 법선 벡터를 그대로 쓰므로 짐벌락이 없다.
//!
//! 내보내는 값 (도):
//!   pitch : 폰 위쪽을 살짝 들면(윗변이 뒤로) +  — 위쪽 면이 보이는 쪽
//!   roll  : 폰 오른쪽을 살짝 들면(오른변이 뒤로) +

pub type Quat = [f32; 4]; // (w, x, y, z)

pub fn normalize(q: Quat) -> Quat {
    let n = (q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]).sqrt();
    if n < 1e-9 {
        return [1.0, 0.0, 0.0, 0.0];
    }
    [q[0] / n, q[1] / n, q[2] / n, q[3] / n]
}

pub fn conj(q: Quat) -> Quat {
    [q[0], -q[1], -q[2], -q[3]]
}

pub fn mul(a: Quat, b: Quat) -> Quat {
    [
        a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
        a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
        a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1],
        a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0],
    ]
}

/// 기준 자세 대비 상대 회전 (기준 자세의 장치 좌표계로 표현)
pub fn relative(r: Quat, c: Quat) -> Quat {
    normalize(mul(conj(normalize(r)), normalize(c)))
}

/// 상대 회전 → (pitch, roll) 도
pub fn angles(rel: Quat) -> (f32, f32) {
    let q = normalize(rel);
    let (w, x, y, z) = (q[0], q[1], q[2], q[3]);
    // 화면 법선 (0,0,1) 을 돌린 벡터
    let nx = 2.0 * (x * z + w * y);
    let ny = 2.0 * (y * z - w * x);
    let _ = 1.0 - 2.0 * (x * x + y * y); // nz — 쓰지 않는다
    let pitch = ny.clamp(-1.0, 1.0).asin().to_degrees();
    let roll = nx.clamp(-1.0, 1.0).asin().to_degrees();
    (pitch, roll)
}

/// 기준 → 지금 자세의 상대 기울기 (한 번에)
pub fn tilt(r: Quat, c: Quat) -> (f32, f32) {
    angles(relative(r, c))
}

/// 축 하나를 중심으로 한 회전 — 시험에서 '폰을 세워 든 자세' 같은 것을 만든다
pub fn from_axis_angle(axis: [f32; 3], deg: f32) -> Quat {
    let h = deg.to_radians() / 2.0;
    let s = h.sin();
    normalize([h.cos(), axis[0] * s, axis[1] * s, axis[2] * s])
}

#[cfg(test)]
mod tests {
    use super::*;

    fn close(a: f32, b: f32, tol: f32) -> bool {
        (a - b).abs() <= tol
    }

    /// 45°·75° 로 세워 든 자세에서 시작해도 '처음엔 정확히 0'
    #[test]
    fn starts_at_zero_for_any_pose() {
        for deg in [0.0, 45.0, 75.0, 89.0] {
            let r = from_axis_angle([1.0, 0.0, 0.0], deg);
            let (p, ro) = tilt(r, r);
            assert!(close(p, 0.0, 1e-4) && close(ro, 0.0, 1e-4), "{}° 에서 {} {}", deg, p, ro);
            // 두 축이 같이 기울어진 자세도 마찬가지
            let r2 = mul(from_axis_angle([1.0, 0.0, 0.0], deg), from_axis_angle([0.0, 1.0, 0.0], 30.0));
            let (p2, r2a) = tilt(r2, r2);
            assert!(close(p2, 0.0, 1e-4) && close(r2a, 0.0, 1e-4), "{}°+30° 에서 {} {}", deg, p2, r2a);
        }
    }

    /// 어느 자세에서든 같은 만큼 더 기울이면 그 만큼이 나온다 (왜곡·짐벌락 없음)
    #[test]
    fn same_delta_from_any_pose() {
        for base in [0.0, 45.0, 75.0] {
            let r = from_axis_angle([1.0, 0.0, 0.0], base);
            // 폰을 자기 x축 둘레로 10° 더 (윗변이 뒤로 → pitch +)
            let c = mul(r, from_axis_angle([1.0, 0.0, 0.0], -10.0));
            let (p, ro) = tilt(r, c);
            assert!(close(p, 10.0, 0.05), "base {} → pitch {}", base, p);
            assert!(close(ro, 0.0, 0.05), "base {} → roll {}", base, ro);
        }
    }

    /// 오른쪽을 들면 roll +
    #[test]
    fn roll_sign() {
        let r = from_axis_angle([1.0, 0.0, 0.0], 60.0);
        let c = mul(r, from_axis_angle([0.0, 1.0, 0.0], 8.0));
        let (p, ro) = tilt(r, c);
        assert!(close(ro, 8.0, 0.05), "roll {}", ro);
        assert!(close(p, 0.0, 0.05), "pitch {}", p);
    }

    /// 위아래로 들면 부호가 바뀐다
    #[test]
    fn pitch_both_ways() {
        let r = from_axis_angle([1.0, 0.0, 0.0], 20.0);
        let up = mul(r, from_axis_angle([1.0, 0.0, 0.0], -6.0));
        let down = mul(r, from_axis_angle([1.0, 0.0, 0.0], 6.0));
        assert!(tilt(r, up).0 > 5.9);
        assert!(tilt(r, down).0 < -5.9);
    }

    /// 거의 눕힌 자세(89.9°)에서도 옆으로 기울이면 값이 튀지 않는다
    #[test]
    fn no_gimbal_blowup() {
        let r = from_axis_angle([1.0, 0.0, 0.0], 89.9);
        let c = mul(r, from_axis_angle([0.0, 1.0, 0.0], 5.0));
        let (p, ro) = tilt(r, c);
        assert!(close(ro, 5.0, 0.1), "roll {}", ro);
        assert!(p.abs() < 0.2, "pitch {}", p);
    }

    /// 0 으로 나누거나 이상한 값이 들어와도 죽지 않는다
    #[test]
    fn degenerate_input() {
        let (p, ro) = angles([0.0, 0.0, 0.0, 0.0]);
        assert!(p.is_finite() && ro.is_finite());
    }
}
