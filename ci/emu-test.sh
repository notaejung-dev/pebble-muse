#!/bin/bash
# 가상 안드로이드 폰(안드로이드 12)에서 자동 시험:
# 가짜 Muse 알림 → 도우미가 답장 통로 기억 → 알림 지움 → 도우미로 보내기 → 가짜 Muse가 받았는지 확인
set -x
OUT=ci-result
mkdir -p $OUT
adb wait-for-device
adb install -r helper/build/outputs/apk/debug/helper-debug.apk
adb install -r fakemuse/build/outputs/apk/debug/fakemuse-debug.apk
# 알림 접근 권한을 명령으로 켬 (실제 폰에서는 태정님이 설정 화면에서 켬)
adb shell cmd notification allow_listener dev.notaejung.musehelper/dev.notaejung.musehelper.MuseListener
adb shell am start -n dev.notaejung.musehelper/.MainActivity
sleep 6
# 1) 가짜 Muse가 답장 버튼이 달린 알림을 띄움
adb shell am start -n dev.notaejung.fakemuse/.FakeActivity --es cmd post --es text Hello-from-Muse
sleep 6
adb shell am start -n dev.notaejung.musehelper/.MainActivity
sleep 3
adb exec-out screencap -p > $OUT/1-after-notification.png
# 2) 알림을 지움 (태정님이 알림을 밀어서 지운 상황)
adb shell am start -n dev.notaejung.fakemuse/.FakeActivity --es cmd cancel
sleep 4
adb shell am start -n dev.notaejung.musehelper/.MainActivity
sleep 3
adb exec-out screencap -p > $OUT/2-after-dismiss.png
# 3) 지워진 알림의 통로로 보내기
adb shell am start -n dev.notaejung.musehelper/.MainActivity --es auto_send test-after-dismiss
sleep 8
adb exec-out screencap -p > $OUT/3-after-send.png
adb logcat -d -s FAKEMUSE:I > $OUT/fakemuse.log
adb logcat -d > $OUT/logcat-full.txt
if grep -q "FAKEMUSE_GOT: test-after-dismiss" $OUT/fakemuse.log; then
  echo "PASS: 알림을 지운 뒤에도 답장 통로로 보낸 글이 가짜 Muse에 도착함" > $OUT/result.txt
else
  echo "FAIL: 가짜 Muse가 글을 받지 못함" > $OUT/result.txt
fi
cat $OUT/result.txt
