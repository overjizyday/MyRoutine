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

## 3차 (2026-12-04) — 실기기 검증 준비
- CI run 47291037773, 소스 2796b48becc7d3b2f86412c2b01b62598ddb5962: 서버 14/14, assembleDebug 및 lintDebug 성공, APK artifact 15818728918 업로드 확인.
- DEVICE_TEST_PLAN.md 작성. 실제 공기계 및 갤럭시 연결/수신, 잠금화면, VPN 재연결, 장시간 시험은 전부 미실행. 현재 상태는 실기기 테스트용 빌드이며 안정판 아님.
- 다음 작업: 사용자가 D01~D05 수행 후 결과를 전달하면 오류 재현 및 수정. 이후 D06~D12 검증. 기존 MyEngineeringNote 변경 금지 유지.

## 3차 실기기 오류 수정 (2026-12-04)
- 공기계 Python 3.13에서 잘못된 HTTP 요청의 로그 처리 중 Handler.path 미생성으로 AttributeError 발생. getattr로 수정, 원시 소켓 회귀 테스트 추가. 실제 재연결과 최신 CI 결과 확인 필요.
- HTTPS를 HTTP 전용 8765 포트에 입력한 경우에도 유사 로그가 발생할 수 있음(원인 미확정). 앱/브라우저에는 http://공기계_Tailscale_IP:8765 사용. APK 변경 없음.

## v0.2 일정 관리 (2026-12-04)
- 사용자 실기기 보고: MyRoutine 수신 중 / 연결 정상 확인. 실제 즉시·예약 알림 표시 및 ACK 미확인.
- v0.1 HTTP 오류 수정 CI 47293147705 성공. 서버 15/15 통과.
- v0.2 Android 네이티브 ScheduleActivity 추가: 예약, 즉시, 반복, 조회, 취소. 기존 API 재사용, 한국 표준시. Android versionCode 2/versionName 0.2. 새 CI 검증 필요.
- ROADMAP.md에 테마별 시간 블록, 공부 집중 모드, 허용 앱 제한 및 안전 해제 우선순위 추가. 집중 모드 구현 전.

- v0.2 CI 47293697240: 서버 15/15 통과, assembleDebug/lintDebug 및 artifact 업로드 단계 성공. APK https://github.com/overjizyday/MyRoutine/actions/runs/47293697240/artifacts/15820407533 (후처리 진행 중 조회 시점). 실기기 검증 전.

## v0.3 시간 블록 (2026-12-04)
- 사용자 보고: v0.2 일정 관리 버튼 표시, 즉시 알림, 2분 뒤 예약 알림, 일정 취소 모두 정상. 나머지 장시간·권한·재연결 검증 미완료.
- v0.3 서버에 별도 time_blocks 테이블 추가(기존 DB 보존), 인증된 CRUD 및 활성 블록 조회 API, 일회성/매일/매주/평일 반복, 겹침 우선순위(0~9, 동률은 최근 시작 우선). Android BlockActivity 추가 및 버전 0.3.
- APK 파일명을 MyRoutine-v{version}-debug.apk로 자동 변경하도록 CI 수정. 신규 CI 검증 필요.
- 사용자 요청: 열품타식 다른 앱 위에 표시 방식의 집중 모드 선호. ROADMAP에 반영. 권한/오버레이 실제 구현은 후속 단계. v0.3은 시간 블록만 관리하고 앱 제한이나 블록 시작/종료 알림은 아직 하지 않음.

- v0.3 CI 47295556714 (SHA 6533037e1e51631e94ecfd7e98ac3ccc5a8fd790): 서버 테스트 20/20 통과(3.283초). Android 빌드와 APK 이름/업로드는 별도 확인 필요.

- v0.3 assembleDebug/lintDebug, APK 이름 변경 및 artifact 업로드 단계 모두 성공. https://github.com/overjizyday/MyRoutine/actions/runs/47295556714/artifacts/15821769433 . 후처리 진행 중 조회 시점. 시간 블록 실기기 검증 필요.

## v0.4 집중 모드 기반 (2026-12-04)
- 사용자 보고: v0.3 시간 블록 기능 정상. 세부 항목/장시간 검증은 별도 확인 필요.
- v0.4 FocusActivity 및 FocusMonitor 구현. 로컬 테마 설정과 허용 앱 선택, 활성 블록 조회(10초 간격, 기존 수신 서비스 실행 전제), 시작/종료 알림, 남은 시간, 수동 끄기, 연결 실패/25초 갱신 만료 시 해제. 서버 API 변경 없음.
- 앱 사용 정보 접근이나 오버레이는 사용하지 않는 예고 모드. 실제 앱 제한은 v0.5 범위. 앱 목록은 기기 내 저장, 서버 전송 없음. 수동 종료는 자동 집중 설정을 끔.
- v0.4 versionCode 4, 버전별 APK 자동 이름 유지. CI 및 실기기 확인 필요.

