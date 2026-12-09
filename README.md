# Pebble 기록 (pebble-notes 브랜치)

Pebble Time 2 워치앱이 구글 드라이브 `Pebble_Voice_Notes` 폴더에 쌓는 음성 메모(Memo_*.md / Meeting_*.md)를
정리하고, 일정·할 일 후보를 구글 캘린더 / 구글 할 일(Tasks)에 넣을지 폰에서 확인하는 프로그램.

## 구성
- `apps-script/` — 구글 Apps Script (태정님 구글 계정 안에서 실행)
  - 1시간마다 새 메모를 읽고 제미나이로 제목·주제·사람·장소·일정/할 일 후보를 뽑음 (키가 없으면 "할 일" 칸만 읽는 기본 정리)
  - `Pebble_Voice_Notes/00_목차 - Pebble 음성기록` (구글 문서): AI용 안내, 전체 기록, 일정·할 일 현황, 주제·사람·장소별 찾아보기
  - `Pebble_Voice_Notes/_정리/월별 음성기록 YYYY-MM` (구글 문서): 그 달 기록 전문 모음
  - `Pebble_Voice_Notes/_정리/정리데이터.json`: 정리 결과·등록 상태
  - 원본 md 파일은 건드리지 않음
- `android/` — 폰 앱 "Pebble 기록" (dev.notaejung.pebblenotes, 안드로이드 8 이상)
  - 확인 대기: 일정으로 / 할 일로 / 무시 (제목·날짜·시간·길이·장소 고쳐서 등록)
  - 메모 목록·원문 보기, 지금 정리, 목차 열기, 1시간마다 확인 대기가 늘면 알림
- `test/gas-test.js` — Apps Script 를 가짜 구글 환경에서 점검 (`node test/gas-test.js`)
- `ci/` — GitHub Actions: APK 빌드 + 가상 폰(안드로이드 12) 자동 시험 → `notes-out` 브랜치에 APK·화면

## 설치 순서
1. https://script.google.com → 새 프로젝트, 이름 "Pebble 기록 정리"
2. `Code.gs` 내용을 통째로 붙여넣기
3. 왼쪽 톱니(프로젝트 설정) → "편집기에서 appsscript.json 매니페스트 파일 표시" 체크 → `appsscript.json` 내용 붙여넣기 → 저장
4. 위쪽 함수 목록에서 `setup` 선택 → 실행 → 권한 허용 (확인되지 않은 앱 경고 → 고급 → 이동)
   → 아래 실행 로그의 `★ 폰 앱에 넣을 비밀번호` 10글자를 적어 둠
5. 오른쪽 위 배포 → 새 배포 → 유형 "웹 앱" → 실행: 나 / 액세스 권한: 모든 사용자 → 배포 → 웹 앱 URL 복사
6. 폰에 APK 설치 → 설정에 웹 앱 URL·비밀번호 → "저장하고 연결 확인" → 제미나이 키 보내기

코드를 고친 뒤에는 배포 → 배포 관리 → 연필 → 버전 "새 버전" → 배포 (주소 그대로).
