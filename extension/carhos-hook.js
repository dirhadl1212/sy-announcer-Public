// 카호스 웹 화면이 서버에서 받아 오는 '정비 목록·사진 목록'을 옆에서 같이 읽어 둠.
// (로그인 정보는 건드리지 않음 — 화면이 이미 받은 응답 내용만 봄)
// 차번호·계기판 사진은 여기서부터 빼 둠.
(() => {
  if (window.__syHook) return;
  window.__syHook = true;
  const NEVER = new Set(['PLATE_NUMBER', 'MILEAGE']);
  const RO = /\/api\/v1\/shops\/\d+\/repair-orders/;
  const idPlate = {};
  // 확장 화면 스크립트가 늦게 준비되면 놓치지 않게 받은 것을 모아 둠
  const buf = [];
  window.addEventListener('message', (e) => {
    if (e.source === window && e.data && e.data.__syWant && buf.length) window.postMessage({ __syOrders: buf.slice(-300) }, location.origin);
  });

  function photosOf(media) {
    return (media || [])
      .filter((m) => m && m.mediaUrl && !NEVER.has(m.imageType) && String(m.contentType || 'image/').startsWith('image/'))
      .map((m) => ({ url: m.mediaUrl, type: m.imageType || '' }));
  }
  function orderOf(r) {
    if (!r || !r.plateNumber) return null;
    idPlate[r.id] = r.plateNumber;
    return {
      id: r.id, plate: r.plateNumber, customer: r.customerName || '',
      mobile: String(r.customerMobileNumber || '').replace(/\D/g, ''),
      photos: Array.isArray(r.media) ? photosOf(r.media) : null,
      time: r.requestTime || r.createTime || '',
    };
  }
  function handle(url, text) {
    try {
      if (!RO.test(url)) return;
      const j = JSON.parse(text);
      const out = [];
      if (Array.isArray(j.repairOrders)) j.repairOrders.forEach((r) => { const o = orderOf(r); if (o) out.push(o); });
      else if (j.plateNumber) { const o = orderOf(j); if (o) out.push(o); }
      else if (Array.isArray(j.media)) {
        // 사진 관리 창: /repair-orders/{id}/media
        const m = url.match(/repair-orders\/(\d+)\/media/);
        const plate = m && idPlate[m[1]];
        if (plate) out.push({ id: Number(m[1]), plate, photos: photosOf(j.media), mediaOnly: true });
      }
      if (out.length) {
        buf.push(...out);
        if (buf.length > 600) buf.splice(0, buf.length - 300);
        window.postMessage({ __syOrders: out }, location.origin);
      }
    } catch (e) { /* 다른 응답은 무시 */ }
  }

  const of = window.fetch;
  window.fetch = async function (...args) {
    const res = await of.apply(this, args);
    try {
      const url = typeof args[0] === 'string' ? args[0] : (args[0] && args[0].url) || '';
      if (RO.test(url)) res.clone().text().then((t) => handle(url, t)).catch(() => {});
    } catch (e) {}
    return res;
  };
  const oo = XMLHttpRequest.prototype.open;
  const os = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function (m, url, ...rest) { this.__syUrl = String(url || ''); return oo.call(this, m, url, ...rest); };
  XMLHttpRequest.prototype.send = function (...a) {
    if (RO.test(this.__syUrl || '')) {
      this.addEventListener('load', () => {
        try { if (this.responseType === '' || this.responseType === 'text') handle(this.__syUrl, this.responseText); else if (this.responseType === 'json') handle(this.__syUrl, JSON.stringify(this.response)); } catch (e) {}
      });
    }
    return os.apply(this, a);
  };
})();
