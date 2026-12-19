// 성열카센터 대기실 안내방송 - 백그라운드
// 음성 출력은 chrome.tts로 처리 (페이지 클릭 여부와 상관없이 안정적으로 재생됨)

let runId = 0;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function koreanVoices() {
  const voices = await chrome.tts.getVoices();
  return voices.filter((v) => (v.lang || '').toLowerCase().startsWith('ko'));
}

async function pickVoice(name) {
  const ko = await koreanVoices();
  if (name && ko.some((v) => v.voiceName === name)) return name;
  // 자연스러운 순서: 엣지 Natural(SunHi/InJoon) → Google → 나머지(윈도우 기본 Heami 등)
  const pref =
    ko.find((v) => /sunhi/i.test(v.voiceName) && /natural|online/i.test(v.voiceName)) ||
    ko.find((v) => /natural|online/i.test(v.voiceName)) ||
    ko.find((v) => /google/i.test(v.voiceName)) ||
    ko.find((v) => v.remote) ||
    ko[0];
  return pref ? pref.voiceName : undefined;
}

function speakOnce(text, rate, voiceName) {
  return new Promise((resolve) => {
    const opts = {
      lang: 'ko-KR',
      rate: rate || 1.0,
      enqueue: false,
      onEvent: (e) => {
        if (['end', 'interrupted', 'cancelled', 'error'].includes(e.type)) resolve(e.type);
      },
    };
    if (voiceName) opts.voiceName = voiceName;
    chrome.tts.speak(text, opts, () => {
      if (chrome.runtime.lastError) resolve('error');
    });
  });
}

async function speak({ text, rate, repeat, voiceName }) {
  const my = ++runId;
  const voice = await pickVoice(voiceName);
  const times = Math.max(1, Math.min(3, Number(repeat) || 1));
  for (let i = 0; i < times; i++) {
    if (my !== runId) return { ok: false, reason: 'stopped' };
    const r = await speakOnce(text, Number(rate), voice);
    if (my !== runId || r === 'interrupted' || r === 'cancelled') return { ok: false, reason: 'stopped' };
    if (r === 'error') return { ok: false, reason: 'error' };
    if (i < times - 1) await sleep(900);
  }
  return { ok: true };
}

chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  if (msg.type === 'speak') {
    speak(msg).then(sendResponse);
    return true;
  }
  if (msg.type === 'stop') {
    runId++;
    chrome.tts.stop();
    sendResponse({ ok: true });
    return false;
  }
  if (msg.type === 'voices') {
    koreanVoices().then((v) => sendResponse(v.map((x) => x.voiceName)));
    return true;
  }
  return false;
});

// 이미 열려 있던 탭(설치 전)에는 스크립트를 넣어 준 뒤 메시지 전송
async function sendOrInject(tabId, msg) {
  try {
    await chrome.tabs.sendMessage(tabId, msg);
  } catch {
    try {
      await chrome.scripting.executeScript({ target: { tabId }, files: ['content.js'] });
      await chrome.tabs.sendMessage(tabId, msg);
    } catch {
      /* chrome:// 같은 페이지는 사용할 수 없음 */
    }
  }
}

chrome.action.onClicked.addListener((tab) => {
  if (tab && tab.id != null) sendOrInject(tab.id, { type: 'toggle' });
});

chrome.commands.onCommand.addListener(async (cmd) => {
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  if (!tab || tab.id == null) return;
  const kind = cmd === 'call-done' ? 'done' : 'check';
  sendOrInject(tab.id, { type: 'announce', kind });
});

