# 카호스 입고 기록 (테스트용)

휴대폰 '성열카 매니저'가 모은 기록(`intake-ok-…json.gz`, `intake-stop-…json.gz`)을
`tools/anonymize-trace.py`로 고객 이름·전화번호를 가린 뒤 여기에 넣으면 `TraceReplayTest`가 재생합니다.

- 잘 끝난 기록: 그대로 넣으면 "앞으로도 똑같이 끝나야 함" 테스트가 됨.
- 멈춘 기록: 고친 뒤 `"expect": "ok"`와 `"extraRules"`(고친 동작 뒤 카호스가 보여 줄 화면)를 더해서 넣음.

이 저장소는 공개이므로 원본 기록(실제 고객 정보)은 절대 넣지 말 것.
