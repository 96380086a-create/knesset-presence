#!/bin/bash
# Installs the app on an emulator, lets it load live data and takes screenshots.
set -x
PKG=il.knesset.presence
APK=app/build/outputs/apk/release/app-release.apk
mkdir -p shots
for u in https://www.knesset.gov.il/WebSiteApi/knessetapi/MkLobby/GetMkLobbyData120?lang=he https://knesset.gov.il/WebSiteApi/knessetapi/MkLobby/GetMkLobbyData120?lang=he; do
  echo "HOST CHECK $u -> $(curl -s -m 20 -o /tmp/k.json -w '%{http_code}' -A 'Mozilla/5.0' -e https://main.knesset.gov.il/ "$u") size $(stat -c%s /tmp/k.json 2>/dev/null)" | tee -a shots/host.txt
done
adb install -r -g "$APK"
adb shell wm density 213
adb shell settings put system font_scale 1.15
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
tap_text() {  # tap the first view whose text is $1
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  b=$(python3 - "$1" <<'PY'
import re,sys
x=open('/tmp/ui.xml',encoding='utf-8').read()
for m in re.finditer(r'text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    if m.group(1)==sys.argv[1]:
        a,b,c,d=map(int,m.groups()[1:]); print((a+c)//2,(b+d)//2); break
PY
)
  [ -n "$b" ] && adb shell input tap $b
}
adb logcat -c
adb shell am start -W -n $PKG/.MainActivity
sleep 30
adb exec-out screencap -p > shots/1_home.png
adb shell input tap 240 330; sleep 1
adb exec-out screencap -p > shots/1b_seat_tap.png
tap_text "עוגה"; sleep 1
adb exec-out screencap -p > shots/1c_pie.png
tap_text "מפת מושבים"; sleep 1
adb shell input swipe 240 1800 240 600 400; sleep 2
adb exec-out screencap -p > shots/2_scroll.png
adb shell input swipe 240 1800 240 600 400; sleep 2
adb exec-out screencap -p > shots/3_scroll.png
tap_text "רשימה שמית"; sleep 2
adb exec-out screencap -p > shots/4_names.png
tap_text "לא נוכחים"; sleep 2
adb exec-out screencap -p > shots/5_absent.png
tap_text "לפי סיעות"; tap_text "הכל"; sleep 1
adb shell input swipe 240 600 240 2200 300; adb shell input swipe 240 600 240 2200 300; sleep 1
# tap the first pie slice area (top of the donut)
adb exec-out screencap -p > shots/6_top.png
adb logcat -d | grep -iE "Updater|AndroidRuntime|KnessetPresence|Exception" | tail -60 > shots/log.txt
ls -la shots
