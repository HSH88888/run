// MyTape — 유튜브 페이지가 뜨기 전에(document start) 먼저 심는 것.
//  · 화면이 가려져도 '보이는 중'으로 — 화면 꺼짐·백그라운드 재생
//  · 전체 화면 막기 + 화면 방향은 늘 세로 — 폴드를 펼치면(세로→가로) 유튜브가 전체 화면으로
//    바꾸려다 재생이 끊기던 것을 막는다
(function () {
  if (window.__mtEarly) return;
  window.__mtEarly = true;
  function log(s) { try { if (window.MyTape && MyTape.log) MyTape.log(s); } catch (e) {} }

  try {
    Object.defineProperty(Document.prototype, 'hidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(Document.prototype, 'webkitHidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(Document.prototype, 'visibilityState', { get: function () { return 'visible'; }, configurable: true });
    Object.defineProperty(Document.prototype, 'webkitVisibilityState', { get: function () { return 'visible'; }, configurable: true });
  } catch (e) {}
  try {
    document.addEventListener('visibilitychange', function (e) { e.stopImmediatePropagation(); }, true);
    window.addEventListener('pagehide', function (e) { e.stopImmediatePropagation(); }, true);
  } catch (e) {}

  // 전체 화면 요청은 조용히 무시
  try {
    var noFs = function () { log('전체화면 요청 막음'); return Promise.resolve(); };
    Element.prototype.requestFullscreen = noFs;
    Element.prototype.webkitRequestFullscreen = function () { log('전체화면 요청 막음'); };
    Element.prototype.webkitRequestFullScreen = function () { log('전체화면 요청 막음'); };
    if (window.HTMLVideoElement) HTMLVideoElement.prototype.webkitEnterFullscreen = function () { log('전체화면 요청 막음'); };
  } catch (e) {}

  // 화면 방향은 늘 세로로 알린다
  try {
    if (window.screen && screen.orientation) {
      var so = screen.orientation;
      Object.defineProperty(so, 'type', { get: function () { return 'portrait-primary'; }, configurable: true });
      Object.defineProperty(so, 'angle', { get: function () { return 0; }, configurable: true });
      so.lock = function () { return Promise.resolve(); };
      so.addEventListener('change', function (e) { log('방향 바뀜 이벤트 막음'); e.stopImmediatePropagation(); }, true);
    }
  } catch (e) {}
  try { Object.defineProperty(window, 'orientation', { get: function () { return 0; }, configurable: true }); } catch (e) {}
  try {
    var mm = window.matchMedia.bind(window);
    window.matchMedia = function (q) {
      var s = String(q || '');
      if (/orientation\s*:\s*landscape/i.test(s)) return mm('(max-width: 0px) and (min-width: 1px)');
      if (/orientation\s*:\s*portrait/i.test(s)) return mm('all');
      return mm(q);
    };
  } catch (e) {}
  try {
    window.addEventListener('orientationchange', function (e) { log('방향 바뀜 이벤트 막음'); e.stopImmediatePropagation(); }, true);
  } catch (e) {}
})();
