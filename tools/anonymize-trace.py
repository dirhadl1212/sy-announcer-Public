#!/usr/bin/env python3
"""
카호스 입고 기록에서 고객 정보 가리기 (공개 저장소 테스트에 넣기 전에 반드시).
  python3 tools/anonymize-trace.py 원본.json.gz 결과.json [--names 홍길동,김철수]

- 전화번호(010-1234-5678 / 01012345678)는 같은 번호끼리 같은 가짜 번호로 바꿈
- 차번호(12가3456)의 숫자와, 그 뒤 4자리가 들어간 글(쏘렌토3456 등)을 같은 가짜 숫자로 바꿈
- --names 로 준 이름은 '고객1', '고객2'… 로 바꿈
화면 구조·버튼 글자는 그대로 두므로 재생 테스트에는 영향 없음.
"""
import gzip, json, random, re, sys

def load(p):
    raw = open(p, 'rb').read()
    if raw[:2] == b'\x1f\x8b':
        raw = gzip.decompress(raw)
    return json.loads(raw.decode('utf-8'))

def main():
    if len(sys.argv) < 3:
        print(__doc__); sys.exit(1)
    src, dst = sys.argv[1], sys.argv[2]
    names = []
    if '--names' in sys.argv:
        names = [n for n in sys.argv[sys.argv.index('--names') + 1].split(',') if n]
    data = load(src)
    rnd = random.Random(42)
    text = json.dumps(data, ensure_ascii=False)

    phones = {}
    def fake_phone(d):
        if d not in phones:
            phones[d] = '010' + ''.join(str(rnd.randint(0, 9)) for _ in range(8))
        return phones[d]
    for m in set(re.findall(r'01[016789]-?\d{3,4}-?\d{4}', text)):
        d = re.sub(r'\D', '', m)
        f = fake_phone(d)
        pretty = f'{f[:3]}-{f[3:7]}-{f[7:]}' if '-' in m else f
        text = text.replace(m, pretty)

    digits = {}
    for m in set(re.findall(r'(\d{2,3})([가-힣])(\d{4})', text)):
        front, han, back = m
        if back not in digits:
            digits[back] = f'{rnd.randint(1000, 9999)}'
        nf = ''.join(str(rnd.randint(1, 9)) for _ in front)
        text = text.replace(front + han + back, nf + han + digits[back])
    for back, nb in digits.items():
        text = text.replace(back, nb)   # 쏘렌토3456 같은 이름의 뒤 4자리도

    for i, n in enumerate(names, 1):
        text = text.replace(n, f'고객{i}')

    out = json.loads(text)
    out['anonymized'] = True
    with open(dst, 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    print(f'{dst}: 전화 {len(phones)}개, 차번호 {len(digits)}개, 이름 {len(names)}개 가림')

if __name__ == '__main__':
    main()
