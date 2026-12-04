# v0.1 테스트 결과

실제 로컬 Python 실행: 13개 통과.
- 일회성 예약과 수신 ACK / 반복 예약 / 놓친 일정 병합 / 오래된 일정 만료 / 취소 / DB 지속성 / 동시 스케줄 중복 방지 / 입력 검증 / 인증 키 지속성
- HTTP 인증 거절·승인 / 실제 HTTP 예약-조회-ACK 흐름 / 잘못된 요청 / 웹 페이지 HTTP 제공
- JavaScript `node --check` 통과, Python compileall 통과, Android manifest 및 drawable XML 파싱 통과.
- Chromium 테스트: 로컬 HTTP 접근이 실행 환경 정책(ERR_BLOCKED_BY_ADMINISTRATOR)에 의해 차단됨. 실제 웹 UI 조작 검증 실패가 아닌 미실행으로 기록.
- Android 빌드/실기기/FCM/배터리 및 Tailscale 연결: 미검증(FCM은 범위 제외).
