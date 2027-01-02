#!/bin/bash
# Recherche provisoire : le téléphone simulé survit-il à l'affichage de la page ?
adb logcat > /tmp/j.txt & 
adb install -r "$1" >/dev/null
for t in 1 2 3; do
  timeout 15 adb shell am start -n com.orbnote.app/.MainActivity
  for i in 1 2 3 4 5; do
    sleep 2; a=$(date +%s%N); timeout 15 adb exec-out screencap -p > /tmp/s.png || { echo "RESULTAT FIGE ouverture $t, image $i"; grep "EGL_emulation: app_time\|Davey\|Skipped" /tmp/j.txt | tail -8 | cut -c1-170; exit 1; }
    echo "ouverture $t image $i : $(( ($(date +%s%N)-a)/1000000 )) ms, $(stat -c %s /tmp/s.png) octets"
    timeout 10 adb shell input swipe 300 1200 300 600 200
  done
  timeout 15 adb shell am force-stop com.orbnote.app
done
grep "EGL_emulation: app_time\|Davey" /tmp/j.txt | tail -12 | cut -c1-170; echo "RESULTAT BON"