- v0.4 CI run 47297025418 (6ea6cbd16d884489c5341d72f56d6b0026ca8ace): Python 서버 회귀 테스트 20/20 통과(3.200초). Android 빌드 및 업로드 결과 별도 확인 필요. 실기기 테스트 F01~F07은 DEVICE_TEST_PLAN.md에 기록.

- v0.4 assembleDebug/lintDebug, APK 이름 변경 및 artifact 업로드 성공. https://github.com/overjizyday/MyRoutine/actions/runs/47297025418/artifacts/15822996754 . CI 후처리 진행 중 조회 시점. 집중 예고 모드 실기기 검증 필요.

## v0.5 오버레이 앱 제한 (2026-12-04)
- 사용자 보고: v0.4 집중 메뉴, 허용 앱 선택/저장, 자동 시작, 남은 시간, 종료, 수동 해제, 기존 알림 총 7/7 정상.
- v0.5 FocusOverlay 추가. 기본 꺼짐인 앱 제한 스위치와 사용 정보 접근/다른 앱 위에 표시 권한을 직접 허용한 경우만 활성화. 집중 블록과 연동. 전면 앱 판별은 로컬 메모리만 사용하며 저장/전송하지 않음.
- 일반 실행 가능 앱에만 적용. 허용 앱, 전화, 시스템 설정, 홈, Tailscale, MyRoutine 제외. 화면 잠금, 통화/벨소리, 권한 미허용, 불명확한 전면 앱, 연결 실패/갱신 만료, 블록 종료, 수동 해제, 서비스 종료 시 화면 제거. 홈 이동 및 즉시 해제 버튼 포함. 전면 앱 증거 120초 경과 시 보수적으로 해제. 운영체제 및 멀티윈도우에 따라 감지 누락 가능. 실기기 안전성 검증 전.
- 서버 API 변경 없음, 앱 버전 0.5. CI run 47298003794 확인 필요.

- v0.5 CI 47298003794 (cd94b27caf45a50c9c9bc5029264f548ef2f7ff7): Python 20/20 통과(3.245초), assembleDebug/lintDebug 및 APK 이름 변경/업로드 성공. https://github.com/overjizyday/MyRoutine/actions/runs/47298003794/artifacts/15823600223 . CI 후처리 진행 중 조회 시점. 오버레이 실기기 미검증.

## v0.6 (2026-12-04)
- 사용자 v0.5 실기기 테스트 10/10 정상 보고, 120초 경과 후 제한이 풀리는 현상 추가 보고.
- FocusOverlay: 연속 성공한 전면 이벤트 조회에서 전환이 없으면 이미 표시 중인 화면은 120초만으로 해제하지 않음. 신규 표시에는 최근 증거 필요, 조회 공백/권한/통화/잠금/서버 만료/종료 시 해제 유지. 즉시 해제 큰 버튼을 작은 안전 해제 보조 버튼으로 변경.
- 서버 v0.6: 학기 기간, 복수 요일, 시작/종료 시간, 테마, 우선순위, CRUD, 주별 웹 편집 화면 /timetable. 기존 일정과 DB 보존. 활성 수업은 기존 집중 블록 결정에 포함. 데스크탑 주간 목록형 UI이며 모바일 학기 시간표 수정은 아직 미제공.
- ROADMAP.md 확장(기상 알람, 학사/과제, 전날 계획/예외, 위치 알림, 공부량, 자기관리, 운동, 선택형 집중 확인). 안전 해제, 개인정보 최소화, 음량·알림 상한 유지.
- CI 47306093563 검증 필요. 실기기/브라우저 UI 장시간 테스트 미확인.

- v0.6 CI 47306093563 (44cfbe4fb5771576be8750576e911aabe0a86852) 양쪽 job 성공. Python 24/24(3.738초), 웹 JS 구문 검사, Android assembleDebug/lintDebug, APK 업로드 성공. https://github.com/overjizyday/MyRoutine/actions/runs/47306093563/artifacts/15825673574 . 실제 브라우저 UI 조작 및 장시간 집중 실기기 검증 필요.
