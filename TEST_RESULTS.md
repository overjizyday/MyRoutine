# v0.1 테스트 결과

실제 로컬 Python 실행: 13개 통과.
- 일회성 예약과 수신 ACK / 반복 예약 / 놓친 일정 병합 / 오래된 일정 만료 / 취소 / DB 지속성 / 동시 스케줄 중복 방지 / 입력 검증 / 인증 키 지속성
- HTTP 인증 거절·승인 / 실제 HTTP 예약-조회-ACK 흐름 / 잘못된 요청 / 웹 페이지 HTTP 제공
- JavaScript `node --check` 통과, Python compileall 통과, Android manifest 및 drawable XML 파싱 통과.
- Chromium 테스트: 로컬 HTTP 접근이 실행 환경 정책(ERR_BLOCKED_BY_ADMINISTRATOR)에 의해 차단됨. 실제 웹 UI 조작 검증 실패가 아닌 미실행으로 기록.
- Android 빌드/실기기/FCM/배터리 및 Tailscale 연결: 미검증(FCM은 범위 제외).

## 2차 (2026-12-04)
- 최초 CI 47290275739: Python 13/13 통과. SDK 설치 실패로 APK/lint 미실행.
- 이전 로컬 수정안 Python 14/14 통과. 원격에 인증 검증 및 회귀 테스트, Android 권한/화면 여백 수정 반영. 최신 CI 결과 별도 확인 필요.

