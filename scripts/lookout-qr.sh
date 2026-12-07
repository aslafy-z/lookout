#!/usr/bin/env bash
# Shows a kubeconfig or a talosconfig as the QR codes Lookout scans.
#
#   lookout-qr.sh                      the current kubectl context, in this terminal
#   lookout-qr.sh -c <context>         another context
#   lookout-qr.sh -a                   every context of the kubeconfig
#   lookout-qr.sh <file>               a file as it is (a talosconfig, a kubeconfig)
#   lookout-qr.sh -o <dir> ...         PNG files in <dir> instead of the terminal
#   lookout-qr.sh -s <chars> ...       at most <chars> characters of data per code
#
# Contexts are read with `kubectl config view --minify --flatten`, so certificate
# files are inlined and other contexts left out. The file is gzipped, written
# in Base45 (RFC 9285) and cut into codes holding
# LOOKOUTQR1:<id>:<part>/<parts>:<data>, where <id> is the first 8 hexadecimal
# digits, in capitals, of the file's SHA-256. In the terminal the codes are as
# large as the window allows; Enter shows the next one and the screen is
# cleared at the end. Needs qrencode, gzip and awk; kubectl for contexts.
#
# A code is the credential itself for anyone who photographs it.
set -euo pipefail

usage() {
  sed -n '2,9p' "$0" 2> /dev/null | sed 's/^# \{0,1\}//' >&2 || true
  echo "usage: lookout-qr.sh [-c context | -a | file] [-o dir] [-s chars]" >&2
  exit 2
}

context="" all=false out="" size="" file=""
while [ $# -gt 0 ]; do
  case $1 in
    -c) [ $# -ge 2 ] || usage; context=$2; shift 2 ;;
    -a) all=true; shift ;;
    -o) [ $# -ge 2 ] || usage; out=$2; shift 2 ;;
    -s) [ $# -ge 2 ] || usage; size=$2; shift 2 ;;
    -h | --help) usage ;;
    -*) usage ;;
    *) file=$1; shift ;;
  esac
done
command -v qrencode > /dev/null || { echo "qrencode is missing (apt, dnf or brew install qrencode)" >&2; exit 1; }

umask 077
config=$(mktemp)
trap 'rm -f "$config"' EXIT
if [ -n "$file" ]; then
  cat -- "$file" > "$config"
elif $all; then
  kubectl config view --flatten > "$config"
elif [ -n "$context" ]; then
  kubectl config view --minify --flatten --context "$context" > "$config"
else
  kubectl config view --minify --flatten > "$config"
fi
[ -s "$config" ] || { echo "nothing to show" >&2; exit 1; }

if command -v sha256sum > /dev/null; then sum() { sha256sum; }; else sum() { shasum -a 256; }; fi
id=$(sum < "$config" | cut -c1-8 | tr a-f A-F)
data=$(
  gzip -9nc < "$config" | od -An -v -tu1 | awk '
    BEGIN { a = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:" }
    { for (i = 1; i <= NF; i++) b[n++] = $i }
    END {
      for (i = 0; i + 1 < n; i += 2) {
        v = b[i] * 256 + b[i + 1]
        printf "%s%s%s", substr(a, v % 45 + 1, 1), substr(a, int(v / 45) % 45 + 1, 1), substr(a, int(v / 2025) + 1, 1)
      }
      if (i < n) printf "%s%s", substr(a, b[i] % 45 + 1, 1), substr(a, int(b[i] / 45) + 1, 1)
    }'
)

# In a terminal, the largest code that fits the window, one text row per two
# modules; files default to 2000 characters, 4264 fills the largest QR code.
if [ -z "$size" ]; then
  if [ -n "$out" ]; then
    size=2000
  else
    cols=$(tput cols 2> /dev/null || echo 80) lines=$(tput lines 2> /dev/null || echo 24)
    size=500
    for s in 2000 1500 1000 700 500; do
      code=$(printf 'LOOKOUTQR1:00000000:10/10:%s' "$(printf "%${s}s" | tr ' ' A)" | qrencode -l L -m 2 -t utf8)
      if [ "$(printf '%s\n' "$code" | wc -l)" -le $((lines - 2)) ] && [ "$(printf '%s\n' "$code" | head -1 | wc -m)" -le "$cols" ]; then
        size=$s
        break
      fi
    done
  fi
fi

count=$(((${#data} + size - 1) / size))
each=$(((${#data} + count - 1) / count))
[ "$count" -le 64 ] || { echo "too large: $count codes, Lookout reads 64 at most" >&2; exit 1; }
[ -z "$out" ] || mkdir -p "$out"
wipe() { clear 2> /dev/null || printf '\033[H\033[2J\033[3J'; }
for ((i = 1; i <= count; i++)); do
  part="LOOKOUTQR1:$id:$i/$count:${data:(i - 1) * each:each}"
  if [ -n "$out" ]; then
    picture=$(printf '%s/lookout-%s-%02d-of-%02d.png' "$out" "$id" "$i" "$count")
    printf '%s' "$part" | qrencode -l L -s 6 -m 4 -o "$picture"
    echo "$picture"
  else
    wipe
    printf '%s' "$part" | qrencode -l L -m 2 -t utf8
    if [ "$i" -lt "$count" ]; then
      printf 'Code %d of %d. Enter: next one. ' "$i" "$count"
    else
      printf 'Code %d of %d. Enter: clear the screen. ' "$i" "$count"
    fi
    read -r _ < /dev/tty
  fi
done
[ -n "$out" ] || wipe
