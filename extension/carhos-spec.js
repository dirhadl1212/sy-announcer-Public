// 카호스 웹(차량 정보 화면)에서 유료로 잠긴 '차량 제원' 칸을 공개 사실 수치로 덮어씀.
// vehicle-specs.js(SYSpecs)가 화면의 차종·차대번호로 값을 계산하고, 여기서 제원칸에 끼워 넣음.
(function () {
  'use strict';
  if (window.__sySpecOverlay) return;
  window.__sySpecOverlay = true;
  if (window.top !== window) return;

  var S = window.SYSpecs;
  if (!S) return;

  var LOCK_LABELS = ['엔진', '엔진오일', '미션', '미션오일', '구동방식'];
  var norm = function (s) { return String(s || '').replace(/\s+/g, ' ').trim(); };
  var VIN_RE = /(?:^|[^A-Z0-9])(K[A-HJ-NPR-Z0-9]{16})(?![A-Z0-9])/;

  // 지금 열린 차량 상세(드로어) 컨테이너 찾기: 차대번호(VIN)와 '엔진오일' 라벨을 모두 가진 가장 가까운 블록
  function findDrawer() {
    var vinLeaf = null;
    var leaves = document.querySelectorAll('span, div, td');
    for (var i = 0; i < leaves.length; i++) {
      var el = leaves[i];
      if (el.children.length === 0 && el.offsetParent && VIN_RE.test(el.textContent.replace(/\s+/g, ''))) { vinLeaf = el; break; }
    }
    if (!vinLeaf) return null;
    var box = vinLeaf;
    for (var k = 0; k < 12 && box.parentElement; k++) {
      box = box.parentElement;
      var t = box.textContent;
      if (t.indexOf('엔진오일') >= 0 && (t.indexOf('모델명') >= 0 || t.indexOf('원부') >= 0)) return box;
    }
    return null;
  }

  function labelLeaf(root, label) {
    var all = root.querySelectorAll('span, div');
    for (var i = 0; i < all.length; i++) {
      var e = all[i];
      if (e.children.length === 0 && e.offsetParent && norm(e.textContent) === label) return e;
    }
    return null;
  }

  function apply() {
    var drawer = findDrawer();
    if (!drawer) return;
    var fieldsRes = S.fields(drawer.innerText);
    var vals = fieldsRes.fields;
    var vin = fieldsRes.parsed && fieldsRes.parsed.vin;
    if (!vin) return;

    // 같은 차에 이미 넣었으면 다시 안 함
    if (drawer.getAttribute('data-sy-vin') === vin && drawer.querySelector('[data-sy]')) return;

    // 이전 차의 주입값 제거
    drawer.querySelectorAll('[data-sy]').forEach(function (n) { n.remove(); });

    var put = 0;
    LOCK_LABELS.forEach(function (lab) {
      var val = vals[lab];
      if (!val) return;
      var leaf = labelLeaf(drawer, lab);
      if (!leaf) return;
      var cell = leaf.parentElement;
      if (!cell) return;
      var s = document.createElement('span');
      s.setAttribute('data-sy', '1');
      s.textContent = '  ' + val;
      s.style.cssText = 'color:#1D6FB8;font-weight:700;white-space:nowrap;margin-left:8px';
      leaf.insertAdjacentElement('afterend', s);
      put++;
    });

    if (put > 0) {
      // 잠금(구독 안내) 가리개 숨기기
      var nodes = drawer.querySelectorAll('*');
      for (var i = 0; i < nodes.length; i++) {
        var e = nodes[i];
        if (!e.offsetParent) continue;
        var tx = norm(e.textContent);
        if (/구독하면 사용할 수 있어요/.test(tx) && e.querySelectorAll('*').length < 30) { e.style.display = 'none'; }
      }
      // 출처 꼬리표 (한 번만)
      if (!drawer.querySelector('[data-sy-tag]')) {
        var firstLeaf = labelLeaf(drawer, '엔진');
        if (firstLeaf && firstLeaf.parentElement && firstLeaf.parentElement.parentElement) {
          var tag = document.createElement('div');
          tag.setAttribute('data-sy-tag', '1');
          tag.setAttribute('data-sy', '1');
          tag.textContent = '※ 성열카 매니저 · 공개 제원 (카호스 구독과 무관)';
          tag.style.cssText = 'color:#8A94A0;font-size:11px;margin-top:4px';
          var block = firstLeaf.parentElement.parentElement;
          block.appendChild(tag);
        }
      }
      drawer.setAttribute('data-sy-vin', vin);
    }
  }

  // 화면 변화(드로어 열기·차 변경·탭 전환) 때마다 다시 적용 (디바운스)
  var timer = null;
  function schedule() { if (timer) return; timer = setTimeout(function () { timer = null; try { apply(); } catch (e) {} }, 300); }

  var mo = new MutationObserver(function () { if (document.body && document.body.textContent.indexOf('엔진오일') >= 0) schedule(); });
  function start() {
    if (!document.body) { setTimeout(start, 300); return; }
    mo.observe(document.body, { childList: true, subtree: true, characterData: true });
    schedule();
  }
  start();
})();
