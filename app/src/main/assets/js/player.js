// MyTape 재생기 — 유튜브 영상 페이지 안에서 도는 스크립트.
//  · window.__mtState()  → 지금 상태(JSON 글자)
//  · window.__mt('play'|'pause'|'seek'|'seekTo'|'rate', 값)
//  · 광고는 그 자리에서 넘긴다: 음소거 + 끝으로 + 16배속 (화면이 없으니 넘겨도 보이지 않는다)
//  · 화면이 가려져도(document.hidden) 유튜브가 스스로 멈추지 않게 한다 — 잠금화면·화면 꺼짐 재생
//  · 영상이 끝나면 MyTape.onEnded() 로 알려 다음 테이프로 넘어가게 한다
(function () {
  if (window.__mt) return;

  try {
    Object.defineProperty(Document.prototype, 'hidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(Document.prototype, 'webkitHidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(Document.prototype, 'visibilityState', { get: function () { return 'visible'; }, configurable: true });
    Object.defineProperty(Document.prototype, 'webkitVisibilityState', { get: function () { return 'visible'; }, configurable: true });
  } catch (e) {}

  var wantPlay = false;
  var userMuted = false;
  var adMutedVideo = null;
  var adPrevRate = 1;
  var adSince = 0;
  var reloadedFor = '';
  var readySent = false;
  var lastAdAt = 0;        // 마지막으로 광고를 본 때 — 광고 끝을 곡 끝으로 착각하지 않게
  var lastContentT = 0;    // 광고가 아닐 때의 곡 위치 — 새로고침해도 이어 듣게
  var resumeDone = false;

  function log(s) { try { if (window.MyTape && MyTape.log) MyTape.log(s); } catch (e) {} }

  function videoId() {
    return (location.search.match(/[?&]v=([\w-]{6,20})/) || [])[1] || '';
  }

  // 광고 때문에 새로고침했으면 듣던 자리를 기억해 두었다가 이어서 튼다
  var resumeAt = 0;
  try {
    var saved = JSON.parse(sessionStorage.getItem('__mtResume') || 'null');
    if (saved && saved.id === videoId() && Date.now() - saved.at < 120000) resumeAt = saved.t || 0;
    sessionStorage.removeItem('__mtResume');
  } catch (e) {}

  function video() {
    var v = document.querySelector('#movie_player video, video.html5-main-video');
    if (v) return v;
    var vs = document.querySelectorAll('video');
    var best = null, area = 0;
    for (var i = 0; i < vs.length; i++) {
      var r = vs[i].getBoundingClientRect();
      var a = (r.width || 0) * (r.height || 0);
      if (a > area) { area = a; best = vs[i]; }
    }
    return best;
  }

  // 유튜브 재생기 자체 명령(playVideo·pauseVideo·unMute) — 영상을 직접 건드리면 유튜브와 다툰다
  function api() {
    var p = document.getElementById('movie_player');
    return (p && typeof p.playVideo === 'function') ? p : null;
  }
  function doPlay(v) {
    var p = api();
    if (p) { try { p.playVideo(); return; } catch (e) {} }
    if (v) { try { var r = v.play(); if (r && r.catch) r.catch(function () {}); } catch (e) {} }
  }
  function doPause(v) {
    var p = api();
    if (p && typeof p.pauseVideo === 'function') { try { p.pauseVideo(); return; } catch (e) {} }
    if (v) { try { v.pause(); } catch (e) {} }
  }

  // 다툼 감지 — 우리가 튼 뒤 짧은 사이에 멈춤이 되풀이되면 잠깐 물러선다
  var forcedAt = 0;          // 우리가 마지막으로 억지로 튼 때
  var fightPauses = [];      // 억지로 튼 직후 생긴 멈춤들
  var backoffUntil = 0;
  // 소리 켜기는 곡마다 몇 번만, 사이를 두고
  var unmuteFor = '';
  var unmuteTries = 0;
  var unmuteAt = 0;

  function shown(el) {
    if (!el) return false;
    var r = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
    if (r && !(r.width > 0 && r.height > 0)) return false;
    var cs = null;
    try { cs = getComputedStyle(el); } catch (e) {}
    return !(cs && (cs.display === 'none' || cs.visibility === 'hidden'));
  }

  function adShowing() {
    var p = document.getElementById('movie_player');
    if (p && p.classList && (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting'))) return true;
    var els = document.querySelectorAll('.ytp-ad-player-overlay, .ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, ytm-ad-overlay, .ytm-ad-overlay');
    for (var i = 0; i < els.length; i++) {
      if (shown(els[i])) return true;
    }
    return false;
  }

  function skipAd() {
    var b = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
    if (b && shown(b)) { try { b.click(); } catch (e) {} }
    var v = video();
    if (!v) return;
    if (adMutedVideo !== v) {
      adMutedVideo = v;
      adPrevRate = v.playbackRate || 1;
    }
    try { v.muted = true; } catch (e) {}
    try { v.playbackRate = 16; } catch (e) {}
    try {
      if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.4) {
        v.currentTime = Math.max(0, v.duration - 0.25);
      }
    } catch (e) {}
    // 광고가 30초 넘게 안 비키면 페이지를 한 번만 새로 받는다 — 듣던 자리는 기억해 두고 이어서 튼다
    if (!adSince) adSince = Date.now();
    if (Date.now() - adSince > 30000) {
      var id = videoId();
      if (id && reloadedFor !== id) {
        reloadedFor = id; adSince = 0;
        try { sessionStorage.setItem('__mtResume', JSON.stringify({ id: id, t: lastContentT, at: Date.now() })); } catch (e) {}
        log('광고가 30초 넘게 남아 새로고침 (' + Math.round(lastContentT) + '초에서 이어 틀기)');
        try { location.reload(); } catch (e) {}
      }
    }
  }

  function endAd() {
    adSince = 0;
    var v = video();
    if (!v) return;
    if (adMutedVideo === v) {
      try { v.muted = false; } catch (e) {}
      try { v.playbackRate = adPrevRate || 1; } catch (e) {}
      adMutedVideo = null;
    }
  }


  // 유튜브의 "동영상이 일시중지되었습니다. 계속 시청하시겠습니까?" 창 — 있으면 '예'를 누른다
  var STILL_RE = /(계속\s*시청|시청을\s*계속|일시\s*중지되었|continue\s*watching|still\s*watching|video\s*paused|視聴を続け)/i;
  var YES_RE = /^\s*(예|네|계속|확인|yes|continue|ok|はい)/i;
  function stillWatching() {
    var boxes = document.querySelectorAll('yt-confirm-dialog-renderer, ytm-confirm-dialog-renderer, tp-yt-paper-dialog, ytm-dialog, ytm-bottom-sheet-renderer, [role="dialog"], [role="alertdialog"], .dialog');
    for (var i = 0; i < boxes.length; i++) {
      var box = boxes[i];
      if (!shown(box)) continue;
      var text = box.innerText || box.textContent || '';
      if (!STILL_RE.test(text)) continue;
      var btns = box.querySelectorAll('button, [role="button"], a, yt-button-renderer, ytm-button-renderer');
      var pick = null;
      for (var j = 0; j < btns.length; j++) {
        var t = (btns[j].innerText || btns[j].getAttribute('aria-label') || '').trim();
        if (YES_RE.test(t)) { pick = btns[j]; break; }
      }
      if (!pick && btns.length) pick = btns[btns.length - 1];
      if (pick) { log('계속 시청 창 → 예'); try { pick.click(); } catch (e) {} return true; }
    }
    return false;
  }

  // 진짜 곡 끝인지 — 광고 중이거나 광고 직후, 곡 끝에서 먼 자리면 끝이 아니다
  function realEnd(v) {
    if (adShowing() || adMutedVideo || adSince) return false;
    if (Date.now() - lastAdAt < 4000) return false;
    var d = isFinite(v.duration) ? v.duration : 0;
    if (!(d > 20)) return false;
    return (v.currentTime || 0) >= d - 2;
  }

  function tick() {
    var v = video();
    if (!v) return;
    if (!readySent && !v.paused) { readySent = true; }
    if (!v.__mtEndedHook) {
      v.__mtEndedHook = true;
      ['pause', 'play', 'waiting', 'stalled', 'emptied', 'error', 'loadstart'].forEach(function (type) {
        v.addEventListener(type, function () {
          var msg = '영상 ' + type + ' t=' + Math.round(v.currentTime || 0) + ' ad=' + (adShowing() ? 1 : 0) +
            ' 음소거=' + (v.muted ? 1 : 0) + (type === 'pause' && wantPlay ? ' (듣는 중인데 멈춤)' : '');
          if (type === 'pause' && wantPlay && Date.now() - forcedAt < 1500) {
            var now = Date.now();
            fightPauses.push(now);
            fightPauses = fightPauses.filter(function (x) { return now - x < 5000; });
            if (fightPauses.length >= 3 && now > backoffUntil) {
              backoffUntil = now + 4000;
              fightPauses = [];
              log('재생기와 다툼 감지 — 4초 물러섬');
            }
          }
          if (type === 'error' && v.error) msg += ' code=' + v.error.code;
          log(msg);
        });
      });
      v.addEventListener('ended', function () {
        if (!realEnd(v)) { log('ended 무시 (광고 또는 곡 끝이 아님)'); return; }
        log('곡 끝');
        try { if (window.MyTape && MyTape.onEnded) MyTape.onEnded(); } catch (e) {}
      });
    }
    if (adShowing()) { lastAdAt = Date.now(); skipAd(); return; }
    endAd();
    if (Date.now() - lastAdAt > 1500) {
      if (!resumeDone && resumeAt > 1 && isFinite(v.duration) && v.duration > resumeAt + 2) {
        resumeDone = true;
        try { v.currentTime = resumeAt; } catch (e) {}
      }
      lastContentT = v.currentTime || lastContentT;
    }
    var now = Date.now();
    if (wantPlay && v.paused && !v.ended && now > backoffUntil && now - forcedAt > 900) {
      stillWatching();
      forcedAt = now;
      doPlay(v);
    }
    // 유튜브가 음소거로 틀었으면 소리를 켠다 — 버튼은 누르지 않고 재생기 명령으로, 곡마다 3번까지 2초 간격
    var id = videoId();
    if (id !== unmuteFor) { unmuteFor = id; unmuteTries = 0; }
    if (!userMuted && !v.paused && (v.muted || v.volume === 0) && unmuteTries < 3 && now - unmuteAt > 2000) {
      unmuteTries++;
      unmuteAt = now;
      log('소리 켜기 ' + unmuteTries + '번째');
      var p = api();
      if (p && typeof p.unMute === 'function') {
        try { p.unMute(); if (typeof p.setVolume === 'function') p.setVolume(100); } catch (e) {}
      } else {
        try { v.muted = false; } catch (e) {}
        try { if (v.volume === 0) v.volume = 1; } catch (e) {}
      }
    }
  }

  var SOUND_RE = /(음소거|음량|볼륨|소리|mute|volume|unmute|ミュート|音量)/i;
  function onUserPointer(e) {
    if (!e.isTrusted) return;
    var el = e.target;
    for (var i = 0; el && i < 4; i++, el = el.parentElement) {
      if (!el.getAttribute) continue;
      var cls = el.classList;
      if (cls && (cls.contains('ytp-mute-button') || cls.contains('ytp-volume-area') || cls.contains('ytp-volume-slider') || cls.contains('ytp-unmute'))) {
        userMuted = true;
        return;
      }
      var s = (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('title') || '');
      if (SOUND_RE.test(s)) { userMuted = true; return; }
    }
  }
  document.addEventListener('pointerdown', onUserPointer, true);
  document.addEventListener('click', onUserPointer, true);

  setInterval(tick, 250);

  window.__mtState = function () {
    var v = video();
    var title = (document.title || '').replace(/\s*-\s*YouTube\s*$/, '').trim();
    if (!v) return JSON.stringify({ ok: false, title: title, t: 0, d: 0, paused: true, ad: false });
    return JSON.stringify({
      ok: true,
      title: title,
      t: v.currentTime || 0,
      d: isFinite(v.duration) ? (v.duration || 0) : 0,
      paused: !!v.paused,
      ended: !!v.ended,
      ad: adShowing(),
      muted: !!v.muted,
      id: videoId()
    });
  };

  window.__mt = function (cmd, arg) {
    var v = video();
    if (cmd === 'play') {
      wantPlay = true;
      backoffUntil = 0;
      forcedAt = Date.now();
      doPlay(v);
      return 'ok';
    }
    if (cmd === 'pause') {
      wantPlay = false;
      doPause(v);
      return 'ok';
    }
    if (!v) return 'novideo';
    if (cmd === 'seek') {
      var d = isFinite(v.duration) ? v.duration : 0;
      var t = (v.currentTime || 0) + (Number(arg) || 0);
      if (t < 0) t = 0;
      if (d > 0 && t > d - 0.3) t = Math.max(0, d - 0.3);
      try { v.currentTime = t; } catch (e) {}
      return 'ok';
    }
    if (cmd === 'seekTo') {
      try { v.currentTime = Math.max(0, Number(arg) || 0); } catch (e) {}
      return 'ok';
    }
    if (cmd === 'rate') {
      try { v.playbackRate = Number(arg) || 1; } catch (e) {}
      return 'ok';
    }
    return 'unknown';
  };

  tick();
})();
