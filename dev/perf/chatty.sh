#!/bin/sh
# chatty.sh [seconds]: makes one busybox pod of the `shell` fixtures write about 50 JSON log
# lines a second (every tenth an error) for that long, 60 s by default, so a followed log has
# something to follow. It writes to the container's own output; no object is created.
set -eu
seconds=${1:-60}
pod=$(kubectl -n shell get pods -o name | grep busybox | sort | head -n 1)
kubectl -n shell exec "${pod#pod/}" -- sh -c '
  i=0
  while [ "$i" -lt "$1" ]; do
    if [ $((i % 10)) = 0 ]; then level=error; else level=info; fi
    # The current time: a log store drops lines dated before its retention.
    ts=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    echo "{\"level\":\"$level\",\"ts\":\"$ts\",\"caller\":\"http/server.go:71\",\"msg\":\"request served\",\"path\":\"/api/v1/namespaces/media/pods\",\"status\":200,\"took\":\"1.478276ms\",\"n\":$i}" > /proc/1/fd/1
    i=$((i + 1))
    usleep 20000
  done' sh "$((seconds * 50))"
