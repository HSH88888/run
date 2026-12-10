// MyTape 검색 — 유튜브 검색 결과 페이지에서 곡 목록을 뽑아 앱에 넘긴다.
//  · 제목 / 채널 / 길이(초) / 쇼츠 여부를 함께 넘겨 Rust 판단 엔진이 한 곡을 고르게 한다.
//  · 결과 칸이 늦게 그려지는 일이 있어 12초 동안 조금씩 다시 본다.
(function () {
  if (window.__mtSearchDone) return;
  window.__mtSearchDone = true;

  var REPORTED = false;
  var tries = 0;
  var CARD = 'ytm-video-with-context-renderer, ytd-video-renderer, ytm-rich-item-renderer,' +
    'ytd-rich-item-renderer, ytm-compact-video-renderer, ytd-compact-video-renderer,' +
    'ytm-shorts-lockup-view-model, ytd-reel-item-renderer, ytm-reel-item-renderer';

  function clean(s) {
    if (!s) return '';
    var t = String(s).replace(/\s+/g, ' ').trim();
    t = t.replace(/\s*[•·]\s*조회수.*$/, '');
    t = t.replace(/\s*조회수\s*[\d.,만천억]*회?.*$/, '');
    t = t.replace(/\s+\d{1,2}:\d{2}(:\d{2})?\s*$/, '');
    return t.trim();
  }

  function seconds(text) {
    var m = /^\s*(\d{1,2}):(\d{2})(?::(\d{2}))?\s*$/.exec(text || '');
    if (!m) return 0;
    var a = parseInt(m[1], 10);
    var b = parseInt(m[2], 10);
    if (m[3] !== undefined) return a * 3600 + b * 60 + parseInt(m[3], 10);
    return a * 60 + b;
  }

  function cardOf(a) {
    try { return a.closest(CARD) || a; } catch (e) { return a; }
  }

  function pickTitle(a, card) {
    var t = '';
    var h = a.querySelector('h3, [class*="headline"], .yt-core-attributed-string');
    if (h) t = h.textContent || '';
    if (!t && card !== a) {
      var h2 = card.querySelector('h3, [class*="headline"], .yt-core-attributed-string');
      if (h2) t = h2.textContent || '';
    }
    if (!t) t = a.getAttribute('title') || a.getAttribute('aria-label') || '';
    return clean(t);
  }

  function pickChannel(card) {
    var a = card.querySelector('a[href^="/@"], a[href^="/channel/"], a[href^="/c/"]');
    if (a) {
      var t = clean(a.textContent || '');
      if (t) return t;
    }
    var el = card.querySelector('[class*="secondary"], .yt-core-attributed-string--link-inherit-color');
    return el ? clean(el.textContent || '') : '';
  }

  function pickDuration(card) {
    // 썸네일 위의 "3:45" 같은 시간 표시
    var els = card.querySelectorAll('span, div, badge-shape, .badge-shape-wiz__text, [class*="time"]');
    for (var i = 0; i < els.length; i++) {
      var txt = (els[i].textContent || '').trim();
      if (txt.length <= 8) {
        var s = seconds(txt);
        if (s > 0) return s;
      }
    }
    return 0;
  }

  function fromDom() {
    var out = [], seen = {};
    var anchors = document.querySelectorAll('a[href*="/watch?v="], a[href*="/shorts/"]');
    for (var i = 0; i < anchors.length; i++) {
      var a = anchors[i];
      var href = a.getAttribute('href') || '';
      var short = href.indexOf('/shorts/') >= 0;
      var m = /[?&]v=([\w-]{11})/.exec(href) || /\/shorts\/([\w-]{11})/.exec(href);
      if (!m) continue;
      var id = m[1];
      if (seen[id]) continue;
      var card = cardOf(a);
      var title = pickTitle(a, card);
      if (!title && card !== a) title = '';
      if (!title) continue;
      seen[id] = 1;
      out.push({
        id: id,
        title: title,
        channel: pickChannel(card),
        dur: pickDuration(card),
        short: short
      });
      if (out.length >= 25) break;
    }
    return out;
  }

  // 페이지에 박힌 데이터에서 찾기 (화면 구조가 바뀌어도 대비)
  function fromInitialData() {
    var out = [], seen = {};
    function walk(node, depth) {
      if (!node || typeof node !== 'object' || depth > 12) return;
      if (out.length >= 25) return;
      if (Array.isArray(node)) {
        for (var i = 0; i < node.length; i++) walk(node[i], depth + 1);
        return;
      }
      var id = node.videoId || (node.videoRenderer && node.videoRenderer.videoId);
      if (id && /^[\w-]{11}$/.test(id) && !seen[id]) {
        var title = '';
        var channel = '';
        var dur = 0;
        try {
          if (node.title && node.title.runs && node.title.runs[0]) title = node.title.runs[0].text;
          else if (node.title && node.title.simpleText) title = node.title.simpleText;
          else if (node.headline && node.headline.simpleText) title = node.headline.simpleText;
          if (node.ownerText && node.ownerText.runs && node.ownerText.runs[0]) channel = node.ownerText.runs[0].text;
          if (node.longBylineText && node.longBylineText.runs && node.longBylineText.runs[0]) channel = node.longBylineText.runs[0].text;
          if (node.lengthText && node.lengthText.simpleText) dur = seconds(node.lengthText.simpleText);
        } catch (e) {}
        title = clean(title);
        if (title) {
          seen[id] = 1;
          out.push({ id: id, title: title, channel: channel, dur: dur, short: false });
        }
      }
      for (var k in node) {
        if (!Object.prototype.hasOwnProperty.call(node, k)) continue;
        if (k === 'videoId' || k === 'title') continue;
        walk(node[k], depth + 1);
      }
    }
    try { walk(window.ytInitialData, 0); } catch (e) {}
    return out;
  }

  function report() {
    var items = fromDom();
    if (items.length < 2) {
      var alt = fromInitialData();
      if (alt.length > items.length) items = alt;
    }
    if (items.length > 0 && !REPORTED) {
      REPORTED = true;
      try { MyTape.onSearch(JSON.stringify(items)); } catch (e) {}
      return true;
    }
    return false;
  }

  if (report()) return;

  var timer = setInterval(function () {
    tries++;
    if (report()) { clearInterval(timer); return; }
    if (tries > 40) {
      clearInterval(timer);
      if (!REPORTED) {
        REPORTED = true;
        try { MyTape.onProblem('검색 결과를 찾지 못했어요'); } catch (e) {}
      }
    }
  }, 300);
})();
