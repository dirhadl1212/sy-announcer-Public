// 카호스 웹(차량 정보)에서 유료로 잠긴 '차량 제원' 값을 공개 사실 수치로 덮어 보여 줌.
// 원칙(사장님 요청): 카호스 원래 표·라벨은 그대로 두고, 잠긴 '값 칸'에만 값이 보이게 한다.
//  - 라벨(엔진/엔진오일/미션/미션오일/구동방식/…)은 왼쪽 컬럼에 그대로 둔다.
//  - 값 칸만 덮은 '구독하면…' 가리개 박스만 숨기고(라벨 포함 조상은 절대 숨기지 않음),
//    각 라벨 줄 높이에 맞춰 값 칸 위치(fixed)에 값을 겹친다.
// 값 계산은 vehicle-specs.js(SYSpecs)가 화면의 차종·차대번호로 함.
(function () {
  'use strict';
  if (window.__sySpecOverlay) return;
  window.__sySpecOverlay = true;
  if (window.top !== window) return;

  var S = window.SYSpecs;
  if (!S) return;

  var LOCK_LABELS = ['엔진', '엔진오일', '미션', '미션오일', '구동방식'];
  var ALL_SPEC_LABELS = ['등록연월일', '엔진', '엔진오일', '미션', '미션오일', '구동방식', '색상'];
  var norm = function (s) { return String(s || '').replace(/\s+/g, ' ').trim(); };
  var VIN_RE = /(?:^|[^A-Z0-9])(K[A-HJ-NPR-Z0-9]{16})(?![A-Z0-9])/;

  function leaves() {
    return Array.prototype.filter.call(
      document.querySelectorAll('span, div, td, p'),
      function (e) { return e.children.length === 0 && e.offsetParent && e.textContent.trim(); }
    );
  }

  // 떠 있는 값 레이어 (body 직속, 카호스 표와 분리)
  var root = null;
  function ensureRoot() {
    if (root && document.body.contains(root)) return root;
    root = document.createElement('div');
    root.setAttribute('data-sy-root', '1');
    root.style.cssText = 'position:fixed;left:0;top:0;z-index:2147483646;pointer-events:none';
    document.body.appendChild(root);
    return root;
  }
  function clearRoot() {
    if (root && root.parentElement) root.parentElement.removeChild(root);
    root = null;
    document.querySelectorAll('[data-sy-hid]').forEach(function (e) {
      e.style.visibility = ''; e.removeAttribute('data-sy-hid');
    });
  }

  // 지금 열린 차량 상세 블록: 차대번호(VIN)와 '엔진오일' 라벨을 모두 가진 가장 가까운 블록
  function findDrawer() {
    var vinLeaf = leaves().find(function (e) { return VIN_RE.test(e.textContent.replace(/\s+/g, '')); });
    if (!vinLeaf) return null;
    var box = vinLeaf;
    for (var k = 0; k < 12 && box.parentElement; k++) {
      box = box.parentElement;
      var t = box.textContent;
      if (t.indexOf('엔진오일') >= 0 && (t.indexOf('모델명') >= 0 || t.indexOf('원부') >= 0)) return box;
    }
    return null;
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

    var all = leaves();
    function labelLeaf(t) { return all.find(function (e) { return norm(e.textContent) === t; }); }

    // 라벨 칸 오른쪽 끝 (가리개 박스가 라벨을 포함하지 않도록 경계로 씀)
    var labelEls = ALL_SPEC_LABELS.map(labelLeaf).filter(Boolean);
    if (!labelEls.length) { clearRoot(); return; }
    var labelsRight = Math.max.apply(null, labelEls.map(function (e) { return e.getBoundingClientRect().right; }));

    // 값 칸 X·글꼴: 차대번호 값 leaf
    var vinLeaf = all.find(function (e) { return VIN_RE.test(e.textContent.replace(/\s+/g, '')); });
    if (!vinLeaf) { clearRoot(); return; }
    var vx = vinLeaf.getBoundingClientRect().left;
    var font = ''; try { font = window.getComputedStyle(vinLeaf).fontSize; } catch (e) {}

    // '구독하면…' 가리개 중 값 칸에 있는(라벨을 포함하지 않는) 박스만 숨김
    var pay = all.find(function (e) { return /구독하면 사용할 수 있어요/.test(e.textContent); });
    if (pay) {
      var box = pay, up = pay;
      for (var i = 0; i < 8; i++) {
        var p = up.parentElement; if (!p) break;
        if (p.getBoundingClientRect().left >= labelsRight - 2) { box = p; } else break;
        up = p;
      }
      if (box.getAttribute('data-sy-hid') !== '1') { box.style.visibility = 'hidden'; box.setAttribute('data-sy-hid', '1'); }
    }

    ensureRoot();
    var want = {};
    LOCK_LABELS.forEach(function (lab) {
      var val = vals[lab]; if (!val) return;
      var le = labelLeaf(lab); if (!le) return;
      var r = le.getBoundingClientRect();
      want[lab] = 1;
      var el = line(lab);
      el.textContent = val;
      el.style.left = vx + 'px';
      el.style.top = r.top + 'px';
      el.style.height = r.height + 'px';
      if (font) el.style.fontSize = font;
      el.style.visibility = 'visible';
    });
    root.querySelectorAll('[data-sy-lab]').forEach(function (el) {
      if (!want[el.getAttribute('data-sy-lab')]) el.style.visibility = 'hidden';
    });

    // 출처 꼬리표: 마지막 줄(색상) 아래에 작게
    var last = labelLeaf('색상') || labelLeaf('구동방식');
    var tag = root.querySelector('[data-sy-tag]');
    if (Object.keys(want).length > 0 && last) {
      if (!tag) {
        tag = document.createElement('div');
        tag.setAttribute('data-sy-tag', '1');
        tag.textContent = '※ 성열카 매니저 · 공개 제원';
        tag.style.cssText = 'position:fixed;color:#9AA3AD;font-size:11px;pointer-events:none';
        root.appendChild(tag);
      }
      var lr = last.getBoundingClientRect();
      tag.style.left = vx + 'px';
      tag.style.top = (lr.bottom + 2) + 'px';
      tag.style.visibility = 'visible';
    } else if (tag) { tag.style.visibility = 'hidden'; }
  }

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
