// 성열카센터 대기실 안내방송 - 화면 위 플로팅 창
(() => {
  if (window.top !== window) return;
  if (window.__syAnnouncer) return;
  window.__syAnnouncer = true;

  // ───────── 설정 ─────────
  const HOST = location.host || 'local';
  const K = { enabled: `enabled:${HOST}`, selector: `selector:${HOST}`, pos: `pos:${HOST}`, settings: 'settings' };
  const DEFAULTS = {
    tplDone: '{차번호} 차량 고객님, 차량 정비가 완료되었습니다. 카운터로 와 주시기 바랍니다.',
    tplCheck: '{차번호} 차량 고객님, 점검 결과를 안내해 드리겠습니다. 작업장으로 와 주시기 바랍니다.',
    repeat: 2,
    rate: 1.0,
    chime: true,
    voiceName: '',
    output: 'tablet',
    tabletHost: '',
    tabletCode: '',
    v: 4,
  };

  // ───────── 차번호 인식 ─────────
  const REGION = '서울|부산|대구|인천|광주|대전|울산|세종|경기|강원|충북|충남|전북|전남|경북|경남|제주';
  const PLATE_RE = new RegExp(`(?<!\\d)(?:(?:${REGION})\\s?)?\\d{2,3}\\s?[가-힣]\\s?\\d{4}(?!\\d)`, 'g');
  const PLATE_FULL = new RegExp(`^(${REGION})?(\\d{2,3})([가-힣])(\\d{4})$`);
  const DIGIT = ['공', '일', '이', '삼', '사', '오', '육', '칠', '팔', '구'];
  const SELECTED_SEL =
    '[aria-selected="true"],[aria-current="true"],[aria-current="page"],.selected,.active,.on,.is-selected,.is-active,.select,.checked';

  const norm = (s) => s.replace(/\s+/g, '');
  const uniq = (a) => [...new Set(a)];
  // 휴대폰(010 등)은 하이픈 없어도, 일반전화는 하이픈 있을 때만
  const PHONE_RE = /(?<!\d)(?:01[016789][-.\s]?\d{3,4}[-.\s]?\d{4}|0(?:2|[3-6][1-5]|70)-\d{3,4}-\d{4})(?!\d)/g;
  const digits = (s) => String(s || '').replace(/\D/g, '');
  function prettyPhone(d) {
    if (!d) return '';
    if (d.startsWith('02')) return d.length === 9 ? `02-${d.slice(2, 5)}-${d.slice(5)}` : `02-${d.slice(2, 6)}-${d.slice(6)}`;
    return d.length === 10 ? `${d.slice(0, 3)}-${d.slice(3, 6)}-${d.slice(6)}` : `${d.slice(0, 3)}-${d.slice(3, 7)}-${d.slice(7)}`;
  }
  // 글에 나온 순서대로 차번호(P)·전화번호(T)
  function tokens(text) {
    const out = [];
    for (const m of (text || '').matchAll(PLATE_RE)) out.push({ i: m.index, p: true, v: norm(m[0]) });
    for (const m of (text || '').matchAll(PHONE_RE)) out.push({ i: m.index, p: false, v: digits(m[0]) });
    return out.sort((a, b) => a.i - b.i);
  }
  const phoneFor = {};
  let phoneStrong = false; // 차번호 바로 옆에 붙은 번호인지 (자동 저장은 이때만)
  let lastText = '';
  /** 이 차량 고객 전화번호: 같은 화면에서 그 차번호 바로 뒤(없으면 앞)에 나온 번호 */
  function detectPhone(plate) {
    if (!plate) return null;
    let text = '';
    if (selector) {
      for (const d of docs()) {
        let el = null;
        try { el = d.querySelector(selector); } catch {}
        if (el) {
          // 지정 영역이 속한 큰 덩어리(상세 화면)에서 찾기
          let box = el;
          const has = new RegExp(PHONE_RE.source);
          for (let k = 0; k < 6 && box.parentElement && !has.test(readAll(box)); k++) box = box.parentElement;
          text = readAll(box);
          break;
        }
      }
    }
    if (!text) {
      for (const d of docs()) {
        text += '\n' + (d.body ? d.body.innerText : '');
        for (const f of d.querySelectorAll('input,textarea,select')) if (isVisible(f)) text += '\n' + readEl(f);
      }
    }
    lastText = text;
    const t = tokens(text);
    let found = null;
    phoneStrong = false;
    // 차번호가 여러 곳(탭 제목·목록·상세)에 나오므로 나온 곳마다 바로 옆 번호를 찾아봄
    for (let i = 0; i < t.length && !found; i++) {
      if (!(t[i].p && t[i].v === plate)) continue;
      for (let k = i + 1; k < t.length; k++) {
        if (t[k].p && t[k].v !== plate) break;
        if (!t[k].p) { found = t[k].v; break; }
      }
      // (앞쪽 번호는 보지 않음: 카호스 목록에서는 윗줄 다른 고객 번호라서)
    }
    phoneStrong = !!found;
    if (!found) {
      const ph = uniq(t.filter((x) => !x.p).map((x) => x.v));
      if (ph.length === 1) found = ph[0];
    }
    if (found) phoneFor[plate] = found;
    return found || phoneFor[plate] || null;
  }

  const findPlates = (text) => [...(text || '').matchAll(PLATE_RE)].map((m) => norm(m[0]));

  function pretty(p) {
    const m = p && p.match(PLATE_FULL);
    if (!m) return p || '';
    return `${m[1] ? m[1] + ' ' : ''}${m[2]}${m[3]} ${m[4]}`;
  }
  // "83머4472" → "팔삼 머, 사사칠이" (방송에서 흔히 읽는 방식)
  function spoken(p) {
    const m = p.match(PLATE_FULL);
    if (!m) return p;
    const spell = (d) => d.split('').map((c) => DIGIT[+c]).join('');
    return `${m[1] ? m[1] + ' ' : ''}${spell(m[2])} ${m[3]}, ${spell(m[4])}`;
  }

  function readEl(el) {
    if (!el) return '';
    const tag = el.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA') return el.value || '';
    if (tag === 'SELECT') return el.selectedOptions?.[0]?.text || '';
    return el.innerText || el.textContent || '';
  }
  function readAll(el) {
    let t = readEl(el);
    if (el.querySelectorAll) for (const f of el.querySelectorAll('input,textarea,select')) t += '\n' + readEl(f);
    return t;
  }
  const isVisible = (el) => !!(el.offsetParent || el.getClientRects().length);

  function docs() {
    const list = [document];
    for (const f of document.querySelectorAll('iframe,frame')) {
      try {
        const d = f.contentDocument;
        if (d && d.body) list.push(d);
      } catch {
        /* 다른 도메인 프레임은 읽을 수 없음 */
      }
    }
    return list;
  }

  function detect() {
    if (selector) {
      let el = null;
      for (const d of docs()) {
        try {
          el = d.querySelector(selector);
        } catch {}
        if (el) break;
      }
      if (!el) return { plate: null, candidates: [], source: 'missing' };
      const ps = uniq(findPlates(readAll(el)));
      return ps.length ? { plate: ps[0], candidates: [], source: 'area' } : { plate: null, candidates: [], source: 'area-empty' };
    }
    const all = [];
    const sel = [];
    for (const d of docs()) {
      let t = d.body ? d.body.innerText : '';
      for (const f of d.querySelectorAll('input,textarea,select')) if (isVisible(f)) t += '\n' + readEl(f);
      all.push(...findPlates(t));
      for (const el of d.querySelectorAll(SELECTED_SEL)) if (isVisible(el)) sel.push(...findPlates(readAll(el)));
      const ae = d.activeElement;
      if (ae && ae !== d.body && ae !== hostEl) sel.push(...findPlates(readEl(ae)));
    }
    const s = uniq(sel);
    const a = uniq(all);
    if (s.length === 1) return { plate: s[0], candidates: a.length > 1 ? a.slice(0, 12) : [], source: 'selected' };
    if (a.length === 1) return { plate: a[0], candidates: [], source: 'single' };
    if (a.length === 0) return { plate: null, candidates: [], source: 'none' };
    return { plate: null, candidates: a.slice(0, 12), source: 'many' };
  }

  // ───────── 상태 ─────────
  let settings = { ...DEFAULTS };
  let enabled = false;
  let selector = null;
  let pos = null;
  let auto = { plate: null, candidates: [], source: 'none' };
  let autoSig = '';
  let manualPlate = null;
  let lastShown = null;
  let speakingNow = false;
  let hostEl = null;
  let root = null;
  let $ = {};
  let observer = null;
  let timer = null;
  let debounce = null;
  let picking = false;

  let heldPlate = null; // 마지막으로 확실히 인식된 차량 (화면이 잠깐 바뀌어도 유지)
  let lockUntil = 0; // 방송 중/직후에는 차량을 바꾸지 않음

  const currentPlate = () => manualPlate || auto.plate || heldPlate;
  const save = (obj) => chrome.storage.local.set(obj).catch(() => {});
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const nowTime = () => new Date().toTimeString().slice(0, 5);

  function refresh() {
    if (!hostEl) return;
    if (speakingNow || Date.now() < lockUntil) return;
    const next = detect();
    const sig = JSON.stringify(next);
    if (sig !== autoSig) {
      autoSig = sig;
      // 입고 프로그램에서 "다른 차량"을 새로 골랐을 때만 바꿈.
      // 인식이 잠깐 끊기거나 화면이 갱신되는 정도로는 선택을 풀지 않음.
      if (next.plate && next.plate !== heldPlate) {
        heldPlate = next.plate;
        manualPlate = null;
      }
      auto = next;
    }
    render();
  }
  function schedule() {
    clearTimeout(debounce);
    debounce = setTimeout(refresh, 300);
  }

  // ───────── 화면 ─────────
  const CSS = `
  :host{all:initial}
  .w{--f:'Pretendard','Malgun Gothic','Apple SD Gothic Neo',sans-serif;--ink:#1d2733;--sub:#5b6773;
    font:14px/1.45 var(--f);color:var(--ink);background:#f6f7f4;border:1px solid #c9cfc8;border-radius:12px;
    box-shadow:0 10px 30px rgba(20,30,40,.28);width:284px;overflow:hidden}
  .hd{display:flex;align-items:center;gap:2px;padding:7px 6px 7px 12px;background:var(--ink);color:#fff;cursor:move;user-select:none;touch-action:none}
  .ttl{flex:1;font-weight:700;font-size:13px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .ic{all:unset;width:28px;height:28px;display:grid;place-items:center;border-radius:6px;cursor:pointer;color:#cfd6dd;font-size:15px}
  .ic:hover{background:rgba(255,255,255,.12);color:#fff}
  .body{padding:14px 14px 12px}
  .plate{position:relative;background:#fff;border:2.5px solid var(--ink);border-radius:7px;text-align:center;
    font-size:30px;font-weight:800;letter-spacing:.02em;padding:8px 18px;font-variant-numeric:tabular-nums;white-space:nowrap}
  .plate::before,.plate::after{content:'';position:absolute;top:50%;width:6px;height:6px;border-radius:50%;background:#a3acb4;transform:translateY(-50%)}
  .plate::before{left:7px}.plate::after{right:7px}
  .plate.empty{color:#97a1aa;font-size:17px;font-weight:600;padding:15px 18px}
  .plate.bump{animation:bump .6s ease-out}
  @keyframes bump{from{background:#ffeaa0}to{background:#fff}}
  .src{font-size:12px;color:var(--sub);margin:7px 2px 10px;min-height:17px}
  .src button{all:unset;color:#1f5fa8;text-decoration:underline;cursor:pointer;margin-left:4px}
  .chips{display:flex;flex-wrap:wrap;gap:6px;margin:-2px 0 10px}
  .chip{all:unset;cursor:pointer;padding:5px 9px;border:1.5px solid var(--ink);border-radius:5px;background:#fff;font-weight:700;font-size:13px}
  .phone{display:flex;align-items:center;gap:6px;flex-wrap:wrap;background:#fff;border:1px solid #c9cfc8;border-radius:8px;padding:7px 8px;margin:0 0 4px}
  .phone span{flex:1;font-weight:700;font-size:15px;font-variant-numeric:tabular-nums;white-space:nowrap}
  .pbtn{all:unset;cursor:pointer;padding:6px 9px;border-radius:6px;background:#5b6773;color:#fff;font-size:12.5px;font-weight:700}
  .pbtn.call{background:#1f5fa8}
  .pbtn:focus-visible{outline:2px solid #3b82f6;outline-offset:2px}
  .chip.on{background:var(--ink);color:#fff}
  .btn{all:unset;box-sizing:border-box;display:block;width:100%;text-align:center;padding:12px 10px;border-radius:9px;
    font-weight:700;font-size:15px;color:#fff;cursor:pointer;margin-top:8px}
  .go{background:#1f7a4d}.go:hover{background:#18653f}
  .warn{background:#b35c00}.warn:hover{background:#984e00}
  .stop{background:#fff;color:#b3261e;border:1.5px solid #b3261e}
  .miss{background:#fff;color:#d9480f;border:1.5px solid #d9480f;padding:9px 10px;font-size:14px}.miss:hover{background:#fff4ee}
  .busy{opacity:.45;pointer-events:none}
  .ic:focus-visible,.btn:focus-visible,.chip:focus-visible,.sbtn:focus-visible,.src button:focus-visible{outline:2px solid #3b82f6;outline-offset:2px}
  .log{font-size:12px;color:var(--sub);margin-top:10px;min-height:16px}
  .log.err{color:#b3261e}
  .cfg{border-top:1px solid #d5d9d4;padding:12px 14px 14px;display:grid;gap:10px;max-height:55vh;overflow:auto;background:#eceee9}
  label{display:grid;gap:4px;font-size:12px;color:#3c4752;font-weight:600}
  input,textarea,select{font:inherit;font-size:13px;font-weight:400;color:var(--ink);background:#fff;border:1px solid #c3c9c2;border-radius:6px;padding:6px 8px;box-sizing:border-box;width:100%}
  textarea{resize:vertical;min-height:56px}
  input[type=checkbox]{width:auto}
  input[type=range]{padding:0}
  .row{display:flex;gap:6px}
  .sbtn{all:unset;flex:1;text-align:center;padding:7px 8px;border-radius:6px;background:#fff;border:1px solid #9aa4ad;cursor:pointer;font-size:12px;font-weight:600}
  .sbtn:hover{border-color:var(--ink)}
  .hint{font-size:11.5px;color:var(--sub);font-weight:400}
  .chk{display:flex;align-items:center;gap:6px}
  .w.min .body,.w.min .cfg{display:none}
  [hidden]{display:none!important}
  .hl{position:fixed;pointer-events:none;border:2px solid #e0a100;background:rgba(255,200,0,.18);border-radius:4px;z-index:2147483647}
  .pickbar{position:fixed;left:50%;top:12px;transform:translateX(-50%);background:#1d2733;color:#fff;padding:9px 16px;border-radius:8px;
    font:13px/1.4 'Malgun Gothic',sans-serif;box-shadow:0 6px 18px rgba(0,0,0,.3);z-index:2147483647}
  @media (prefers-reduced-motion:reduce){.plate.bump{animation:none}}
  `;

  const HTML = `
  <div class="w" data-w>
    <div class="hd" data-drag>
      <span class="ttl" data-ttl>성열카 매니저</span>
      <button class="ic" data-act="min" title="접기/펼치기" aria-label="접기/펼치기">–</button>
      <button class="ic" data-act="cfg" title="설정" aria-label="설정">⚙</button>
      <button class="ic" data-act="close" title="이 사이트에서 끄기" aria-label="닫기">×</button>
    </div>
    <div class="body">
      <div class="plate empty" data-plate>차번호 없음</div>
      <div class="src" data-src></div>
      <div class="chips" data-chips hidden></div>
      <div class="phone" data-phonerow hidden>
        <span data-phone></span>
        <button class="pbtn call" data-act="call">📞 휴대폰으로 전화</button>
        <button class="pbtn" data-act="sms">완료 문자</button>
        <button class="pbtn call" data-act="photo">📷 사진 문자</button>
      </div>
      <button class="btn go" data-act="done">정비 완료 호출</button>
      <button class="btn warn" data-act="check">작업장 호출 (점검 안내)</button>
      <button class="btn miss" data-act="missed">못 받은 손님 +1</button>
      <button class="btn stop" data-act="stop" hidden>방송 멈추기</button>
      <div class="log" data-log></div>
    </div>
    <div class="cfg" data-cfg hidden>
      <label>차번호 직접 입력
        <div class="row"><input data-manual placeholder="예: 12가3456"><button class="sbtn" data-act="apply" style="flex:0 0 52px">적용</button></div>
      </label>
      <div>
        <div class="row"><button class="sbtn" data-act="pick">인식 영역 지정</button><button class="sbtn" data-act="unpick">지정 해제</button></div>
        <div class="hint" data-pickinfo style="margin-top:5px"></div>
      </div>
      <label>방송 스피커<select data-k="output"><option value="tablet">태블릿에 연결된 블루투스 스피커</option><option value="pc">이 PC 스피커</option></select></label>
      <div data-tabletcfg style="display:grid;gap:8px">
        <div class="row">
          <label style="flex:2">태블릿 주소<input data-k="tabletHost" placeholder="예: 192.168.0.23"></label>
          <label style="flex:1">연결 코드<input data-k="tabletCode" type="password" autocomplete="off" inputmode="numeric" maxlength="4" placeholder="4자리"></label>
        </div>
        <button class="sbtn" data-act="ping">연결 확인</button>
        <div class="hint">태블릿 안내방송 앱 첫 화면의 'PC에서 방송하기'에 나온 값을 넣으세요. 문구, 차임, 목소리는 태블릿 앱 설정을 따릅니다.</div>
      </div>
      <div data-pccfg style="display:grid;gap:10px">
      <label>정비 완료 문구<textarea data-tpl="tplDone"></textarea></label>
      <label>작업장 호출 문구<textarea data-tpl="tplCheck"></textarea></label>
      <div class="hint">{차번호} 자리에 차번호가 들어갑니다.</div>
      <div class="row">
        <label style="flex:1">반복 횟수<select data-k="repeat"><option value="1">1번</option><option value="2">2번</option><option value="3">3번</option></select></label>
        <label style="flex:1">말 속도 <span data-ratev></span><input type="range" min="0.6" max="1.3" step="0.05" data-k="rate"></label>
      </div>
      <label>음성<select data-k="voiceName"><option value="">자동 선택 (가장 자연스러운 음성)</option></select></label>
      <div class="hint" data-voicehint hidden>더 자연스러운 목소리는 엣지(Edge) 브라우저에서 이 확장을 쓰면 나옵니다. (SunHi, InJoon Natural 음성)</div>
      <label class="chk"><input type="checkbox" data-k="chime">방송 전 차임벨 (블루투스 스피커 깨우기)</label>
      </div>
      <button class="sbtn" data-act="test">미리 듣기</button>
      <div class="hint">버전 ${chrome.runtime.getManifest().version} (새 버전은 자동으로 적용됩니다)</div>
    </div>
    <div class="hl" data-hl hidden></div>
    <div class="pickbar" data-pickbar hidden>선택된 차량 번호가 표시되는 곳을 클릭하세요 (취소: Esc)</div>
  </div>`;

  function mount() {
    if (hostEl) return;
    hostEl = document.createElement('div');
    hostEl.id = 'sy-announcer-host';
    hostEl.style.cssText = 'all:initial;position:fixed;z-index:2147483646;right:16px;bottom:16px;';
    root = hostEl.attachShadow({ mode: 'closed' });
    root.innerHTML = `<style>${CSS}</style>${HTML}`;
    document.documentElement.appendChild(hostEl);

    $ = {};
    for (const el of root.querySelectorAll('[data-w],[data-ttl],[data-plate],[data-src],[data-chips],[data-phonerow],[data-phone],[data-log],[data-cfg],[data-manual],[data-pickinfo],[data-voicehint],[data-tabletcfg],[data-pccfg],[data-hl],[data-pickbar],[data-ratev],[data-drag]')) {
      for (const k of Object.keys(el.dataset)) $[k] = el;
    }
    $.btnDone = root.querySelector('[data-act="done"]');
    $.btnCheck = root.querySelector('[data-act="check"]');
    $.btnStop = root.querySelector('[data-act="stop"]');

    if (pos) place(pos.x, pos.y);
    bindUI();
    fillSettings();
    loadVoices();

    observer = new MutationObserver(schedule);
    observer.observe(document.body, {
      subtree: true, childList: true, characterData: true, attributes: true,
      attributeFilter: ['class', 'aria-selected', 'aria-current', 'value', 'selected', 'style'],
    });
    for (const ev of ['input', 'change', 'click', 'keyup', 'focusin']) document.addEventListener(ev, schedule, true);
    timer = setInterval(refresh, 2000);
    refresh();
  }

  function unmount() {
    if (!hostEl) return;
    stopPick();
    observer?.disconnect();
    clearInterval(timer);
    for (const ev of ['input', 'change', 'click', 'keyup', 'focusin']) document.removeEventListener(ev, schedule, true);
    hostEl.remove();
    hostEl = null;
    root = null;
    autoSig = '';
    lastShown = null;
  }

  const SRC_TEXT = {
    area: '지정한 영역에서 자동 인식',
    selected: '선택된 차량에서 자동 인식',
    single: '화면에서 자동 인식',
    many: '차량이 여러 대 보입니다. 방송할 차량을 누르세요.',
    none: '화면에서 차번호를 찾지 못했습니다.',
    missing: '지정한 영역이 이 화면에 없습니다.',
    'area-empty': '지정한 영역에 차번호가 없습니다.',
  };

  /** 차번호 주변 글 (휴대폰 도우미가 여기서 차 이름을 찾아 연락처 이름을 만듦: K3 0474 등) */
  function snippet(p) {
    const s = String(lastText || '').replace(/\s+/g, ' ');
    const re = new RegExp([...p].map((c) => c.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('\\s?'));
    // 차번호가 화면 여러 곳(탭 제목·목록·상세)에 나오므로 나온 곳마다 주변 글을 모음
    const g = new RegExp(re.source, 'g');
    const parts = [];
    let m;
    while ((m = g.exec(s)) && parts.length < 6) parts.push(s.slice(Math.max(0, m.index - 200), m.index + m[0].length + 200));
    return parts.join(' | ').slice(0, 2800);
  }

  // 같은 차량·휴대폰 번호가 3초 동안 그대로 보이면 휴대폰 연락처에 자동 저장 (같은 고객은 한 번만)
  const savedKeys = new Map();
  let saveKey = null;
  function scheduleSave(p) {
    const ph = p && phoneStrong && curPhone && curPhone.startsWith('01') ? curPhone : null;
    const key = ph ? `${p}/${ph}` : null;
    if (key === saveKey) return;
    saveKey = key;
    const recent = (k) => savedKeys.has(k) && Date.now() - savedKeys.get(k) < 5 * 60000; // 같은 고객은 5분에 한 번
    if (!key || recent(key) || !String(settings.tabletHost || '').trim()) return;
    setTimeout(() => {
      if (saveKey !== key || recent(key)) return;
      savedKeys.set(key, Date.now());
      remote('save', { plate: p, phone: ph, info: snippet(p) }).then((r) => {
        if (!r || !r.ok) savedKeys.delete(key);
        else if (r.msg) setLog(`${nowTime()}  ${r.msg}`);
      });
    }, 3000);
  }

  // ───────── 화면에 번호가 없는 차량: 휴대폰 연락처에서 찾기 → 표시 + 카호스 고객 전화번호에 등록 ─────────
  const contactFor = {}; // 차번호 → 연락처에서 찾은 번호
  const strongFor = {}; // 연락처 이름이 확실히 맞는 차번호
  const looked = {}; // 차번호 → 마지막으로 물어본 시각
  function lookupContact(p) {
    if (!p || contactFor[p]) return;
    if (!String(settings.tabletHost || '').trim()) {
      // 태블릿 주소가 없으면 휴대폰에 물어볼 수 없음 → 조용히 넘어가지 말고 알려 줌
      if (!looked.__nohost) { looked.__nohost = 1; setLog('연락처를 찾으려면 ⚙ 설정에 태블릿 주소와 연결 코드를 넣으세요. (태블릿 안내방송 앱 첫 화면에 나옴)', true); }
      return;
    }
    if (looked[p] && Date.now() - looked[p] < 60000 && (looked[p + '#c'] || '') === customerName(p)) return;
    looked[p + '#c'] = customerName(p);
    looked[p] = Date.now();
    remote('lookup', { plate: p, info: snippet(p), customer: customerName(p) }).then((r) => {
      const here = currentPlate() === p;
      if (!r || !r.ok) {
        delete looked[p];
        if (here) setLog(TABLET_ERR[r && r.reason] || '연락처 찾기: 태블릿에 연결하지 못했습니다.', true);
        return;
      }
      if (!r.answered) {
        delete looked[p];
        if (here) setLog("휴대폰이 연락처 찾기에 답하지 않습니다. 휴대폰의 안내방송 앱과 '전화·문자 도우미'를 둘 다 새 버전으로 업데이트하세요. (태블릿 앱도 새 버전이어야 함)", true);
        return;
      }
      if (!r.phone) { if (here) setLog(`${pretty(p)}: 휴대폰 연락처에도 번호가 없습니다.`); return; }
      contactFor[p] = r.phone;
      if (here) {
        render();
        setLog(r.strong ? `${pretty(p)} 휴대폰 연락처에서 ${prettyPhone(r.phone)} 찾음`
          : `${pretty(p)} 연락처에서 ${prettyPhone(r.phone)} 찾음 (뒤 4자리만 맞아서 카호스에는 등록 안 함)`);
      }
      // 연락처 이름이 확실히 맞을 때만(K3 0474 · 차번호 전체) 카호스에 등록
      if (r.strong) { strongFor[p] = r.name || carName(snippet(p), p) || true; registerInCarhos(p, r.phone, r.name || carName(snippet(p), p) || ''); }
    });
  }

  // ───────── 연락처 이름 (휴대폰 도우미 CarName.kt 와 똑같은 규칙) ─────────
  // K3 0474, DN8 1866 (차 이름이 숫자로 끝나면 띄움) / 스파크1883, 쏘렌토2795 (붙임) / AD1842 (세대 코드)
  const CN_MODELS = [
    '아반떼', '쏘나타', '소나타', '그랜저', '그랜져', '투싼', '싼타페', '산타페', '팰리세이드', '코나', '베뉴', '캐스퍼',
    '스타렉스', '스타리아', '포터', '아이오닉5', '아이오닉6', '아이오닉', 'i30', 'i40', '엑센트', '베르나', '벨로스터',
    '에쿠스', '제네시스', '맥스크루즈', '베라크루즈', '트라제', '테라칸', '갤로퍼', '마이티', '쏠라티', '넥쏘', '리베로', 'ix35', 'ix',
    'G70', 'G80', 'G90', 'GV60', 'GV70', 'GV80', 'EQ900',
    '모닝', '레이', 'K3', 'K5', 'K7', 'K8', 'K9', '니로', '셀토스', '스포티지', '쏘렌토', '모하비', '카니발', '쏘울',
    '스토닉', '스팅어', '봉고3', '봉고', '뉴카렌스', '카렌스', '오피러스', '로체', '포르테', '프라이드', 'EV3', 'EV6', 'EV9',
    '타스만', '레이EV',
    '스파크', '마티즈', '아베오', '크루즈', '말리부', '트랙스', '트레일블레이저', '올란도', '캡티바', '윈스톰', '임팔라',
    '라세티', '젠트라', '토스카', '다마스', '라보', '이쿼녹스', '콜로라도', '트래버스',
    'SM3', 'SM5', 'SM6', 'SM7', 'QM3', 'QM5', 'QM6', 'XM3', '아르카나', '그랑콜레오스', '클리오',
    '티볼리', '코란도스포츠', '코란도', '렉스턴스포츠', '렉스턴', '무쏘', '체어맨', '토레스', '액티언', '카이런', '로디우스',
  ].sort((a, b) => b.length - a.length);
  const CN_GEN = {
    아반떼: ['AD', 'MD', 'HD', 'CN7', 'XD'], 쏘나타: ['LF', 'YF', 'NF', 'EF', 'DN8'], 그랜저: ['HG', 'IG', 'TG', 'GN7'],
    투싼: ['TL', 'NX4'], 싼타페: ['DM', 'TM', 'MX5', 'CM'], 제네시스: ['BH', 'DH'], 에쿠스: ['VI'], 스포티지: ['QL'],
  };
  const CN_ALIAS = { 소나타: '쏘나타', 그랜져: '그랜저', 산타페: '싼타페' };
  const cnAscii = (c) => c.charCodeAt(0) < 128 && /[A-Za-z0-9]/.test(c);
  function shortModel(snip, plate) {
    const s = String(snip || '').replace(/\s+/g, ' ').replace(/봉고\s?(Ⅲ|III|3)/g, '봉고3');
    if (!s.trim()) return null;
    const pre = new RegExp([...plate].map((c) => c.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('\\s?'), 'g');
    const plates = [];
    let m;
    while ((m = pre.exec(s))) plates.push([m.index, m.index + m[0].length - 1]);
    const centers = plates.length ? plates.map((r) => r[0]) : [Math.floor(s.length / 2)];
    let best = null, bestAt = -1;
    const taken = [];
    const low = s.toLowerCase();
    for (const md of CN_MODELS) {
      let i = low.indexOf(md.toLowerCase());
      while (i >= 0) {
        const before = i > 0 ? s[i - 1] : ' ';
        const after = s[i + md.length] || ' ';
        const okBefore = !(cnAscii(md[0]) && cnAscii(before));
        const okAfter = !(/\d/.test(md[md.length - 1]) && /\d/.test(after));
        const inPlate = plates.some((r) => i <= r[1] && i + md.length > r[0]);
        const st = i, en = i + md.length - 1;
        const inLonger = taken.some((r) => r[0] <= st && en <= r[1]);
        if (okBefore && okAfter && !inPlate) taken.push([st, en]);
        if (okBefore && okAfter && !inPlate && !inLonger) {
          const d = Math.min(...centers.map((c) => Math.abs(i - c)));
          if (!best || d < best[0] || (d === best[0] && md.length > best[1].length)) { best = [d, md]; bestAt = i; }
        }
        i = low.indexOf(md.toLowerCase(), i + 1);
      }
    }
    if (!best) return null;
    const raw = best[1];
    const model = CN_ALIAS[raw] || raw;
    let rest = s.slice(bestAt + raw.length).replace(/^[ \[\-_/]+/, '');
    if (model === '포터' || model === '봉고') rest = rest.replace(/^(2|II|Ⅱ)/, '').trimStart();
    const codes = CN_GEN[model] || [];
    const head = rest.split(')')[0].slice(0, 30);
    const words = (head.match(/[A-Za-z0-9]+/g) || []).map((w) => w.toUpperCase());
    const before5 = s.slice(Math.max(0, bestAt - 5), bestAt).trim().toUpperCase();
    const code = words.find((w) => codes.includes(w)) || codes.find((c) => before5.endsWith(c));
    if (code) return code;
    if (model === '투싼' && /^ix/i.test(rest)) return 'ix';
    rest = rest.replace(/^\(+/, '');
    if (/^(하이브리드|HEV|HYBRID)/i.test(rest)) return model + 'HEV';
    if (model === '스포티지' && /^R(?![A-Za-z])/i.test(rest)) return '스포R';
    if (model === '쏘렌토' && /^R(?![A-Za-z])/i.test(rest)) return '쏘렌토R';
    if (model === '포터' && /^EV/i.test(rest)) return '포터EV';
    return model;
  }
  function carName(snip, plate) {
    const last4 = (plate.match(/(\d{4})$/) || [])[1];
    const m = last4 && shortModel(snip, plate);
    if (!m) return null;
    return /\d$/.test(m) ? `${m} ${last4}` : `${m}${last4}`;
  }

  /** 연결된 고객 이름이 '(이름 없음)'이면 true → 쏘렌토2795 형식으로 이름을 넣음 */
  // 이름이 비었거나 '(이름 없음)' 또는 차번호 그대로(예: 59오8721)면 → LF8721 형식 이름으로 바꿈
  const plateLike = (v) => /^(?:[가-힣]{2})?\s?\d{2,3}\s?[가-힣]\s?\d{4}$/.test(String(v || '').trim());
  const nameless = () => [...document.querySelectorAll('button[aria-label^="고객 정보 보기"]')]
    .some((b) => isVisible(b) && (/이름 없음/.test(b.getAttribute('aria-label') || '') ||
      plateLike((b.getAttribute('aria-label') || '').replace(/^고객 정보 보기:\s*/, ''))));
  const emptyName = (v) => !String(v || '').trim() || /^\(?이름 없음\)?$/.test(String(v).trim()) || String(v).trim() === '-' || plateLike(v);
  /** 카호스 정비 상세에 '고객 미등록'이 보이면 true */
  const unregistered = () => [...document.querySelectorAll('button')].some((b) => btnText(b) === '고객 미등록' && isVisible(b));

  // ───────── 화면에 번호가 없으면 오른쪽 '고객' 탭(추가 연락처 포함)을 잠깐 열어 확인 ─────────
  const peeked = {}; // 차번호 → 확인한 시각
  const peekPhone = {}; // 차번호 → 고객 탭에서 찾은 번호 (차번호 바로 뒤에 나온 것)
  async function peekCustomerTab(p) {
    if (!/carhos\.com$/.test(location.hostname) || peeked[p]) return false;
    const tabs = [...document.querySelectorAll('[role=tab]')].filter(isVisible);
    const custTab = tabs.find((t) => btnText(t) === '고객');
    if (!custTab || custTab.getAttribute('aria-selected') === 'true') { peeked[p] = Date.now(); return false; }
    peeked[p] = Date.now();
    const back = tabs.find((t) => t.getAttribute('aria-selected') === 'true' && t !== custTab);
    custTab.click();
    await sleepMs(700);
    const ph = detectPhone(p);
    if (ph && phoneStrong) peekPhone[p] = ph;
    if (back && document.contains(back)) back.click();
    return true;
  }

  /** 카호스 정비 상세의 고객 이름 ('고객 정보 보기: 김지은'). 이름 없음·차번호 이름이면 '' */
  function customerName(p) {
    for (const b of document.querySelectorAll('button[aria-label^="고객 정보 보기"]')) {
      if (!isVisible(b)) continue;
      const n = (b.getAttribute('aria-label') || '').replace(/^고객 정보 보기:\s*/, '').trim();
      if (!n || n === '-' || /이름 없음/.test(n) || norm(n) === p || findPlates(n).length) continue;
      return n;
    }
    return '';
  }

  const sleepMs = (ms) => new Promise((r) => setTimeout(r, ms));
  const registered = new Set();
  let busyUntil = 0; // 정비 상세 창이 안 열려 있으면 5초 뒤 다시 시도
  function setNative(el, v) {
    const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, v);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
  }
  const btnText = (b) => (b.innerText || '').trim();
  /**
   * 카호스 정비 상세의 고객 칸에 연락처 번호 넣기
   *  - 고객이 연결돼 있으면 '고객 관리' → 전화번호 칸이 비어 있을 때만 넣고 '수정'
   *  - 고객이 없으면 '고객 등록' → 그 번호의 고객이 이미 카호스에 있으면 그 고객을 연결,
   *    없으면 휴대폰 연락처 이름(예: DM0976)으로 새로 등록
   */
  async function registerInCarhos(plate, phone, name) {
    if (!/carhos\.com$/.test(location.hostname) || registered.has(plate) || busyUntil > Date.now()) return;
    registered.add(plate);
    busyUntil = Date.now() + 12000;
    const findOpen = () => [...document.querySelectorAll('button')]
      .filter((b) => (btnText(b) === '고객 관리' || btnText(b) === '고객 등록') && isVisible(b))
      .sort((a, b) => b.getBoundingClientRect().x - a.getBoundingClientRect().x)[0];
    let openBtn = findOpen();
    // 오른쪽 칸이 '차량 정보' 등 다른 탭이면 '고객' 탭으로 잠깐 바꿨다가 끝나면 되돌림
    let backTab = null;
    if (!openBtn) {
      const tabs = [...document.querySelectorAll('[role=tab]')].filter(isVisible);
      const custTab = tabs.find((t) => btnText(t) === '고객');
      if (custTab) {
        backTab = tabs.find((t) => t.getAttribute('aria-selected') === 'true' && t !== custTab) || null;
        custTab.click();
        for (let i = 0; i < 10 && !openBtn; i++) { await sleepMs(150); openBtn = findOpen(); }
      }
    }
    const restore = () => { if (backTab && document.contains(backTab)) setTimeout(() => backTab.click(), 300); };
    if (!openBtn) {
      registered.delete(plate); // 정비 상세가 안 열려 있음 → 나중에 다시
      setLog(`${pretty(plate)} 번호를 카호스에 넣으려면 정비 상세를 열어 두세요.`);
      return;
    }
    openBtn.click();
    let dlg = null;
    for (let i = 0; i < 20 && !dlg; i++) {
      await sleepMs(150);
      dlg = [...document.querySelectorAll('[role=dialog]')].find((d) => /고객 연락처 (수정|등록)/.test(d.innerText || ''));
    }
    if (!dlg) { restore(); registered.delete(plate); return; }
    const buttons = () => [...dlg.querySelectorAll('button')];
    const cancel = () => { const c = buttons().find((b) => btnText(b) === '취소'); if (c) c.click(); restore(); };
    const fail = (why) => { cancel(); setLog(`카호스 등록 안 함: ${why}`, true); };
    // 이 창이 지금 차량 것인지 확인 ('58오0976 사용' 버튼)
    const useBtn = buttons().find((b) => / 사용$/.test(btnText(b)));
    if (!useBtn || norm(btnText(useBtn).replace(/ 사용$/, '')) !== plate) return fail('열린 고객 창이 다른 차량입니다.');
    const inputs = () => [...dlg.querySelectorAll('input')];
    const phoneInput = () => inputs().find((i) => /숫자만/.test(i.placeholder || ''));
    const nameInput = () => inputs().find((i) => /이름 또는 거래처명/.test(i.placeholder || ''));
    const isNew = /고객 연락처 등록/.test(dlg.innerText || '');
    let how = '';
    if (isNew) {
      // 같은 번호의 고객이 이미 있으면 그 고객을 연결 (중복 고객 만들지 않음)
      const q = inputs().find((i) => /검색/.test(i.placeholder || ''));
      let row = null;
      if (q) {
        setNative(q, phone);
        for (let i = 0; i < 24 && !row; i++) { // 카호스 검색은 2~3초 걸림
          await sleepMs(250);
          row = [...dlg.querySelectorAll('tr')].find((r) => digits(r.innerText).includes(phone));
        }
      }
      if (row) {
        row.click();
        await sleepMs(400);
        if (nameInput() && emptyName(nameInput().value) && name) {
          setNative(nameInput(), name); // 이름 없는 고객이면 쏘렌토2795 형식 이름을 넣음
          how = `기존 고객 연결 + 이름 '${name}'`;
        } else how = `기존 고객 '${(nameInput() && nameInput().value) || ''}' 연결`;
      } else {
        if (nameInput() && emptyName(nameInput().value)) {
          if (name) setNative(nameInput(), name);
          else { useBtn.click(); await sleepMs(150); }
        }
        setNative(phoneInput(), phone);
        how = `새 고객 '${(nameInput() && nameInput().value) || plate}' 등록`;
      }
    } else {
      if (!phoneInput()) return fail('전화번호 칸을 찾지 못했습니다.');
      const needPhone = !digits(phoneInput().value);
      const needName = !!name && nameInput() && emptyName(nameInput().value);
      if (!needPhone && !needName) { cancel(); return; } // 번호·이름 다 있으면 그대로
      if (!needPhone && digits(phoneInput().value) !== phone) { cancel(); return; } // 다른 번호의 고객이면 건드리지 않음
      if (needPhone) setNative(phoneInput(), phone);
      if (needName) setNative(nameInput(), name);
      how = [needPhone && '전화번호 추가', needName && `이름 '${name}'`].filter(Boolean).join(' + ');
    }
    await sleepMs(250);
    if (digits(phoneInput() && phoneInput().value) !== phone) return fail('전화번호가 입력되지 않았습니다.');
    const ok = buttons().reverse().find((b) => /^(수정|저장|추가|등록)$/.test(btnText(b)));
    if (!ok || ok.disabled) return fail('등록 버튼을 누를 수 없습니다.');
    ok.click();
    // 카호스가 "차량 주인이 바뀌었나요?"를 물으면 항상 '기존 고객 정보 수정' (차주 변경은 사장님이 직접)
    for (let i = 0; i < 12; i++) {
      await sleepMs(150);
      const keep = [...document.querySelectorAll('button')].find((b) => btnText(b) === '기존 고객 정보 수정' && isVisible(b));
      if (keep) { keep.click(); break; }
      if (!document.contains(dlg) || !isVisible(dlg)) break;
    }
    await sleepMs(900);
    restore();
    if (document.contains(dlg) && isVisible(dlg)) { setLog('카호스에 전화번호를 넣지 못했습니다. 직접 확인하세요.', true); return; }
    setLog(`${nowTime()}  카호스 ${pretty(plate)}: ${how} (${prettyPhone(phone)})`);
  }

  let curPhone = null;
  function render() {
    const p = currentPlate();
    curPhone = detectPhone(p);
    // 화면에 안 보여도 '고객' 탭(추가 연락처)에서 찾은 번호는 화면 번호처럼 씀
    if (!curPhone && p && peekPhone[p]) { curPhone = peekPhone[p]; phoneStrong = true; }
    if (!curPhone && p && contactFor[p]) curPhone = contactFor[p];
    scheduleSave(p);
    // 고객 미등록 차량인데 화면(고객 탭)에 번호가 있으면 → 카호스 고객으로 등록 (이름: 쏘렌토2795 형식)
    if (p && curPhone && phoneStrong && curPhone.startsWith('01') && (unregistered() || nameless())) {
      registerInCarhos(p, curPhone, carName(snippet(p), p) || '');
    }
    if (p && !curPhone && !peeked[p] && /carhos\.com$/.test(location.hostname)) {
      peekCustomerTab(p).then((did) => { if (did) render(); else lookupContact(p); });
    } else if (p && !curPhone) lookupContact(p);
    else if (p && strongFor[p] && curPhone === contactFor[p]) registerInCarhos(p, curPhone, typeof strongFor[p] === 'string' ? strongFor[p] : '');
    // 차번호만 있으면 버튼은 항상 보임 (번호가 화면에 없으면 휴대폰 연락처에서 차번호로 찾음)
    $.phonerow.hidden = !p;
    $.phone.textContent = curPhone ? prettyPhone(curPhone) : '연락처에서 찾기';
    $.phone.style.color = curPhone ? '' : 'var(--sub)';
    if (p !== lastShown) {
      $.plate.textContent = p ? pretty(p) : '차번호 없음';
      $.plate.classList.toggle('empty', !p);
      if (p) {
        $.plate.classList.remove('bump');
        void $.plate.offsetWidth;
        $.plate.classList.add('bump');
      }
      lastShown = p;
    }
    $.ttl.textContent = $.w.classList.contains('min') && p ? `${pretty(p)}` : '성열카 매니저';

    if (manualPlate) {
      $.src.innerHTML = '직접 고른 번호입니다.<button data-act="auto">자동 인식으로</button>';
    } else {
      $.src.textContent = !auto.plate && heldPlate
        ? '마지막으로 선택한 차량을 유지하고 있습니다.'
        : SRC_TEXT[auto.source] || '';
    }

    const showChips = !selector && auto.candidates.length > 1;
    $.chips.hidden = !showChips;
    if (showChips) {
      $.chips.innerHTML = '';
      for (const c of auto.candidates) {
        const b = document.createElement('button');
        b.className = 'chip' + (c === p ? ' on' : '');
        b.textContent = pretty(c);
        b.dataset.plate = c;
        $.chips.appendChild(b);
      }
    }
    $.pickinfo.textContent = selector
      ? '인식 영역이 지정되어 있습니다. 그 영역의 차번호만 읽습니다.'
      : '차량이 여러 대 보일 때, 입고 프로그램에서 선택한 차량 번호가 표시되는 곳을 한 번 지정해 두면 정확해집니다.';
  }

  // ───────── 카호스 정비 사진 목록 (carhos-hook.js가 화면 응답에서 읽어 줌) ─────────
  const orderCache = {}; // 차번호(띄어쓰기 없음) → { plate, mobile, photos:[{url,type}], time }
  let pushTimer = null;
  const pushQueue = {};
  window.addEventListener('message', (e) => {
    if (e.source !== window || !e.data || !Array.isArray(e.data.__syOrders)) return;
    for (const o of e.data.__syOrders) {
      const key = norm(o.plate || '');
      if (!key) continue;
      const prev = orderCache[key];
      // 같은 차가 여러 번 정비했으면 최근 것 (목록은 최근 순)
      if (prev && !o.mediaOnly && prev.id && o.id && prev.id > o.id) continue;
      const cur = { ...(prev || {}), ...o };
      if (o.photos == null && prev) cur.photos = prev.photos;
      if (o.mediaOnly && prev) { cur.mobile = prev.mobile; cur.customer = prev.customer; }
      orderCache[key] = cur;
      if (Array.isArray(cur.photos)) pushQueue[key] = cur; // 사진 0장도 알림 (최신 상태)
    }
    clearTimeout(pushTimer);
    pushTimer = setTimeout(pushOrders, 2000);
  });
  // 화면이 이미 받아 둔 목록 달라고 요청 (확장이 늦게 준비된 경우)
  window.postMessage({ __syWant: true }, location.origin);

  function pushOrders() {
    const list = Object.values(pushQueue).slice(0, 200);
    for (const k of Object.keys(pushQueue)) delete pushQueue[k];
    if (!list.length || !String(settings.tabletHost || '').trim()) return;
    // 한 번에 너무 크지 않게 15대씩 나눠 보냄
    const chunks = [];
    for (let i = 0; i < list.length; i += 15) chunks.push(list.slice(i, i + 15));
    Promise.all(chunks.map((c) => remote('photos', {
      orders: c.map((o) => ({ plate: o.plate, mobile: o.mobile || '', photos: o.photos || [] })),
    }))).then(() => { if (IS_REFRESH) chrome.runtime.sendMessage({ type: 'refresh-done' }).catch(() => {}); });
  }

  // 태블릿이 '카호스 목록 새로 받아 와' 하면 PC 확장이 안 보이는 탭을 잠깐 열어 받음.
  // 그 안 보이는 탭에서는 창을 띄우지 않고 목록만 넘긴 뒤 닫힘.
  const IS_REFRESH = /carhos\.com$/.test(location.hostname) && location.hash.includes('sy-refresh');
  async function pcLoop() {
    while (true) {
      try {
        if (!String(settings.tabletHost || '').trim()) { await sleep(10000); continue; }
        const r = await chrome.runtime.sendMessage({ type: 'pcpoll', host: settings.tabletHost, code: settings.tabletCode });
        // 휴대폰에서 온 진행 소식 (사진 문자 등) → 창에 표시
        for (const j of (r && r.jobs) || []) if (j.action === 'status' && j.msg && hostEl) setLog(j.msg, /안 됐|없|못/.test(j.msg) && !j.msg.includes('✓'));
        if (!r || r.skip) await sleep(20000);
        else if (!r.jobs || !r.jobs.length) await sleep(300);
      } catch (e) {
        if (/invalidated/i.test(String(e))) return; // 확장이 업데이트됨 → 페이지 새로고침 때 다시 시작
        await sleep(5000);
      }
    }
  }
  function cachedOrder(plate) {
    const k = norm(plate || '');
    if (orderCache[k]) return orderCache[k];
    const tail = k.slice(-5);
    return Object.values(orderCache).find((o) => norm(o.plate).slice(-5) === tail) || null;
  }

  function setLog(text, err = false) {
    $.log.textContent = text;
    $.log.classList.toggle('err', err);
  }

  function setSpeaking(on) {
    speakingNow = on;
    $.btnDone.classList.toggle('busy', on);
    $.btnCheck.classList.toggle('busy', on);
    $.btnStop.hidden = !on;
  }

  // ───────── 방송 ─────────
  let actx = null;
  // 딩-동-댕-동 4음 차임 (약 3.5초). 블루투스 스피커가 깨어나는 시간도 겸함
  async function chime() {
    try {
      actx = actx || new AudioContext();
      if (actx.state === 'suspended') await Promise.race([actx.resume(), sleep(300)]);
      if (actx.state !== 'running') return;
      const t0 = actx.currentTime + 0.08;
      const master = actx.createGain();
      master.gain.value = 0.32;
      master.connect(actx.destination);
      const notes = [523.25, 659.25, 783.99, 1046.5]; // 도 미 솔 (높은)도
      notes.forEach((f, i) => {
        const at = t0 + i * 0.62;
        const ring = i === notes.length - 1 ? 2.2 : 1.6;
        // 기음 + 배음을 섞어 실로폰/종소리처럼
        [[1, 1], [2, 0.28], [3, 0.08]].forEach(([mul, vol]) => {
          const o = actx.createOscillator();
          const g = actx.createGain();
          o.type = 'sine';
          o.frequency.value = f * mul;
          g.gain.setValueAtTime(0.0001, at);
          g.gain.exponentialRampToValueAtTime(vol, at + 0.015);
          g.gain.exponentialRampToValueAtTime(0.0001, at + ring / mul);
          o.connect(g).connect(master);
          o.start(at);
          o.stop(at + ring + 0.05);
        });
      });
      await sleep(3300);
    } catch {
      /* 차임 실패 시 음성만 */
    }
  }

  async function speakText(text) {
    try {
      return await chrome.runtime.sendMessage({
        type: 'speak', text, rate: Number(settings.rate), repeat: Number(settings.repeat), voiceName: settings.voiceName,
      });
    } catch (e) {
      return { ok: false, reason: /invalidated/i.test(String(e)) ? 'reload' : 'error' };
    }
  }

  async function announce(kind, plateOverride) {
    if (speakingNow) return;
    const plate = plateOverride || currentPlate();
    if (!plate) {
      setLog('차번호가 없습니다. 차량을 선택하거나 설정에서 직접 입력하세요.', true);
      return;
    }
    const label0 = kind === 'done' ? '정비 완료 호출' : '작업장 호출';
    if (settings.output === 'tablet') return sendToTablet(kind, plate, label0);
    const tpl = kind === 'done' ? settings.tplDone : settings.tplCheck;
    const text = tpl.split('{차번호}').join(spoken(plate));
    const label = kind === 'done' ? '정비 완료 호출' : '작업장 호출';
    setSpeaking(true);
    setLog(`${pretty(plate)} ${label} 방송 중…`);
    if (settings.chime) await chime();
    const res = await speakText(text);
    setSpeaking(false);
    lockUntil = Date.now() + 3000;
    if (res && res.ok) setLog(`${nowTime()}  ${pretty(plate)} ${label} 방송함`);
    else if (res && res.reason === 'stopped') setLog('방송을 멈췄습니다.');
    else if (res && res.reason === 'reload') setLog('확장 프로그램이 업데이트됐습니다. 페이지를 새로고침하세요.', true);
    else setLog('음성 출력에 실패했습니다. 설정에서 음성을 바꿔 보세요.', true);
  }

  const TABLET_ERR = {
    nohost: '태블릿 주소와 연결 코드를 입력하세요. (태블릿 안내방송 앱 첫 화면에 나옵니다)',
    code: '연결 코드가 맞지 않습니다. 태블릿 앱에 나온 4자리를 확인하세요.',
    offline: '태블릿에 연결하지 못했습니다. 태블릿 앱이 켜져 있고 같은 와이파이인지 확인하세요.',
    error: '태블릿이 방송 요청을 받지 못했습니다.',
    old: '태블릿 안내방송 앱이 옛 버전입니다. 태블릿에서 업데이트하세요.',
    nophone: '태블릿에 연결된 휴대폰이 없습니다. 휴대폰 앱을 켜 두세요.',
  };
  function remote(action, extra = {}) {
    return chrome.runtime
      .sendMessage({ type: 'remote', action, host: settings.tabletHost, code: settings.tabletCode, ...extra })
      .catch(() => ({ ok: false, reason: 'error' }));
  }
  async function sendToTablet(kind, plate, label) {
    if (!String(settings.tabletHost || '').trim()) {
      $.cfg.hidden = false;
      setLog(TABLET_ERR.nohost, true);
      return;
    }
    setSpeaking(true);
    setLog(`${pretty(plate)} ${label} 태블릿으로 보내는 중…`);
    const res = await remote('announce', { kind, plate });
    setSpeaking(false);
    lockUntil = Date.now() + 3000;
    if (res && res.ok) setLog(`${nowTime()}  ${pretty(plate)} ${label} 태블릿으로 보냄`);
    else setLog(TABLET_ERR[res && res.reason] || TABLET_ERR.error, true);
  }
  function showOutput() {
    const tab = settings.output === 'tablet';
    $.tabletcfg.hidden = !tab;
    $.pccfg.hidden = tab;
  }

  // ───────── 인식 영역 지정 ─────────
  function cssPath(el) {
    const doc = el.ownerDocument;
    const parts = [];
    while (el && el.nodeType === 1 && el !== doc.documentElement) {
      if (el.id && !/\d{3,}/.test(el.id) && doc.querySelectorAll('#' + CSS.escape(el.id)).length === 1) {
        parts.unshift('#' + CSS.escape(el.id));
        break;
      }
      let s = el.tagName.toLowerCase();
      const p = el.parentElement;
      if (p) {
        const same = [...p.children].filter((c) => c.tagName === el.tagName);
        if (same.length > 1) s += `:nth-of-type(${same.indexOf(el) + 1})`;
      }
      parts.unshift(s);
      el = p;
    }
    return parts.join(' > ');
  }

  const isOurs = (e) => e.composedPath().includes(hostEl);
  function onPickMove(e) {
    if (isOurs(e)) return void ($.hl.hidden = true);
    const r = e.target.getBoundingClientRect();
    Object.assign($.hl.style, { left: r.left + 'px', top: r.top + 'px', width: r.width + 'px', height: r.height + 'px' });
    $.hl.hidden = false;
  }
  function onPickBlock(e) {
    if (isOurs(e)) return;
    e.preventDefault();
    e.stopPropagation();
    e.stopImmediatePropagation();
  }
  function onPickClick(e) {
    if (isOurs(e)) return;
    onPickBlock(e);
    let el = e.target;
    let hit = el;
    for (let i = 0; i < 6 && el && el !== document.body; i++, el = el.parentElement) {
      if (findPlates(readAll(el)).length) {
        hit = el;
        break;
      }
    }
    selector = cssPath(hit);
    save({ [K.selector]: selector });
    stopPick();
    manualPlate = null;
    autoSig = '';
    refresh();
    setLog(findPlates(readAll(hit)).length ? '인식 영역을 지정했습니다.' : '영역을 지정했습니다. 지금은 차번호가 없지만 차량을 선택하면 읽습니다.');
  }
  function onPickKey(e) {
    if (e.key === 'Escape') {
      stopPick();
      setLog('영역 지정을 취소했습니다.');
    }
  }
  function startPick() {
    if (picking) return;
    picking = true;
    $.pickbar.hidden = false;
    document.addEventListener('mousemove', onPickMove, true);
    for (const ev of ['mousedown', 'mouseup', 'pointerdown', 'pointerup']) document.addEventListener(ev, onPickBlock, true);
    document.addEventListener('click', onPickClick, true);
    document.addEventListener('keydown', onPickKey, true);
  }
  function stopPick() {
    if (!picking) return;
    picking = false;
    if ($.pickbar) $.pickbar.hidden = true;
    if ($.hl) $.hl.hidden = true;
    document.removeEventListener('mousemove', onPickMove, true);
    for (const ev of ['mousedown', 'mouseup', 'pointerdown', 'pointerup']) document.removeEventListener(ev, onPickBlock, true);
    document.removeEventListener('click', onPickClick, true);
    document.removeEventListener('keydown', onPickKey, true);
  }

  // ───────── 이동/조작 ─────────
  function place(x, y) {
    const r = hostEl.getBoundingClientRect();
    const w = r.width || 284;
    x = Math.max(0, Math.min(window.innerWidth - w, x));
    y = Math.max(0, Math.min(window.innerHeight - 40, y));
    Object.assign(hostEl.style, { left: x + 'px', top: y + 'px', right: 'auto', bottom: 'auto' });
  }

  function bindUI() {
    let drag = null;
    $.drag.addEventListener('pointerdown', (e) => {
      if (e.target.closest('button')) return;
      const r = hostEl.getBoundingClientRect();
      drag = { dx: e.clientX - r.left, dy: e.clientY - r.top };
      $.drag.setPointerCapture(e.pointerId);
    });
    $.drag.addEventListener('pointermove', (e) => {
      if (drag) place(e.clientX - drag.dx, e.clientY - drag.dy);
    });
    $.drag.addEventListener('pointerup', () => {
      if (!drag) return;
      drag = null;
      const r = hostEl.getBoundingClientRect();
      pos = { x: r.left, y: r.top };
      save({ [K.pos]: pos });
    });

    root.addEventListener('click', (e) => {
      const chip = e.target.closest('.chip');
      if (chip) {
        manualPlate = chip.dataset.plate;
        lastShown = undefined;
        render();
        return;
      }
      const b = e.target.closest('[data-act]');
      if (!b) return;
      const act = b.dataset.act;
      if (act === 'done' || act === 'check') announce(act);
      else if (act === 'stop') {
        chrome.runtime.sendMessage({ type: 'stop' }).catch(() => {});
        if (settings.output === 'tablet') remote('stop');
      } else if (act === 'call' || act === 'sms' || act === 'photo') {
        const plate = currentPlate();
        const co = act === 'photo' ? cachedOrder(plate) : null;
        if (!plate) return setLog('차번호가 없습니다.', true);
        if (!String(settings.tabletHost || '').trim()) {
          $.cfg.hidden = false;
          return setLog(TABLET_ERR.nohost, true);
        }
        setLog(act === 'call' ? '휴대폰으로 전화 연결 보내는 중…' : act === 'photo' ? '휴대폰으로 정비 사진 문자 요청 중…' : '휴대폰으로 완료 문자 요청 중…');
        const who = curPhone ? prettyPhone(curPhone) : `${pretty(plate)} (연락처)`;
        if (act === 'photo' && co && co.photos && !co.photos.length) return setLog(`${pretty(plate)} 에 보낼 정비 사진이 없습니다. (차번호·계기판 사진은 보내지 않음)`, true);
        const extra = act === 'photo' && co
          ? { phone: co.mobile || curPhone || '', photos: JSON.stringify(co.photos || []) }
          : { phone: curPhone || '' };
        remote(act, { plate, ...extra, info: snippet(plate) }).then((r) => {
          if (r && r.ok) setLog(act === 'call' ? `${who} 휴대폰에서 전화를 겁니다.`
            : act === 'photo' ? `${nowTime()}  ${pretty(plate)} 정비 사진 문자를 휴대폰에서 보냅니다. (차번호·계기판 사진 제외)`
            : `${nowTime()}  ${who} 완료 문자 보냄`);
          else if (r && r.reason === 'nophone') setLog('태블릿에 연결된 휴대폰이 없습니다. 휴대폰 앱을 켜 두세요.', true);
          else setLog(TABLET_ERR[r && r.reason] || TABLET_ERR.error, true);
        });
      } else if (act === 'missed') {
        // 차번호와 상관없이 개수만 셈 → 태블릿 → 휴대폰 도우미에 저장 (오늘 개수는 휴대폰이 알려 줌)
        if (!String(settings.tabletHost || '').trim()) {
          $.cfg.hidden = false;
          return setLog(TABLET_ERR.nohost, true);
        }
        setLog('못 받은 손님 기록 보내는 중…');
        remote('missed').then((r) => {
          if (r && r.ok) setLog(`${nowTime()}  못 받은 손님 기록을 휴대폰으로 보냈습니다.`);
          else if (r && r.reason === 'nophone') setLog('태블릿에 연결된 휴대폰이 없습니다. 휴대폰 앱을 켜 두세요.', true);
          else setLog(TABLET_ERR[r && r.reason] || TABLET_ERR.error, true);
        });
      } else if (act === 'ping') {
        setLog('태블릿 연결 확인 중…');
        remote('ping').then((r) => {
          if (r && r.ok && r.codeOk) setLog(`태블릿과 연결됐습니다. (앱 버전 ${r.version})`);
          else if (r && r.ok) setLog(TABLET_ERR.code, true);
          else setLog(TABLET_ERR[r && r.reason] || TABLET_ERR.error, true);
        });
      }
      else if (act === 'min') {
        $.w.classList.toggle('min');
        render();
      } else if (act === 'cfg') {
        $.w.classList.remove('min');
        $.cfg.hidden = !$.cfg.hidden;
      } else if (act === 'close') setEnabled(false);
      else if (act === 'auto') {
        manualPlate = null;
        render();
      } else if (act === 'apply') {
        const v = norm($.manual.value);
        if (!PLATE_FULL.test(v)) return setLog('차번호 형식이 아닙니다. 예: 12가3456', true);
        manualPlate = v;
        $.manual.value = '';
        render();
        setLog(`${pretty(v)}(으)로 바꿨습니다.`);
      } else if (act === 'pick') startPick();
      else if (act === 'unpick') {
        selector = null;
        chrome.storage.local.remove(K.selector).catch(() => {});
        autoSig = '';
        refresh();
        setLog('인식 영역 지정을 해제했습니다.');
      } else if (act === 'test') announce('done', currentPlate() || '12가3456');
    });

    $.manual.addEventListener('keydown', (e) => {
      if (e.key === 'Enter') root.querySelector('[data-act="apply"]').click();
      e.stopPropagation();
    });

    let saveT = null;
    const onSetting = (e) => {
      const el = e.target;
      const k = el.dataset.k || el.dataset.tpl;
      if (!k) return;
      settings[k] = el.type === 'checkbox' ? el.checked : el.value;
      if (k === 'rate') $.ratev.textContent = Number(el.value).toFixed(2);
      if (k === 'output') showOutput();
      clearTimeout(saveT);
      saveT = setTimeout(() => save({ [K.settings]: settings }), 400);
    };
    $.cfg.addEventListener('input', onSetting);
    $.cfg.addEventListener('change', onSetting);
    // 설정 입력 중 키 입력이 입고 프로그램 단축키로 새지 않게
    $.cfg.addEventListener('keydown', (e) => e.stopPropagation());
  }

  function fillSettings() {
    for (const el of root.querySelectorAll('[data-tpl]')) el.value = settings[el.dataset.tpl];
    for (const el of root.querySelectorAll('[data-k]')) {
      const v = settings[el.dataset.k];
      if (el.type === 'checkbox') el.checked = !!v;
      else el.value = String(v);
    }
    $.ratev.textContent = Number(settings.rate).toFixed(2);
    showOutput();
  }

  async function loadVoices() {
    try {
      const names = await chrome.runtime.sendMessage({ type: 'voices' });
      const sel = root.querySelector('[data-k="voiceName"]');
      for (const n of names || []) {
        const o = document.createElement('option');
        o.value = n;
        o.textContent = /natural|online|google/i.test(n) ? `${n} (자연스러움)` : n;
        sel.appendChild(o);
      }
      sel.value = settings.voiceName || '';
      if (!names || !names.length) setLog('이 기기에 한국어 음성이 없습니다. 윈도우 설정에서 한국어 음성을 추가하세요.', true);
      else if (!names.some((n) => /natural|online/i.test(n)))
        $.voicehint.hidden = false;
    } catch {}
  }

  function setEnabled(on) {
    enabled = on;
    save({ [K.enabled]: on });
    on ? mount() : unmount();
  }

  chrome.runtime.onMessage.addListener((msg) => {
    if (msg.type === 'toggle') setEnabled(!enabled);
    else if (msg.type === 'announce') {
      if (!enabled) setEnabled(true);
      refresh();
      announce(msg.kind);
    }
  });

  window.addEventListener('resize', () => {
    if (hostEl && pos) place(pos.x, pos.y);
  });

  chrome.storage.local.get([K.enabled, K.selector, K.pos, K.settings]).then((v) => {
    settings = { ...DEFAULTS, ...(v[K.settings] || {}) };
    const saved = v[K.settings];
    settings.v = saved ? saved.v || 1 : 3; // 예전 버전에서 저장된 설정은 아래에서 새 기본값으로 옮김
    if (!settings.v || settings.v < 2) {
      // 이전 버전의 기계음 설정은 초기화하고 자연스러운 음성을 자동 선택
      settings.voiceName = '';
      settings.rate = 1.0;
      settings.v = 2;
      save({ [K.settings]: settings });
    }
    if (settings.v < 4) {
      // 1.3: 방송은 항상 태블릿(블루투스 스피커)을 거쳐 나감
      settings.output = 'tablet';
      settings.v = 4;
      save({ [K.settings]: settings });
    }
    if (settings.v < 3) {
      // 1.2: 방송은 기본으로 태블릿(블루투스 스피커)으로
      settings.output = 'tablet';
      settings.v = 3;
      save({ [K.settings]: settings });
    }
    selector = v[K.selector] || null;
    pos = v[K.pos] || null;
    if (IS_REFRESH) return; // 목록 새로 받기용 탭: 창 없이 목록만 넘김
    if (/carhos\.com$/.test(location.hostname)) pcLoop();
    if (v[K.enabled]) {
      enabled = true;
      mount();
    }
  });
})();
