#!/bin/sh
# Partita Relay keepalive script
# Example crontab entries:
#   * * * * * /opt/partita-relay/run.sh
#   @reboot   /opt/partita-relay/run.sh
cd "$(dirname "$0")" || exit 1
if [ -f relay.pid ]; then
  pid=$(cat relay.pid)
  if [ -r "/proc/$pid/cmdline" ] && tr '\0' ' ' < "/proc/$pid/cmdline" | grep -q "relay.py"; then
    exit 0
  fi
fi
nohup .venv/bin/python relay.py config.json >/dev/null 2>>relay.err &
echo $! > relay.pid
