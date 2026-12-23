adb install app/build/outputs/apk/debug/app-debug.apk
adb shell mkdir -p /data/local/tmp/m
for m in *.litertlm; do
  adb push "$m" /data/local/tmp/m/ >/dev/null; adb shell chmod 755 /data/local/tmp/m; adb shell chmod 644 "/data/local/tmp/m/$m"
  adb logcat -c; adb shell am start -n lab.app/lab.LabActivity --es m "/data/local/tmp/m/$m"
  for i in $(seq 1 90); do sleep 5; adb logcat -d -v raw -s LAB:I | grep -q '^DONE' && break; adb shell pidof lab.app >/dev/null || { echo "CRASH $m" >> all.txt; adb logcat -d -b crash | head -20 >> all.txt; break; }; done
  adb logcat -d -v raw -s LAB:I >> all.txt; adb shell am force-stop lab.app; adb shell rm "/data/local/tmp/m/$m"
done
