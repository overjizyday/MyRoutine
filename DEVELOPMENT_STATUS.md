# 개발 상태 — v0.1 초판

- 기존 MyEngineeringNote는 변경하지 않음. 별도 Python 서버 8765, 별도 Android 앱.
- 서버 항상 켜짐 전제. v0.1은 Firebase 없이 Tailscale 직접 조회(10초 간격), Java 네이티브 Android 앱으로 범위 변경. Kotlin 대신 외부 런타임 의존성 없는 Java를 선택함.
- 서버·웹·Android 소스 및 GitHub Actions 빌드 워크플로 작성 완료.
- Python 서버 테스트 13/13 통과. JS 문법과 Android XML 구문 검증 통과.
- Chromium 브라우저 자동 테스트 시도: 환경 정책 ERR_BLOCKED_BY_ADMINISTRATOR 때문에 로컬 URL 접근 불가. UI 동작 검증 미완료.
- Android SDK/Gradle 부재: APK 컴파일, lint, 설치, 실기기 수신 미검증. 별도 GitHub 저장소 생성 도구도 없음. 저장소 업로드 및 CI 실행 미실행.
- 새 저장소가 연결되면 우선 CI 실행 결과와 로그를 확인하고 APK 컴파일/lint 오류 수정. 이후 실기기 검증. 배터리 최적화·Doze·VPN 감지·잠금화면 수신이 주요 리스크.
- 다음 검증 단계: APK 설치 후 서버 접속, 즉시 및 예약 알림, 화면 꺼짐, 네트워크 전환 및 재연결, 권한 차단, 24시간 수신 및 배터리 소모 확인. 직접 검증하지 않은 기능은 완료 처리하지 않는다.

## 2차 (2026-12-04)
- GitHub 연결 권한 복구. 최초 CI 47290275739 서버 13/13 통과, SDK 설치 실패 원인 제거.
- 서버 64자리 16진수 인증 키 검증 및 회귀 테스트, Android 15 시스템 바 여백, 알림 권한 검사 반영.
- 최신 커밋 CI에서 APK/lint 및 서버 테스트 확인 필요. 실기기 검증 전이며 v0.1 범위 유지.
