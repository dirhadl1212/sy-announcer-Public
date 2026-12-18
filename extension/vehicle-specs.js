// 차량 제원 데이터·계산 (PC 확장 + 추후 안드로이드 공용 개념)
// 카호스가 유료로 잠가 둔 제원칸을, 화면에 이미 보이는 차종·차대번호만으로 공개 사실 수치를 채워 덮어씀.
// 엔진오일 용량·규격 출처: 제조사 공개 제원 / 현대 차종별 엔진오일 권장사양 표(다나와 DPG 4798384 등).
// 남의 유료 DB(Olyslager 등)는 복제하지 않음. 여기 값은 모두 공개된 '사실 수치'.
// 작업 우선순위: 현대·기아 → 독3사 → 미국 → 일본. (국내차부터 채움)
(function (root) {
  'use strict';

  // ── 차대번호 10번째 자리 = 연식 코드 (2010~2026) ──
  var VIN_YEAR = { A:2010,B:2011,C:2012,D:2013,E:2014,F:2015,G:2016,H:2017,J:2018,K:2019,L:2020,M:2021,N:2022,P:2023,R:2024,S:2025,T:2026 };
  // \b는 한글 옆에서 엔진마다 다르게 동작 → 명시적 영숫자 경계 사용
  var VIN_RE = /(?:^|[^A-Z0-9])(K[A-HJ-NPR-Z0-9]{16})(?![A-Z0-9])/;

  var FUELS = [
    ['가솔린', ['가솔린']],
    ['디젤', ['디젤']],
    ['LPG', ['lpg', 'lpi', '엘피지']],
    ['하이브리드', ['하이브리드', 'hybrid', 'hev']],
    ['전기', ['전기차', '전기', 'electric']]
  ];

  function parse(text) {
    var raw = String(text || '');
    var flat = raw.toLowerCase().replace(/\s+/g, '');
    var vinM = raw.replace(/\s+/g, '').match(VIN_RE);
    var vin = vinM ? vinM[1] : null;
    var fuel = null;
    for (var i = 0; i < FUELS.length; i++) { if (FUELS[i][1].some(function (k) { return flat.indexOf(k.replace(/\s+/g,'')) >= 0; })) { fuel = FUELS[i][0]; break; } }
    var dispM = raw.match(/(?:^|[^\d])([1-6]\.[0-9])(?!\d)/);
    var disp = dispM ? dispM[1] : null;
    var drive = flat.indexOf('awd') >= 0 ? 'AWD(상시 4륜)'
      : (flat.indexOf('e-4wd') >= 0 || flat.indexOf('e4wd') >= 0) ? 'e-4WD'
      : (flat.indexOf('4wd') >= 0 || flat.indexOf('4매틱') >= 0) ? '4WD'
      : (flat.indexOf('2wd') >= 0 || flat.indexOf('fwd') >= 0) ? '전륜(2WD)'
      : (flat.indexOf('rwd') >= 0 || flat.indexOf('후륜') >= 0) ? '후륜(RWD)' : null;
    var year = (vin && vin.length >= 10 && VIN_YEAR[vin[9]]) ? (VIN_YEAR[vin[9]] + '년식') : null;
    return { flat: flat, vin: vin, fuel: fuel, disp: disp, drive: drive, year: year };
  }

  // ── 확인된 차종 제원표 ──
  // m: 모든 키워드가 화면에 있어야 매칭(소문자·공백무시). d: 배기량, f: 연료(있으면 일치).
  // oil: 엔진오일(용량·규격), eng: 엔진, mis: 미션, misOil: 미션오일, drv: 구동(기본값).
  // ※ 엔진/미션/미션오일은 확인된 것만. 확인 안 된 값은 비움(틀린 값이 더 위험).
  var DATA = [
    // 그랜저
    { m:['그랜저','hg'], d:'3.0', f:'가솔린', oil:'5.2L · 5W-30', eng:'람다II 3.0 GDI (G6DG) · 2,999cc · 약 265마력', mis:'6단 자동', misOil:'ATF SP-IV', drv:'전륜(2WD)' },
    { m:['그랜저','hg'], d:'3.3', f:'가솔린', oil:'5.2L · 5W-30', eng:'람다II 3.3 GDI', mis:'6단 자동', misOil:'ATF SP-IV' },
    { m:['그랜저','hg'], d:'2.4', f:'가솔린', oil:'4.6L · 5W-30', eng:'세타II 2.4 GDI', mis:'6단 자동', misOil:'ATF SP-IV' },
    { m:['그랜저','ig'], d:'2.4', f:'가솔린', oil:'4.8L · 5W-30 (API SM/GF-4↑)', eng:'세타II 2.4 GDI', mis:'자동', misOil:'ATF SP-IV' },
    { m:['그랜저','ig'], d:'3.0', f:'가솔린', oil:'6.5L · 5W-30', eng:'람다II 3.0 GDI', mis:'자동', misOil:'ATF SP-IV' },
    { m:['그랜저','ig'], d:'3.3', f:'가솔린', oil:'6.5L · 5W-30', eng:'람다II 3.3 GDI', mis:'자동', misOil:'ATF SP-IV' },
    { m:['그랜저','ig'], f:'lpg', oil:'5.7L · (3.0 LPI)' },
    // 쏘나타
    { m:['쏘나타','dn8'], f:'하이브리드', oil:'4.3L · 0W-16 (ACEA C5)' },
    { m:['쏘나타','dn8'], oil:'4.1L · 0W-20 (ACEA C5)', misOil:'ATF SP-IV' },
    { m:['소나타','dn8'], oil:'4.1L · 0W-20 (ACEA C5)' },
    { m:['쏘나타','lf'], d:'2.0', f:'가솔린', oil:'4.3L · 5W-30 (API SM/GF-4↑)', misOil:'ATF SP-IV' },
    { m:['쏘나타','lf'], f:'lpg', oil:'4.0L · (API SM/GF-4↑)' },
    { m:['소나타','lf'], d:'2.0', f:'가솔린', oil:'4.3L · 5W-30 (API SM/GF-4↑)' },
    { m:['쏘나타','yf'], d:'2.0', f:'가솔린', oil:'4.3L · 5W-30 (API SM/GF-4↑)' },
    { m:['소나타','yf'], d:'2.0', f:'가솔린', oil:'4.3L · 5W-30 (API SM/GF-4↑)' },
    // 아반떼
    { m:['아반떼','ad'], d:'1.6', f:'가솔린', oil:'3.6L · 5W-20/5W-30 (API SM/GF-4↑)', misOil:'ATF SP-IV' },
    { m:['아반떼','ad'], d:'2.0', f:'가솔린', oil:'4.0L · 5W-20/5W-30 (API SM/GF-4↑)', misOil:'ATF SP-IV' },
    { m:['아반떼','ad'], f:'lpg', oil:'3.6L' },
    { m:['아반떼','ad'], f:'디젤', oil:'5.3L · 5W-30 (ACEA C3/C2)' },
    { m:['아반떼','md'], d:'1.6', f:'가솔린', oil:'3.6L · 5W-20/5W-30 (API SM/GF-4↑)' },
    { m:['아반떼','md'], d:'2.0', f:'가솔린', oil:'4.0L · 5W-20/5W-30 (API SM/GF-4↑)' },
    { m:['아반떼','cn7'], d:'1.6', f:'가솔린', oil:'4.0L · 5W-30 (스마트스트림)', misOil:'ATF SP-IV' },
    // 투싼 / 싼타페 / 코나 / 팰리세이드
    { m:['투싼','tl'], d:'1.6', f:'가솔린', oil:'4.5L · 5W-30 (ACEA A5)' },
    { m:['투싼','tl'], d:'1.7', f:'디젤', oil:'5.3L · 5W-30 (ACEA C3/C2)' },
    { m:['투싼','tl'], d:'2.0', f:'디젤', oil:'7.6L · 5W-30 (ACEA C3/C2)' },
    { m:['싼타페','tm'], f:'가솔린', oil:'4.8L · 5W-30 (ACEA A5/B5)' },
    { m:['싼타페','tm'], d:'2.0', f:'디젤', oil:'6.3L · 5W-30 (ACEA C2/C3)' },
    { m:['싼타페','tm'], d:'2.2', f:'디젤', oil:'6.5L · 5W-30 (ACEA C2/C3)' },
    { m:['싼타페','dm'], f:'디젤', oil:'6.3L · 5W-30 (ACEA C3/C2)' },
    { m:['코나','os'], d:'1.6', f:'가솔린', oil:'4.5L · 5W-30 (ACEA A5/B5)' },
    { m:['코나','os'], f:'디젤', oil:'5.3L · 5W-30 (ACEA C3/C2)' },
    { m:['팰리세이드'], f:'디젤', oil:'6.5L · 5W-30 (ACEA C2/C3)' },
    { m:['팰리세이드'], f:'가솔린', oil:'6.5L · (API SM/GF-4↑)' },
    { m:['펠리세이드'], f:'디젤', oil:'6.5L · 5W-30 (ACEA C2/C3)' },
    { m:['맥스크루즈'], f:'디젤', oil:'6.3L · 5W-30 (ACEA C3/C2)' },
    { m:['베라크루즈'], f:'가솔린', oil:'5.2L · (API SM/GF-4↑)' },
    { m:['베라크루즈'], f:'디젤', oil:'7.2L · 5W-30 (ACEA C3)' },
    // 소형 / 기타 현대
    { m:['i30'], d:'1.6', f:'가솔린', oil:'3.6L · (API SM/GF-4↑)' },
    { m:['i30'], d:'2.0', f:'가솔린', oil:'4.0L · (API SM/GF-4↑)' },
    { m:['엑센트'], d:'1.4', f:'가솔린', oil:'3.5L · (API SM/GF-4↑)' },
    { m:['엑센트'], d:'1.6', f:'가솔린', oil:'3.6L · (API SM/GF-4↑)' },
    { m:['엑센트'], f:'디젤', oil:'5.3L · 5W-30 (ACEA C2/C3)' },
    { m:['아이오닉'], f:'하이브리드', oil:'3.8L · (API SN/ACEA C2)' },
    { m:['베뉴'], oil:'3.8L · (API SN PLUS)' },
    { m:['스타렉스'], f:'lpg', oil:'5.1L · (API SM/GF-4↑)' },
    { m:['스타렉스'], f:'디젤', oil:'7.4L · 5W-30 (ACEA C2)' },
    { m:['포터'], f:'디젤', oil:'7.4L · 5W-30 (ACEA C3)' },
    // 제네시스
    { m:['g80'], oil:'6.9L · 5W-30 (ACEA A5↑)', eng:'람다 3.3/3.8' },
    { m:['g70'], d:'2.0', oil:'5.7L · 0W-30 (ACEA C2↑)' },
    { m:['g70'], d:'3.3', oil:'6.9L · 5W-30 (ACEA A5↑)' },
    { m:['eq900'], oil:'6.9L · 5W-30 (람다 3.3T/3.8)' },
    { m:['g90'], oil:'6.9L · 5W-30 (3.3T/3.8)' },
    // 벨로스터
    { m:['벨로스터'], f:'가솔린', oil:'3.6~4.5L · (GDI 3.6L / T-GDI 4.5L)' },

    // ── 기아 (출처: 다나와 DPG 4814352) ──
    { m:['모닝'], f:'가솔린', oil:'2.9L · 0W-20 (1.0 MPI) / 3.6L · 0W-30 (터보)', misOil:'ATF SP-IV' },
    { m:['모닝'], f:'lpg', oil:'2.9L · 0W-20' },
    { m:['레이'], f:'가솔린', oil:'2.9L · 0W-20 (MPI) / 3.2L (터보)' },
    { m:['k9'], oil:'5.7L · 5W-30 (람다 3.3/3.8) / 7.2L (타우 5.0)' },
    { m:['k7'], d:'2.4', f:'가솔린', oil:'4.8L · 5W-30 (API SM/GF-4↑)', misOil:'ATF SP-IV' },
    { m:['k7'], d:'2.5', f:'가솔린', oil:'5.2L · 0W-20 (프리미어 스마트스트림)' },
    { m:['k7'], d:'3.0', f:'가솔린', oil:'6.5L · 5W-20 (람다II)' },
    { m:['k7'], d:'3.3', f:'가솔린', oil:'6.5L · 5W-20 (람다II)' },
    { m:['k7'], f:'lpg', oil:'5.7L · (3.0 LPI)' },
    { m:['k7'], f:'디젤', oil:'6.3~6.5L · 5W-30 (R2.2, ACEA C3/C2)' },
    { m:['k5'], d:'2.0', f:'가솔린', oil:'4.3L · 5W-20 (CVVL) / 4.8L · 5W-30 (2.0T)', misOil:'ATF SP-IV' },
    { m:['k5'], d:'1.6', f:'가솔린', oil:'4.5L · 5W-30 (1.6 T-GDI)', misOil:'ATF SP-IV' },
    { m:['k5'], d:'2.4', f:'가솔린', oil:'4.5L · (2.4 MPI)' },
    { m:['k5'], f:'lpg', oil:'4.0L · 5W-20' },
    { m:['k5'], f:'디젤', oil:'5.3L · 5W-30 (1.7, ACEA C3/C2)' },
    { m:['k3'], d:'1.6', f:'가솔린', oil:'3.6~3.8L · (GDI 3.6L / 올뉴 1.6 3.8L)' },
    { m:['k3'], f:'디젤', oil:'5.3L · 5W-30 (ACEA C3/C2)' },
    { m:['스팅어'], d:'2.0', oil:'5.7L · 0W-30 (ACEA C2↑)' },
    { m:['스팅어'], d:'3.3', oil:'6.9L · 5W-30 (ACEA A5↑)' },
    { m:['스팅어'], f:'디젤', oil:'6.3~6.8L · 5W-30 (R2.2, ACEA C3/C2)' },
    { m:['카니발'], f:'디젤', oil:'6.3L · 5W-30 (R2.2, ACEA C3/C2)', misOil:'ATF SP-IV' },
    { m:['카니발'], f:'가솔린', oil:'5.7L · (람다 3.3, API SM/GF-4↑)' },
    { m:['쏘렌토'], f:'디젤', oil:'6.3~6.5L · 5W-30 (R2.0/2.2, ACEA C3/C2)' },
    { m:['쏘렌토'], f:'가솔린', oil:'4.8L · 5W-30 (2.0 T-GDI)' },
    { m:['스포티지'], d:'1.7', f:'디젤', oil:'5.3L · 5W-30 (ACEA C2/C3)' },
    { m:['스포티지'], d:'2.0', f:'디젤', oil:'7.6L · 5W-30 (ACEA C2/C3)' },
    { m:['스포티지'], d:'2.0', f:'가솔린', oil:'4.0L · 5W-30 (Nu)' },
    { m:['스포티지'], d:'1.6', f:'가솔린', oil:'4.5L · 5W-30 (1.6 T-GDI)' },
    { m:['셀토스'], f:'가솔린', oil:'4.5L · 5W-30 (1.6 T-GDI, ACEA A5/B5)' },
    { m:['셀토스'], f:'디젤', oil:'4.4L · (D1.6, ACEA C2/C3/C5)' },
    { m:['쏘울'], f:'가솔린', oil:'3.6L (1.6) / 4.5L (1.6T) · 5W-30' },
    { m:['쏘울'], f:'디젤', oil:'5.3L · 5W-30 (ACEA C3/C2)' },
    { m:['니로'], oil:'3.8L · 0W-20 (카파 1.6, API SN/ACEA C2)' },
    { m:['스토닉'], f:'가솔린', oil:'3.5~3.6L · (1.0T/1.4, API SN/ACEA C2)' },
    { m:['스토닉'], f:'디젤', oil:'5.3L · 5W-30 (ACEA C3/C2)' },
    { m:['모하비'], f:'디젤', oil:'7.4L · (ACEA C2/C3)' },
    { m:['봉고'], f:'디젤', oil:'7.4L · 5W-30 (ACEA C2/C3)' },
    { m:['봉고'], f:'lpg', oil:'5.1L · 5W-20' },
    { m:['오피러스'], d:'2.7', oil:'4.5L · 5W-20/5W-30' },
    { m:['오피러스'], oil:'5.2L · 5W-20/5W-30 (3.3/3.8)' },
    { m:['프라이드'], f:'가솔린', oil:'3.3L · (API SM/GF-4↑)' },
    { m:['프라이드'], f:'디젤', oil:'5.3L · (ACEA C2/C3)' },
    { m:['포르테'], f:'가솔린', oil:'3.3L (1.6) / 4.1L (2.0) · 5W-20/5W-30' },

    // ── 독3사 (BMW·벤츠·아우디/폭스바겐) ──
    // 공개 사실: 제조사 오일 승인규격(가장 중요). 용량은 엔진군 기준 '약'으로 표기(세부 엔진·연식에 따라 ±).
    // BMW: 가솔린 LL-01(신형 0W-20 LL-14 FE+/0W-30 LL-17 FE+) · 디젤(DPF) LL-04. 벤츠: 가솔린 MB 229.5(DPF 229.51/52) · 디젤 229.51/52.
    // 아우디/폭스바겐: 가솔린 TFSI VW 504 00(구형 502 00) · 디젤 TDI VW 507 00(구형 505 01, 신형 0W-20 509 00).
    // BMW 세부(배기량 표기 있을 때)
    { m:['bmw'], d:'2.0', f:'디젤', oil:'약 5.2L · 5W-30 · BMW LL-04 (DPF)', drv:'후륜(RWD)' },
    { m:['bmw'], d:'3.0', f:'디젤', oil:'약 6.5L · 5W-30 · BMW LL-04 (DPF)', drv:'후륜(RWD)' },
    { m:['bmw'], d:'2.0', f:'가솔린', oil:'약 5.0~5.25L · 5W-30 · BMW LL-01 (신형 LL-14/17 FE+)', drv:'후륜(RWD)' },
    { m:['bmw'], d:'3.0', f:'가솔린', oil:'약 6.5L · 5W-30 · BMW LL-01 (신형 LL-14/17 FE+)', drv:'후륜(RWD)' },
    // BMW 브랜드 폴백
    { m:['bmw'], f:'디젤', oil:'5W-30 · BMW LL-04 (DPF 저SAPS) · 약 5.0~6.5L' },
    { m:['bmw'], f:'가솔린', oil:'5W-30 · BMW LL-01 (신형 0W-20 LL-14 FE+ / 0W-30 LL-17 FE+) · 약 4.25~6.5L' },
    // 벤츠 (벤츠/메르세데스/benz/mercedes)
    { m:['벤츠'], d:'2.2', f:'디젤', oil:'약 6.5L · 5W-30 · MB 229.51/229.52 (OM651)' },
    { m:['벤츠'], f:'디젤', oil:'5W-30 · MB 229.51/229.52 (저SAPS, DPF) · 약 6.0~8.0L' },
    { m:['벤츠'], f:'가솔린', oil:'5W-40/5W-30 · MB 229.5 (DPF엔진 229.51/229.52) · 약 5.5~8.5L' },
    { m:['메르세데스'], f:'디젤', oil:'5W-30 · MB 229.51/229.52 (저SAPS, DPF)' },
    { m:['메르세데스'], f:'가솔린', oil:'5W-40/5W-30 · MB 229.5 (DPF엔진 229.51/229.52)' },
    { m:['benz'], f:'디젤', oil:'5W-30 · MB 229.51/229.52 (저SAPS, DPF)' },
    { m:['benz'], f:'가솔린', oil:'5W-40/5W-30 · MB 229.5 (DPF엔진 229.51/229.52)' },
    { m:['mercedes'], f:'디젤', oil:'5W-30 · MB 229.51/229.52 (저SAPS, DPF)' },
    { m:['mercedes'], f:'가솔린', oil:'5W-40/5W-30 · MB 229.5 (DPF엔진 229.51/229.52)' },
    // 아우디
    { m:['아우디'], d:'2.0', f:'디젤', oil:'약 5.0L · 5W-30 · VW 507 00 (구형 505 01, 신형 0W-20 509 00)' },
    { m:['아우디'], d:'2.0', f:'가솔린', oil:'약 5.2L · 5W-30 · VW 504 00 (구형 502 00)' },
    { m:['아우디'], f:'디젤', oil:'5W-30 · VW 507 00 (구형 505 01 / 신형 0W-20 509 00) · 약 4.3~8.5L' },
    { m:['아우디'], f:'가솔린', oil:'5W-30 · VW 504 00 (구형 502 00) · 약 4.6~8.0L' },
    { m:['audi'], f:'디젤', oil:'5W-30 · VW 507 00 (구형 505 01 / 신형 509 00)' },
    { m:['audi'], f:'가솔린', oil:'5W-30 · VW 504 00 (구형 502 00)' },
    // 폭스바겐 (아우디와 동일 VW 규격)
    { m:['폭스바겐'], f:'디젤', oil:'5W-30 · VW 507 00 (구형 505 01 / 신형 0W-20 509 00)' },
    { m:['폭스바겐'], f:'가솔린', oil:'5W-30 · VW 504 00 (구형 502 00)' },
    { m:['골프'], f:'디젤', oil:'5W-30 · VW 507 00 (구형 505 01)' },
    { m:['골프'], f:'가솔린', oil:'5W-30 · VW 504 00 (구형 502 00)' },

    // ── 미국차 (쉐보레/GM·지프/크라이슬러/닷지/램·포드) ──
    // 공개 사실. GM(쉐보레): 가솔린 dexos1(최신 Gen3) · 디젤 dexos2. 스텔란티스(지프/크라이슬러/닷지/램): MS-6395 규격, 펜타스타 3.6 V6.
    // 포드: Ford WSS-M2C 규격(5W-20/5W-30). 용량은 엔진군 기준 '약'.
    // 쉐보레 세부
    { m:['말리부'], d:'1.5', oil:'약 4.0L · 0W-20 · dexos1 Gen3 (1.5T)' },
    { m:['말리부'], d:'2.0', oil:'약 4.7L · dexos1 (2.0T)' },
    { m:['말리부'], oil:'0W-20 · dexos1 Gen3 (1.3T/1.5T) · 약 4.0L' },
    { m:['이쿼녹스'], f:'디젤', oil:'5W-30 · GM dexos2 (1.6 디젤)' },
    { m:['이쿼녹스'], oil:'약 4.0~5.0L · 0W-20 · dexos1 Gen3 (1.5T)' },
    { m:['트레일블레이저'], oil:'0W-20 · dexos1 Gen3 (1.2T/1.35T) · 약 4.0L' },
    { m:['트랙스'], f:'디젤', oil:'5W-30 · GM dexos2' },
    { m:['트랙스'], oil:'0W-20 · dexos1 Gen3 (1.2T/1.4T) · 약 4.0L' },
    { m:['트래버스'], oil:'약 5.7L · 5W-30 · dexos1 Gen3 (3.6 V6)' },
    { m:['콜로라도'], oil:'약 5.7L · 5W-30 · dexos1 (3.6 V6)' },
    { m:['크루즈'], f:'디젤', oil:'5W-30 · GM dexos2 (1.6/2.0 디젤)' },
    { m:['크루즈'], oil:'약 4.0L · 0W-20/5W-30 · dexos1 (1.4T)' },
    { m:['스파크'], oil:'약 3.5L · 0W-20 · dexos1 (1.0)' },
    { m:['캡티바'], f:'디젤', oil:'약 5.5L · 5W-30 · GM dexos2/ACEA (2.0 VCDi)' },
    { m:['윈스톰'], f:'디젤', oil:'약 6.3L · 5W-30 · ACEA (2.0 VCDi)' },
    { m:['임팔라'], oil:'약 5.7L · 5W-30 · dexos1 (3.6 V6)' },
    // 쉐보레/GM 브랜드 폴백
    { m:['쉐보레'], f:'디젤', oil:'5W-30 · GM dexos2' },
    { m:['쉐보레'], f:'가솔린', oil:'0W-20 (V6는 5W-30) · GM dexos1 Gen3' },
    { m:['chevrolet'], f:'가솔린', oil:'0W-20 (V6는 5W-30) · GM dexos1 Gen3' },
    // 지프/크라이슬러/닷지/램 (스텔란티스, 펜타스타 3.6 V6)
    { m:['랭글러'], oil:'약 5.7L (6qt) · 0W-20 (~2017 5W-20) · MS-6395 (펜타스타 3.6)' },
    { m:['지프'], d:'3.6', oil:'약 5.7L (6qt) · 0W-20 · MS-6395 (펜타스타 3.6 V6)' },
    { m:['지프'], f:'디젤', oil:'5W-30 (저SAPS, ACEA C) · MS-10902' },
    { m:['지프'], oil:'0W-20 (구형 5W-20) · MS-6395' },
    { m:['그랜드체로키'], oil:'약 5.7L (6qt) · 0W-20 (~2015 5W-20) · MS-6395 (3.6 V6)' },
    { m:['체로키'], oil:'0W-20 · MS-6395 (2.4 / 3.2 V6)' },
    { m:['레니게이드'], oil:'0W-20 · MS-6395 (1.4T/2.0)' },
    { m:['크라이슬러'], oil:'약 5.7L · 0W-20 (구형 5W-20) · MS-6395 (펜타스타 3.6)' },
    { m:['닷지'], oil:'약 5.7L · 0W-20 (구형 5W-20) · MS-6395' },
    { m:['dodge'], oil:'약 5.7L · 0W-20 (구형 5W-20) · MS-6395' },
    // 포드/링컨
    { m:['익스플로러'], oil:'약 5.7L · 5W-30 · Ford WSS-M2C946 (2.3T/3.0T)' },
    { m:['머스탱'], oil:'약 5.7~10L · 5W-20/5W-50 · Ford WSS (2.3T/5.0 GT)' },
    { m:['포드'], f:'가솔린', oil:'5W-20/5W-30 · Ford WSS-M2C 규격' },
    { m:['ford'], f:'가솔린', oil:'5W-20/5W-30 · Ford WSS-M2C 규격' },
    { m:['캐딜락'], f:'가솔린', oil:'0W-20 (V6는 5W-30) · GM dexos1 Gen3' },
    { m:['링컨'], f:'가솔린', oil:'5W-20/5W-30 · Ford WSS-M2C 규격' },

    // ── 일본차 (토요타/렉서스·혼다·닛산/인피니티·마쯔다·스바루) ──
    // 공개 사실. 현대 일본차 가솔린은 대부분 0W-20 (API SN/SP, ILSAC GF-5/GF-6), 최신 하이브리드 0W-16(일부 신형 0W-8).
    // 구형(~2010)은 5W-20/5W-30. 용량은 엔진군 기준 '약'.
    // 토요타/렉서스
    { m:['캠리'], oil:'약 4.5L · 0W-16/0W-20 (A25A 2.5 / HV)' },
    { m:['라브4'], oil:'약 4.5L · 0W-16/0W-20 (2.5 / HV)' },
    { m:['프리우스'], oil:'약 4.2L · 0W-16/0W-20 (1.8 HV)' },
    { m:['아발론'], oil:'약 5.7L · 0W-20 (3.5 V6) / 4.5L (2.5 HV)' },
    { m:['시에나'], oil:'약 4.5L · 0W-16/0W-20 (2.5 HV)' },
    { m:['토요타'], f:'가솔린', oil:'0W-20 (신형 하이브리드 0W-16) · API SP/ILSAC GF-6' },
    { m:['도요타'], f:'가솔린', oil:'0W-20 (신형 하이브리드 0W-16) · API SP/ILSAC GF-6' },
    { m:['toyota'], f:'가솔린', oil:'0W-20 (신형 하이브리드 0W-16) · API SP/ILSAC GF-6' },
    { m:['렉서스'], d:'3.5', oil:'약 5.9L · 0W-20 (2GR/V35A 3.5 V6)' },
    { m:['렉서스'], oil:'0W-20 (하이브리드 0W-16) · API SP/ILSAC GF-6 · 약 4.2~5.9L' },
    { m:['lexus'], oil:'0W-20 (하이브리드 0W-16) · API SP/ILSAC GF-6' },
    // 혼다/아큐라
    { m:['어코드'], oil:'약 3.7L · 0W-20 (1.5T) / 4.0L (2.0 HV) · API SP' },
    { m:['cr-v'], oil:'약 3.7L · 0W-20 (1.5T) · API SP' },
    { m:['crv'], oil:'약 3.7L · 0W-20 (1.5T) · API SP' },
    { m:['파일럿'], oil:'약 4.5L · 0W-20 (3.5 V6)' },
    { m:['오딧세이'], oil:'약 4.5L · 0W-20 (3.5 V6)' },
    { m:['혼다'], f:'가솔린', oil:'0W-20 · API SN/SP (터보 포함)' },
    { m:['honda'], f:'가솔린', oil:'0W-20 · API SN/SP' },
    { m:['아큐라'], f:'가솔린', oil:'0W-20 · API SN/SP' },
    // 닛산/인피니티
    { m:['알티마'], oil:'약 4.8L · 0W-20 (2.5) · API SP' },
    { m:['로그'], oil:'약 4.7L · 0W-20 (2.5) · API SP' },
    { m:['맥스','infiniti'], oil:'0W-20 · API SP (VQ/VR 엔진)' },
    { m:['닛산'], f:'가솔린', oil:'0W-20 (구형 5W-30) · API SN/SP' },
    { m:['nissan'], f:'가솔린', oil:'0W-20 (구형 5W-30) · API SN/SP' },
    { m:['인피니티'], f:'가솔린', oil:'0W-20 (VQ/VR V6는 5W-30) · API SP' },
    // 마쯔다/스바루/미쓰비시
    { m:['cx-5'], oil:'약 4.2~4.8L · 0W-20 (스카이액티브 2.0/2.5)' },
    { m:['마쯔다'], f:'가솔린', oil:'0W-20 (스카이액티브) · API SP' },
    { m:['마즈다'], f:'가솔린', oil:'0W-20 (스카이액티브) · API SP' },
    { m:['mazda'], f:'가솔린', oil:'0W-20 (스카이액티브) · API SP' },
    { m:['스바루'], f:'가솔린', oil:'0W-20 (수평대향, 터보 5W-30) · API SP' },
    { m:['subaru'], f:'가솔린', oil:'0W-20 (터보 5W-30) · API SP' },
    { m:['미쓰비시'], f:'가솔린', oil:'0W-20 (구형 5W-30) · API SN/SP' }
  ];

  function lookup(p) {
    for (var i = 0; i < DATA.length; i++) {
      var e = DATA[i];
      var ok = e.m.every(function (k) { return p.flat.indexOf(k.toLowerCase().replace(/\s+/g, '')) >= 0; });
      if (!ok) continue;
      if (e.d && (!p.disp || p.disp !== e.d)) continue;
      if (e.f) {
        var want = e.f === 'lpg' ? 'LPG' : e.f;
        if (!p.fuel || p.fuel !== want) continue;
      }
      return e;
    }
    return null;
  }

  // 카호스 제원 라벨별 값. 값이 있는 항목만 채움.
  function fields(text) {
    var p = parse(text);
    var e = lookup(p);
    var out = {};
    if (e) {
      if (e.eng) out['엔진'] = e.eng;
      if (e.oil) out['엔진오일'] = e.oil;
      if (e.mis) out['미션'] = e.mis;
      if (e.misOil) out['미션오일'] = e.misOil;
      out['구동방식'] = e.drv || p.drive || undefined;
    } else {
      if (p.drive) out['구동방식'] = p.drive;
    }
    // undefined 제거
    Object.keys(out).forEach(function (k) { if (out[k] == null) delete out[k]; });
    return { fields: out, parsed: p, matched: !!e };
  }

  root.SYSpecs = { fields: fields, parse: parse, _data: DATA };
})(typeof window !== 'undefined' ? window : this);