## 3차 CI 실측 (2026-12-04)
- [실행 47291037773](https://github.com/overjizyday/MyRoutine/actions/runs/47291037773), SHA 2796b48becc7d3b2f86412c2b01b62598ddb5962.
- Python 14개 테스트 통과 (2.169초).
- Android SDK 설치, Gradle 설정, assembleDebug, lintDebug 모두 성공 (빌드 로그 BUILD SUCCESSFUL in 36s).
- [APK artifact](https://github.com/overjizyday/MyRoutine/actions/runs/47291037773/artifacts/15818728918) 업로드 확인. 디버그 서명, ZIP 15003바이트. 실제 설치 및 실행 미검증.
- Actions Node.js 20 폐기 경고는 빌드 실패 원인이 아니며 추후 워크플로 유지보수 대상.
- 실기기 검증은 DEVICE_TEST_PLAN.md 참조. 현재 모두 미실행.

## v0.1 실기기 오류 수정 및 연결
- CI run 47293147705 성공: 서버 15/15 (malformed HTTP 회귀 포함), Android 빌드/lint 성공.
- 사용자 보고: 본폰 상시 알림 'MyRoutine 수신 중 / 연결 정상'. 서버 통신 및 인증 성공에 해당. 실제 알림과 ACK는 미확인.
- v0.2 일정 관리 화면 구현, 빌드 및 실기기 검증 대기.

## v0.2 CI (2026-12-04)
- run 47293697240, SHA 9b6cbd379a72c4fb70f9d674b90117a41daa74eb: 서버 15/15 (2.727초), assembleDebug/lintDebug 성공, APK artifact 15820407533 업로드 확인. 조회 시점에 CI 후처리 진행 중. 네이티브 일정 관리 실기기 검증 미실행.

## v0.2 실기기 사용자 보고 (2026-12-04)
- 일정 관리 / 알림 추가 버튼 정상 표시, 즉시 알림 정상, 2분 뒤 예약 알림 정상, 일정 취소 정상 (4/4 사용자 확인).
- ACK, 반복, 절전/잠금, 재연결 및 장시간은 별도 미검증.
- v0.3 시간 블록의 경계·겹침·반복·수정·삭제·HTTP 테스트 5개 추가. CI 검증 필요.

- v0.3 CI 47295556714 (SHA 6533037e1e51631e94ecfd7e98ac3ccc5a8fd790): 서버 테스트 20/20 통과(3.283초). Android 빌드와 APK 이름/업로드는 별도 확인 필요.

- v0.3 Android 컴파일/lint, APK 이름 변경 및 업로드 단계 성공 확인. artifact 15821769433. 실기기 미검증.

## v0.3 실기기 및 v0.4 개발 (2026-12-04)
- 사용자 보고: v0.3 정상 작동. 개별 반복/겹침/수정/삭제 항목의 별도 관찰 결과는 없음.
- v0.4 집중 설정, 시작/종료/남은 시간, 연결 실패 및 직접 끄기 실기기 확인 필요. 기존 서버 테스트 회귀와 Android 빌드/lint 확인 예정. 실제 앱 사용 제한은 범위 제외.

- v0.4 CI run 47297025418 (6ea6cbd16d884489c5341d72f56d6b0026ca8ace): Python 서버 회귀 테스트 20/20 통과(3.200초). Android 빌드 및 업로드 결과 별도 확인 필요. 실기기 테스트 F01~F07은 DEVICE_TEST_PLAN.md에 기록.

- v0.4 Android 컴파일/lint, APK 이름 변경 및 업로드 단계 성공. artifact 15822996754. 실기기 미검증.

## v0.4 실기기 및 v0.5 개발 (2026-12-04)
- 사용자 실기기 보고 7/7 정상: 집중 모드 메뉴, 허용 앱 선택/저장, 자동 시작, 남은 시간, 종료 자동 해제, 수동 해제, 기존 예약 알림.
- v0.5 오버레이 구현. 실기기 권한/허용 앱/제한 앱/홈 및 즉시 해제/전화/종료 및 네트워크 실패 확인 필요. 서버 회귀와 빌드 결과 별도 기록.

- v0.5 CI 47298003794 서버 20/20(3.245초), Android 컴파일/lint 및 APK 업로드 성공. artifact 15823600223. 실기기 오버레이 테스트 O01~O10 미실행.

## v0.6 개발 및 v0.5 실기기 결과
- 사용자 보고 v0.5 10/10 정상. 동일 앱에서 오래 유지하면 제한 해제되는 문제 추가 확인. v0.6 수정 후 3~5분 유지 및 필수 앱/안전 해제 재검증 필요.
- 학기 시간표 서버 테스트 4개 추가: 날짜/요일/시각 경계, 우선순위/수정/삭제/저장, 입력 검증, 인증/HTTP CRUD/HTML 제공. JS 구문 검사 CI에 추가. 브라우저 UI 실제 조작 미확인.

- v0.6 CI 47306093563: Python 24/24(3.738초), server/index.html 및 timetable.html JS 구문 검사 성공, Android 컴파일/lint 및 APK 업로드 성공. artifact 15825673574. 실제 웹 조작/실기기 장시간 검증 미실행.

## v0.6.1 수정 및 사용자 보고
- v0.6 시간표/예약 알림 정상. 장시간 오버레이는 실패(여전히 풀림), 보안폴더 미제한. 다른 항목 일괄 통과로 기록하지 않음.
- v0.6.1 서버 테스트에서 수업 활성 여부 및 일반 시간 블록과의 독립성 확인하도록 수정. 오버레이 화면/허용 앱 바로가기/실제 10분 이상 유지/권한 철회/전화/집중 설정 이동 및 종료 실기기 검증 필요.

- v0.6.1 CI 47315182178: Python 24/24, JS 검사, assembleDebug/lintDebug 및 artifact 15829818285 업로드 성공. 장시간 집중 홈 및 허용 앱 실행 실기기 미검증.

## v0.6.1 사용자 테스트 및 v0.7 개발
- v0.6.1 사용자 실기기 8/8 통과: 일반 홈, 허용 앱 바로가기, 비허용 앱 10분 이상 제한 유지, 집중 설정 종료, 자동 적용, 전화/필수 기능, 시간표 분리, 기존 예약 알림.
- v0.7 Java 순수 날짜/요일 계산 검증 8개 추가. Android 알람 권한, 잠금 화면, 오프라인, 실제 음악 재생, 재부팅 복구는 실기기 검증 대기.

- v0.7 CI 47316671100: Python 24/24, JS 검사, Java WakeTime 8개 검증, assembleDebug/lintDebug 및 artifact 15830009299 업로드 단계 성공. 실제 음악 재생/잠금/부팅/오프라인 실기기 미검증.

## v0.8 학사 일정 개발
- v0.7 음악 알람 실기기 테스트는 사용자 요청으로 보류(통과로 기록하지 않음). 기존 코드 유지.
- D-day KST 자정 경계/DB 지속성, 알림 옵트인/ACK/당일 이른 마감/완료, 수정/삭제/검증, 인증 및 HTTP CRUD 테스트 4개 추가. CI 결과 별도 기록. 실제 UI 및 알림 수신 미검증.

- v0.8 CI 47478824773: Python 28/28, JS 검사, 기존 WakeTime 8개 검증 단계, assembleDebug/lintDebug 및 artifact 15915293127 업로드 성공. 실제 브라우저 조작/본폰 학사 일정/알림 수신은 미검증.

## v0.9 개발
- v0.8 서버 이전 및 주소 해결 보고, 학사 일정 실기기 체크리스트는 미제출. v0.7 소리 시험 보류 유지.
- Android 순수 Java KST D-day 계산 6개 테스트 추가(자정, 당일, 경과, 연말, 윤년), 기존 서버/알람 계산 회귀 및 컴파일/lint CI. 실제 위젯 갱신, 배경 적용, 본폰 CRUD는 실기기 검증 필요.

- v0.9 CI 47490182300 전체 성공: Python 28/28, Java WakeTime 8/8, DeadlineDay 6/6, JS 검사, assembleDebug/lintDebug, artifact 15920436138. 실제 위젯/배경화면/본폰 편집 미검증.

## v0.10 개발
- v0.9 정적 배경화면 대신 자동 갱신 요구. 나머지 v0.9 실기기 결과 미확인. v0.7 소리 시험 보류.
- 계획 저장/확정, 22시 기준, 취침 자정 경계, 확정 자유 시간, 일반 집중 독립성, 입력 검증 및 인증 API 테스트 4개 추가. CI 결과 별도 기록. 라이브 배경, 실제 취침 동작/무음 알림은 실기기 미검증.

- v0.10 첫 CI 47491003317 실패: 기존 1970년 기준 시간 블록 회귀 테스트 2개가 신규 계획 날짜 검증과 충돌, Android Lint WrongConstant 3개(LinearLayout 방향 상수). 날짜 허용 범위 조정 및 LinearLayout.VERTICAL 명시로 수정. 수정판 CI 47491148768에서 재검증 중.

- 수정판 CI 47491148768: Python 32/32, JS 검사, 기존 Java 테스트 단계, assembleDebug/lintDebug 및 artifact 15919634898 업로드 성공. 실제 하루 계획 UI, 취침 집중, 무음 알림 및 라이브 배경화면 미검증.

## v0.10.1 UI 개선
- 기존 32개 서버 테스트, Java WakeTime 8개 및 DeadlineDay 6개, 웹 JS 문법, Android 컴파일/lint 회귀 검사 대상. v0.10 실기기 체크리스트 미제출. UI 변경 실제 화면, 큰 글꼴/화면 회전, 서버 설정 팝업, 카드/폼 조작, 집중 홈 앱 실행, 위젯/배경화면은 실기기 확인 필요. 알람 소리 시험 보류 유지.

- 첫 UI 빌드 CI 47492114483: 서버 32/32, JS 검사, Java 계산 검사 통과. Android Lint NewApi 오류(windowLightNavigationBar API 27, 앱 minSdk 26). 해당 속성 제거 및 어두운 내비게이션 바로 대비 유지. 수정 CI 47492292300에서 재검증.

- 두 번째 UI CI 47492292300: 서버/JS 및 Java 계산 통과, Android Lint WrongConstant(글꼴 스타일에 숫자 0 사용) 실패. FocusOverlay 및 RoutineUi의 Typeface.NORMAL 명시로 수정. 최종 검사 CI 47492415112.

- 최종 v0.10.1 CI 47492415112: Python 32/32, JS 검사, Java WakeTime/DeadlineDay 검사 단계, assembleDebug/lintDebug 및 artifact 15921660490 업로드 성공. 실제 갤럭시 및 PC 렌더링과 조작은 미검증.
