#!/system/bin/sh
# Runs in a new private directory once, with no USB, desktop or network
# dependency. The clock, child and presence flags belong to this directory.
umask 077
export PATH=/system/bin:/system/xbin
[ "$PWD" = /data/local/tmp/sw-x3-070 ] && [ ! -L "$PWD" ] || exit 1
[ -f sw7 ] && [ ! -L sw7 ] && [ "$(cat sw7)" = SW7 ] || exit 1
case "$1" in
    start0) seconds=manual ;;
    start10) seconds=600 ;;
    start20) seconds=1200 ;;
    start60) seconds=3600 ;;
    recover|check) seconds=0 ;;
    *) exit 2 ;;
esac
[ ! -e "done" ] && [ ! -e result ] && [ ! -L result ] || exit 2
mkdir active || exit 3
: > result
echo "$$" > pid
rmdir upload 2>/dev/null || :
child=
guard=
finish() {
  : > close
  if [ -n "$guard" ]; then wait "$guard" || :; fi
  if [ -e owned ] || [ -e refused ]; then
    echo 'SW7 PENDING WINDOW' >> result
    echo 'SW7 VERIFY' >> result
  fi
  if ! grep -Eq '^SW7 (CHECKED|RESTORED|UNCHANGED|VERIFY|CANCELLED|ERROR [A-Z_]+)$' result; then
    echo 'SW7 ERROR INTERRUPTED' >> result
    echo 'SW7 VERIFY' >> result
  fi
  if grep -q '^SW7 VERIFY$' result; then
    : > pending
  elif [ ! -e owned ] && grep -q '^SW7 RESTORED$' result; then
    rm -f pending
  fi
  # Keep a small anonymous result, including any unverified recovery.
  # Remove each of our known artifacts. Never recursively delete a directory.
  rm -f pilot.jar watch.sh run.sh pid renew request watching opened stop close refused closed
  rmdir active 2>/dev/null || :
  : > "done"
}
trap finish EXIT
trap 'if [ -n "$child" ]; then kill -TERM "$child" 2>/dev/null || :; fi; exit 1' INT TERM
if [ "$seconds" = manual ] || [ "$seconds" -gt 0 ] || [ -e owned ];then
  sh watch.sh "$seconds" </dev/null >/dev/null 2>&1 &
  guard=$!
  echo "$guard" >> pid
  i=0
  while [ ! -e watching ]; do
    i=$((i+1))
    if [ "$i" -gt 40 ] || ! kill -0 "$guard" 2>/dev/null; then
      echo 'SW7 ERROR WINDOW' >> result
      exit 1
    fi
    sleep 0.05
  done
fi
export CLASSPATH="$PWD/pilot.jar"
if [ "$seconds" = manual ]; then
  # Preserve the private parent pipe across the shell's async stdin reset.
  exec 3<&0
  app_process /system/bin Pilot "$1" <&3 3<&- >> result &
else
  timeout -k 5 "$((seconds+120))" app_process /system/bin Pilot "$1" </dev/null >> result 2>/dev/null &
fi
child=$!
echo "$child" >> pid
wait "$child" || exit 4
child=
