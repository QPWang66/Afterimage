#!/system/bin/sh
# Run on the TV as shell. No wake lock, network access or app launches.
package=ca.qp.afterimage
start=$(cut -d. -f1 /proc/uptime)
echo 'epoch,elapsed_s,pid,foreground,power,pss_kib,rss_kib,native_pss_kib,dalvik_pss_kib,graphics_kib'
while true; do
  elapsed=$(( $(cut -d. -f1 /proc/uptime) - start ))
  pid=$(pidof -s "$package")
  foreground=0
  if dumpsys activity activities | grep mResumedActivity | grep -q "$package/"; then foreground=1; fi
  power=$(dumpsys power | awk -F= '/^  mWakefulness=/{print $2}')
  memory=',,,,'
  if [ -n "$pid" ]; then
    memory=$(dumpsys meminfo "$pid" | awk '
      $1=="Native" && $2=="Heap" {native=$3}
      $1=="Dalvik" && $2=="Heap" {dalvik=$3}
      $1=="Graphics:" {graphics=$2}
      $1=="TOTAL" && $2=="PSS:" {pss=$3; rss=$6}
      END {print pss "," rss "," native "," dalvik "," graphics}')
  fi
  echo "$(date +%s),$elapsed,$pid,$foreground,$power,$memory"
  [ "$elapsed" -ge 86400 ] && break
  if [ "$elapsed" -lt 10 ]; then sleep 10; else sleep 300; fi
done