// ───────── 태블릿(블루투스 스피커 연결)으로 방송 보내기 ─────────
async function remote({ action, host, code, kind, plate, phone, info, customer, orders, photos }) {
  const h = String(host || '').trim().replace(/^https?:\/\//, '').replace(/\/.*$/, '');
  if (!h) return { ok: false, reason: 'nohost' };
  const base = h.includes(':') ? `http://${h}` : `http://${h}:8765`;
  const ctrl = new AbortController();
  // 연락처 찾기는 휴대폰까지 다녀와야 해서 오래 기다림
  const t = setTimeout(() => ctrl.abort(), action === 'lookup' || action === 'save' ? 15000 : 4000);
  try {
    let res;
    if (action === 'ping') {
      res = await fetch(`${base}/ping?code=${encodeURIComponent(code || '')}`, { signal: ctrl.signal });
    } else {
      res = await fetch(`${base}/${action}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ code, kind, plate, phone, info, customer, orders, photos }),
        signal: ctrl.signal,
      });
    }
    const j = await res.json().catch(() => ({}));
    if (res.status === 403) return { ok: false, reason: 'code' };
    if (res.status === 409) return { ok: false, reason: 'nophone' };
    if (res.status === 404) return { ok: false, reason: 'old' };
    if (!res.ok) return { ok: false, reason: 'error' };
    return { ok: true, ...j };
  } catch {
    return { ok: false, reason: 'offline' };
  } finally {
    clearTimeout(t);
  }
}

chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  if (msg.type === 'remote') {
    remote(msg).then(sendResponse);
    return true;
  }
  return false;
});

// ───────── 자동 업데이트 ─────────
// PC의 업데이트 도우미(윈도우 예약 작업)가 새 버전 파일을 이 폴더에 덮어쓰면,
// 디스크의 버전과 지금 실행 중인 버전이 달라짐 → 확장을 스스로 다시 불러옴
async function checkLocalUpdate() {
  try {
    const res = await fetch(chrome.runtime.getURL('manifest.json') + '?t=' + Date.now(), { cache: 'no-store' });
    const disk = await res.json();
    if (disk.version && disk.version !== chrome.runtime.getManifest().version) {
      // 확장을 다시 불러오면 '화면 스크립트(content/vehicle-specs/carhos-spec)'는
      // 이미 열려 있던 카호스 탭에는 다시 안 들어감 → 그 탭은 옛 코드가 남아 깨져 보임.
      // 그래서 다시 불러온 뒤 카호스 탭을 자동으로 새로고침하도록 표시해 둠(사장님이 F5 안 해도 됨).
      try { await chrome.storage.local.set({ syReloadCarhos: Date.now() }); } catch {}
      chrome.runtime.reload();
    }
  } catch {
    /* 파일을 쓰는 도중이면 다음 확인 때 다시 */
  }
}

// 업데이트로 확장이 다시 불려 온 직후 1회: 열려 있는 카호스 탭을 새로고침해 새 코드가 바로 적용되게.
async function reloadCarhosTabsAfterUpdate() {
  try {
    const { syReloadCarhos } = await chrome.storage.local.get('syReloadCarhos');
    if (!syReloadCarhos) return;
    await chrome.storage.local.remove('syReloadCarhos');
    const tabs = await chrome.tabs.query({ url: ['https://carhos.com/*', 'https://*.carhos.com/*'] });
    for (const t of tabs) { if (t.id != null) chrome.tabs.reload(t.id).catch(() => {}); }
  } catch {
    /* 권한·타이밍 문제면 사장님이 직접 새로고침하면 됨 */
  }
}
reloadCarhosTabsAfterUpdate();

chrome.alarms.create('sy-update', { periodInMinutes: 1 });
chrome.alarms.onAlarm.addListener((a) => {
  if (a.name === 'sy-update') checkLocalUpdate();
});
chrome.runtime.onStartup.addListener(checkLocalUpdate);

// ───────── 태블릿이 시키는 일 받기: '카호스 목록 새로 받아 와' ─────────
// 카호스 탭의 화면 스크립트가 계속 물어보면(pcpoll) 여기서 태블릿에 대신 물어봄.
// 새로 받기는 지금 보고 있는 화면은 그대로 두고, 안 보이는 탭을 잠깐 열어서 함.
let pollerTab = null;
let pollerSeen = 0;
const refreshTabs = new Map(); // tabId → 닫을 시각

async function pcpoll(host, code) {
  const h = String(host || '').trim().replace(/^https?:\/\//, '').replace(/\/.*$/, '');
  if (!h) return [];
  const base = h.includes(':') ? `http://${h}` : `http://${h}:8765`;
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), 32000);
  try {
    const res = await fetch(`${base}/pcinbox?code=${encodeURIComponent(code || '')}`, { signal: ctrl.signal });
    if (!res.ok) return [];
    const j = await res.json().catch(() => ({}));
    return Array.isArray(j.jobs) ? j.jobs : [];
  } catch {
    return [];
  } finally {
    clearTimeout(t);
  }
}

async function refreshCarhos() {
  // 이미 새로 받는 중이면 또 열지 않음
  for (const [id, until] of refreshTabs) if (until > Date.now()) return;
  try {
    const tab = await chrome.tabs.create({ url: 'https://carhos.com/repair-order#sy-refresh', active: false });
    refreshTabs.set(tab.id, Date.now() + 40000);
    setTimeout(() => closeRefresh(tab.id), 40000); // 길어도 40초 뒤엔 닫음
  } catch {}
}

function closeRefresh(id) {
  if (!refreshTabs.has(id)) return;
  refreshTabs.delete(id);
  chrome.tabs.remove(id).catch(() => {});
}

chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (msg.type === 'pcpoll') {
    const tabId = sender.tab && sender.tab.id;
    // 카호스 탭이 여러 개면 하나만 물어봄
    if (pollerTab != null && pollerTab !== tabId && Date.now() - pollerSeen < 60000) {
      sendResponse({ skip: true });
      return false;
    }
    pollerTab = tabId;
    pollerSeen = Date.now();
    pcpoll(msg.host, msg.code).then(async (jobs) => {
      pollerSeen = Date.now();
      if (jobs.some((j) => j.action === 'refresh')) await refreshCarhos();
      sendResponse({ jobs });
    });
    return true;
  }
  if (msg.type === 'refresh-done') {
    const id = sender.tab && sender.tab.id;
    if (id != null) setTimeout(() => closeRefresh(id), 1500);
    return false;
  }
  return false;
});

chrome.tabs.onRemoved.addListener((id) => {
  refreshTabs.delete(id);
  if (id === pollerTab) pollerTab = null;
});
