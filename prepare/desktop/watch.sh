#!/system/bin/sh
# One temporary developer test window. Its deadline runs on the phone and
# includes sleep. Only the holder of our own marker sends the close request.
umask 077
case "$1" in 600|1200|3600|0|manual) seconds=$1 ;; *) exit 2 ;; esac
[ -d active ] && [ -f sw7 ] && [ ! -L sw7 ] || exit 2
uptime_s() {
  read -r raw _ < /proc/uptime || return 1
  case "$raw" in ''|*[!0-9.]*) return 1;; esac
  echo "${raw%%.*}"
}
finish() {
  if [ -f owned ] && [ ! -L owned ]; then
    if timeout 3 cmd sensorservice restrict-ht >/dev/null 2>&1; then
      rm -f owned opened
    else
      : > refused
      return 1
    fi
  fi
  : > closed
}
start=$(uptime_s) || exit 3
trap finish EXIT
trap 'exit 1' INT TERM HUP
if [ "$seconds" = manual ]; then deadline=$((start+96)); else deadline=$((start+seconds)); fi
: > watching || exit 3
while [ -d active ] && [ ! -e close ]; do
  now=$(uptime_s) || exit 3
  [ "$now" -ge "$start" ] && [ "$now" -lt "$deadline" ] || break
  # The controller must see a fresh app heartbeat. A stuck or killed
  # controller cannot leave manual-mode head tracking exposed indefinitely.
  if [ "$seconds" = manual ] && [ -f renew ] && [ ! -L renew ]; then
    rm -f renew || exit 4
    deadline=$((now+16))
  fi
  if [ -f request ] && [ ! -f opened ]; then
    [ ! -e owned ] && [ ! -L owned ] && [ ! -e stop ] || exit 2
    : > owned || exit 3
    timeout 3 cmd sensorservice unrestrict-ht >/dev/null 2>&1 || exit 4
    : > opened || exit 3
  fi
  if [ -f opened ]; then sleep 1 || exit 3; else sleep 0.25 || exit 3; fi
done
