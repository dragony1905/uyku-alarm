#!/bin/bash
# Emülatörde Uyku ve Alarm'ı kurar, örnek alarm ve uyku kaydı yükler, ekranları açar,
# 2 dakika sonraya kurulu alarmın çalmasını bekler; ekran görüntüsü ve çökme kaydı toplar.
set -u
OUT=smoke-out; mkdir -p $OUT
adb root || true; sleep 4; adb wait-for-device
adb install -r -g app/build/outputs/apk/debug/app-debug.apk 2>&1 | tee $OUT/install.txt
adb logcat -c
P=com.dragony.uykualarm
shot() { sleep "$2"; adb exec-out screencap -p > $OUT/$1.png; }

# Start once so the data folder exists, then seed preferences
adb shell am start -W -n $P/.ui.MainActivity >> $OUT/steps.txt 2>&1; sleep 4
shot first-run 1
adb shell am force-stop $P
NOW=$(adb shell date +%s | tr -d '\r')
EMU_HM=$(adb shell date +%H:%M | tr -d '\r')
echo "emulator time $EMU_HM ($NOW)" >> $OUT/steps.txt
python3 - "$NOW" "$EMU_HM" > prefs.xml <<'PY'
import sys, json, html
now=int(sys.argv[1]); h,m=map(int,sys.argv[2].split(':'))
m2=(h*60+m+7)%1440
alarms=[
 {"id":1,"h":m2//60,"m":m2%60,"d":0,"l":"Test","e":True,"g":True,"v":True,"s":0},
 {"id":2,"h":7,"m":0,"d":31,"l":"İş","e":True,"g":True,"v":True,"s":0},
 {"id":3,"h":9,"m":30,"d":96,"l":"","e":False,"g":False,"v":True,"s":0},
]
day=86400; entries=[]
import random; random.seed(3)
for i in range(1,9):
    end=(now//day - i + 1)*day + 7*3600 + random.randint(-40,40)*60 - 3*3600  # around 07:00 local-ish (UTC emu)
    dur=random.randint(330,500)*60
    entries.append({"id":end*1000,"a":(end-dur)*1000,"b":end*1000,"q":random.randint(0,3)})
def s(k,v): return '    <string name="%s">%s</string>\n'%(k,html.escape(v,quote=True))
out='<?xml version=\'1.0\' encoding=\'utf-8\' standalone=\'yes\' ?>\n<map>\n'
out+=s("alarms",json.dumps(alarms,ensure_ascii=False))+s("entries",json.dumps(entries))
out+='    <int name="next_alarm_id" value="4" />\n    <boolean name="bedtime_on" value="true" />\n'
out+='    <int name="fade_seconds" value="30" />\n'
out+='</map>\n'
print(out)
PY
cat prefs.xml >> $OUT/steps.txt
adb push prefs.xml /data/data/$P/shared_prefs/uyku_prefs.xml >> $OUT/steps.txt 2>&1
OWNER=$(adb shell stat -c %U /data/data/$P | tr -d '\r')
adb shell chown $OWNER:$OWNER /data/data/$P/shared_prefs/uyku_prefs.xml
adb shell restorecon /data/data/$P/shared_prefs/uyku_prefs.xml || true

for mode in no yes; do
  adb shell cmd uimode night $mode; sleep 2
  adb shell am start -W -n $P/.ui.MainActivity >> $OUT/steps.txt 2>&1
  shot main-$mode 6
  adb shell input swipe 160 560 160 80 300; shot main2-$mode 3
  adb shell am start -W -n $P/.ui.HistoryActivity >> $OUT/steps.txt 2>&1
  shot history-$mode 5
  adb shell input swipe 160 560 160 80 300; shot history2-$mode 3
  adb shell am start -W -n $P/.ui.AlarmEditActivity --ei alarm_id 2 >> $OUT/steps.txt 2>&1
  shot edit-$mode 5
  adb shell am start -W -n $P/.ui.SettingsActivity >> $OUT/steps.txt 2>&1
  shot settings-$mode 5
  adb shell input swipe 160 560 160 80 300; shot settings2-$mode 3; adb shell input swipe 160 560 160 80 300; shot settings3-$mode 3
  adb shell input swipe 160 560 160 80 300; shot settings4-$mode 3
  adb shell am force-stop $P; sleep 2
done
adb shell dumpsys alarm | grep -A3 "$P" | head -30 >> $OUT/alarms.txt
# Lock the screen and wait for the test alarm (rings ~7 min after seeding)
adb shell am start -W -n $P/.ui.MainActivity >> $OUT/steps.txt 2>&1; sleep 3
adb shell input keyevent KEYCODE_SLEEP
for i in $(seq 1 70); do
  sleep 6
  if adb shell dumpsys activity activities | grep -q "RingActivity"; then echo "ring seen after $((i*6))s" >> $OUT/steps.txt; break; fi
done
shot ring 4
shot ring-later 20
adb shell dumpsys activity services $P | head -40 > $OUT/services.txt
adb shell am broadcast -n $P/.alarm.UykuAlarmReceiver -a com.dragony.uykualarm.SNOOZE --ei alarm_id 1 >> $OUT/steps.txt 2>&1
sleep 3; adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 2
adb shell am start -W -n $P/.ui.MainActivity >> $OUT/steps.txt 2>&1
shot after-snooze 5
adb shell cmd statusbar expand-notifications; shot notification 3
adb shell cmd statusbar collapse
adb shell dumpsys activity activities | grep -E "topResumedActivity" | head -1 | tee -a $OUT/steps.txt
adb logcat -d -b crash > $OUT/crash.txt
adb logcat -d '*:E' > $OUT/errors.txt
adb logcat -d > $OUT/full.txt
echo "--- crash buffer ---"; head -150 $OUT/crash.txt
grep -iE "uyku|AndroidRuntime|FATAL" $OUT/full.txt | head -80
