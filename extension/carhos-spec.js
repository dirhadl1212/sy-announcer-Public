// 카호스 웹(차량 정보 화면)에서 유료로 잠긴 '차량 제원' 칸을 공개 사실 수치로 덮어 보여 줌.
// 원칙: 카호스 원래 표(DOM)는 절대 건드리지 않는다. 값은 '값 칸' 위에 절대위치로 겹쳐 띄우고,
//       잠금 안내(구독하면…)는 자리(높이)는 그대로 둔 채 글자만 안 보이게(visibility:hidden) 한다.
// 값 계산은 vehicle-specs.js(SYSpecs)가 화면의 차종·차대번호로 함.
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

  // ── 떠 있는 값 레이어 (body 직속, 카호스 표와 분리) ──
  var root = null;
  function ensureRoot() {
    if (root && document.body.contains(root)) return root;
    root = document.createElement('div');
    root.setAttribute('data-sy-root', '1');
    root.style.cssText = 'position:fixed;left:0;top:0;width:0;height:0;z-index:2147483646;pointer-events:none';
    document.body.appendChild(root);
    return root;
  }
  function clearRoot() {
    if (root && root.parentElement) root.parentElement.removeChild(root);
    root = null;
    // 숨겼던 잠금 안내 되살리기
    document.querySelectorAll('[data-sy-hid]').forEach(function (e) {
      e.style.visibility = ''; e.removeAttribute('data-sy-hid');
    });
  }

  // 지금 열린 차량 상세 블록: 차대번호(VIN)와 '엔진오일' 라벨을 모두 가진 가장 가까운 블록
  function findDrawer() {
    var leaves = document.querySelectorAll('span, div, td');
    var vinLeaf = null;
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

  // 값이 들어 있는 leaf (예: 차대번호 값). 값 칸의 왼쪽 X·글꼴을 여기서 가져옴.
  function vinValueLeaf(drawer) {
    var all = drawer.querySelectorAll('span, div, td');
    for (var i = 0; i < all.length; i++) {
      var e = all[i];
      if (e.children.length === 0 && e.offsetParent && VIN_RE.test(e.textContent.replace(/\s+/g, ''))) return e;
    }
    return null;
  }

  function labelLeaf(drawer, label) {
    var all = drawer.querySelectorAll('span, div, td');
    for (var i = 0; i < all.length; i++) {
      var e = all[i];
      if (e.children.length === 0 && e.offsetParent && norm(e.textContent) === label) return e;
    }
    return null;
  }

  // 잠금 안내(구독하면…)의 글자만 안 보이게. 자리(박스 높이)는 유지 → 표 모양 안 깨짐.
  function hideLockText(drawer) {
    var nodes = drawer.querySelectorAll('*');
    for (var i = 0; i < nodes.length; i++) {
      var e = nodes[i];
      if (!e.offsetParent || e.hasAttribute('data-sy-hid')) continue;
      var tx = norm(e.textContent);
      if (/구독하면 사용할 수 있어요/.test(tx) && e.querySelectorAll('*').length < 30) {
        e.style.visibility = 'hidden';
        e.setAttribute('data-sy-hid', '1');
      }
    }
  }

  function line(lab) {
    var el = root.querySelector('[data-sy-lab="' + lab + '"]');
    if (el) return el;
    el = document.createElement('div');
    el.setAttribute('data-sy-lab', lab);
    el.style.cssText = 'position:fixed;display:flex;align-items:center;color:#1D6FB8;font-weight:700;' +
      'white-space:nowrap;pointer-events:none;line-height:1.2';
    root.appendChild(el);
    return el;
  }

  function layout() {
    var drawer = findDrawer();
    if (!drawer) { clearRoot(); return; }
    var res = S.fields(drawer.innerText);
    var vals = res.fields;
    var vin = res.parsed && res.parsed.vin;
    if (!vin) { clearRoot(); return; }

    var vleaf = vinValueLeaf(drawer);
    if (!vleaf) { clearRoot(); return; }
    var vrect = vleaf.getBoundingClientRect();
    var vx = vrect.left;
    var font = '';
    try { font = window.getComputedStyle(vleaf).fontSize; } catch (e) {}

    ensureRoot();
    hideLockText(drawer);

    var want = {};
    LOCK_LABELS.forEach(function (lab) {
      var val = vals[lab];
      if (!val) return;
      var leaf = labelLeaf(drawer, lab);
      if (!leaf) return;
      var r = leaf.getBoundingClientRect();
      want[lab] = 1;
      var el = line(lab);
      el.textContent = val;
      el.style.left = vx + 'px';
      el.style.top = r.top + 'px';
      el.style.height = r.height + 'px';
      if (font) el.style.fontSize = font;
      el.style.visibility = 'visible';
    });
    // 안 쓰는 줄 숨김
    root.querySelectorAll('[data-sy-lab]').forEach(function (el) {
      if (!want[el.getAttribute('data-sy-lab')]) el.style.visibility = 'hidden';
    });
    // 출처 꼬리표: '구동방식' 줄 아래에 떠 있게 (표 안에 넣지 않음)
    var drv = labelLeaf(drawer, '구동방식');
    var tag = root.querySelector('[data-sy-tag]');
    if (Object.keys(want).length > 0) {
      if (!tag) {
        tag = document.createElement('div');
        tag.setAttribute('data-sy-tag', '1');
        tag.textContent = '※ 성열카 매니저 · 공개 제원';
        tag.style.cssText = 'position:fixed;color:#9AA3AD;font-size:11px;pointer-events:none';
        root.appendChild(tag);
      }
      if (drv) {
        var dr = drv.getBoundingClientRect();
        tag.style.left = vx + 'px';
        tag.style.top = (dr.bottom + 4) + 'px';
        tag.style.visibility = 'visible';
      }
    } else if (tag) { tag.style.visibility = 'hidden'; }
  }

  // 화면 변화·스크롤·크기변경 때마다 위치 다시 맞춤
  var raf = 0;
  function schedule() { if (raf) return; raf = requestAnimationFrame(function () { raf = 0; try { layout(); } catch (e) {} }); }

  var mo = new MutationObserver(function () { schedule(); });
  function start() {
    if (!document.body) { setTimeout(start, 300); return; }
    mo.observe(document.body, { childList: true, subtree: true, characterData: true });
    window.addEventListener('scroll', schedule, true);
    window.addEventListener('resize', schedule, true);
    schedule();
  }
  start();
})();
