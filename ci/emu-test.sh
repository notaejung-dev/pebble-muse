#!/bin/bash
# 가상 안드로이드 폰(안드로이드 12)에서 자동 시험:
# 가짜 Apps Script 서버(302 넘김 포함)에 붙여 확인 대기 → 일정 등록 → 메모 목록 → 메모 보기 → 설정 화면을 찍음
set -x
OUT=ci-result
PKG=dev.notaejung.pebblenotes
mkdir -p $OUT
# 가짜 서버는 화면 출력과 분리해서 띄우고, 끝에 반드시 끔 (안 끄면 빌드 단계가 끝나지 않음)
setsid python3 ci/fake_server.py $OUT/server.log > $OUT/server.out 2>&1 < /dev/null &
SERVER=$!
trap 'kill $SERVER 2>/dev/null' EXIT
sleep 2
adb wait-for-device
adb install -r android/build/outputs/apk/debug/android-debug.apk

# 앱 설정(주소·비밀번호)을 미리 넣음 (실제 폰에서는 태정님이 설정 화면에서 입력)
cat > /tmp/config.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="url">http://10.0.2.2:8765/exec</string>
    <string name="token">testtoken12</string>
    <boolean name="notify" value="true" />
</map>
XML
adb push /tmp/config.xml /data/local/tmp/config.xml
adb shell chmod 644 /data/local/tmp/config.xml
adb shell run-as $PKG mkdir -p shared_prefs
adb shell run-as $PKG cp /data/local/tmp/config.xml shared_prefs/config.xml

shot() { sleep "${2:-3}"; adb exec-out screencap -p > "$OUT/$1.png"; }
# 화면에서 글자를 찾아 그 가운데를 누름 (uiautomator 화면 구조 사용)
tap() {
  timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null
  adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null
  python3 - "$1" "${2:-0}" <<'PY'
import re, sys, subprocess
want, nth = sys.argv[1], int(sys.argv[2])
xml = open('/tmp/ui.xml', encoding='utf-8').read()
hits = [m for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml) if m.group(1).startswith(want)]
if len(hits) <= nth:
    print("TAP_FAIL", want); sys.exit(0)
m = hits[nth]
x = (int(m.group(2)) + int(m.group(4))) // 2; y = (int(m.group(3)) + int(m.group(5))) // 2
print("TAP", want, x, y)
subprocess.run(["adb", "shell", "input", "tap", str(x), str(y)])
PY
}

adb shell am start -n $PKG/.MainActivity
shot 1-pending 8
tap "일정으로"
shot 2-event-dialog 3
tap "등록"
shot 3-after-register 5
tap "메모 목록"
shot 4-notes 4
tap "금오공대 방문 약속"
shot 5-note-detail 6
adb shell input keyevent KEYCODE_BACK
sleep 2
tap "설정"
shot 6-settings 4
tap "저장하고 연결 확인"
shot 7-settings-connected 5

adb logcat -d > $OUT/logcat-full.txt
grep -E "FATAL|AndroidRuntime" $OUT/logcat-full.txt > $OUT/crash.txt || true
R=""
grep -q '"action": "list"' $OUT/server.log && R="$R list" || R="$R FAIL-list"
grep -q '"choice": "event".*"title": "금오공대 산학관 503호 방문".*"date": "2026-12-11".*"time": "14:00"' $OUT/server.log && R="$R decide-event" || R="$R FAIL-decide"
grep -q '"action": "note"' $OUT/server.log && R="$R note" || R="$R FAIL-note"
grep -q '"action": "status"' $OUT/server.log && R="$R settings-status" || R="$R FAIL-status"
[ -s $OUT/crash.txt ] && R="$R FAIL-crash"
case "$R" in *FAIL*) echo "FAIL:$R" > $OUT/result.txt ;; *) echo "PASS:$R" > $OUT/result.txt ;; esac
cat $OUT/result.txt
