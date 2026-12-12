# pebble-muse

Start a conversation with the Muse app from your Pebble Time 2, without taking out your phone.

> 한국어 설명은 [아래](#pebble-muse-1)에 있습니다.
>
> Unofficial personal project. Not affiliated with or endorsed by the makers of Muse.

## How it works
- **Phone helper app (`helper/`)**: with notification access, it remembers the "reply" action of Muse notifications and sends your text through it.
- **Watch app (`watch/`)**: press Select, speak (watch's built-in dictation), and the text goes to Muse through the phone helper. Muse's replies are sent back to the watch and shown like a chat (scroll with Up / Down).
- Phone ↔ watch link: PebbleKit Android 2

## Requirements
- Pebble Time 2 (`emery` platform)
- Android phone with the Pebble app 1.0.7.7 or later
- The Muse app, and at least one Muse notification received after the helper is installed

## Download
Get `MuseHelper.apk` and `Muse.pbw` from [Releases → latest](https://github.com/notaejung-dev/pebble-muse/releases/latest).
Both are built automatically by GitHub Actions.

## Status
Experimental. Issues and pull requests are welcome.

## License
MIT — see [LICENSE](LICENSE).

---

# pebble-muse

Pebble Time 2에서 Muse에게 먼저 말을 걸기 위한 개인용 프로젝트.

## 1단계: 폰 도우미 앱 (helper)
- 폰의 알림 접근 권한으로 Muse 알림의 '답장' 통로를 기억해 두고, 그 통로로 글을 보냄
- 실험: Muse 알림을 지운 뒤에도 그 통로로 보낸 글이 Muse에 들어가는지
- 내려받기: Releases의 `latest` → `MuseHelper.apk`

## 2단계: 시계 Muse 앱 (watch)
- 가운데 버튼: 시계 기본 음성 인식 → 폰 도우미 → Muse
- Muse의 답은 폰 도우미가 시계로 보내 채팅처럼 표시 (위·아래 버튼 스크롤)
- 내려받기: Releases의 `latest` → `Muse.pbw`
- 폰↔시계 연결: PebbleKit Android 2 (Pebble 앱 1.0.7.7 이상)

## 폴더
- `helper/` 폰 도우미 앱
- `watch/` 시계 Muse 앱 (Pebble Time 2)
- `fakemuse/` 자동 시험용 가짜 Muse 앱 (빌드 컴퓨터의 가상 폰에서만 사용)
- `ci/` 자동 시험 스크립트 (서명 열쇠는 GitHub Secrets에 보관)
- 빌드 결과·화면은 `ci-out`(폰 앱), `ci-watch`(시계 앱) 브랜치

만든 사람: TAEJUNG NOH
