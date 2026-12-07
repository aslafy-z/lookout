#!/usr/bin/env bash
# Draws a kubeconfig or a talosconfig as the QR codes Lookout scans, one PNG per code.
#
#   dev/qr/config-qr.sh <file> [directory]          packed, over as many codes as it takes
#   dev/qr/config-qr.sh --plain <file> [directory]  the file as it is, when it fits one code
#
# A packed code holds LOOKOUTQR1:<id>:<part>/<parts>:<data>. The data of all parts, joined in
# order, is the Base45 (RFC 9285) of the gzip of the file; the id is the first 8 hexadecimal
# digits, in capitals, of its SHA-256. QR_PART_CHARS sets how many characters of data a code
# carries at most (2000; 4264 fills the largest code there is).
#
# The pictures hold the credentials of the file: delete them once scanned.
set -euo pipefail

plain=false
if [ "${1:-}" = "--plain" ]; then
  plain=true
  shift
fi
if [ $# -lt 1 ] || [ ! -r "$1" ]; then
  echo "usage: $0 [--plain] <kubeconfig or talosconfig> [directory]" >&2
  exit 2
fi
command -v qrencode > /dev/null || { echo "qrencode is not installed" >&2; exit 1; }

file=$1
out=${2:-build/qr}
size=${QR_PART_CHARS:-2000}
name=$(basename "$file")
name=${name%.*}
umask 077
mkdir -p "$out"

if $plain; then
  bytes=$(wc -c < "$file")
  if [ "$bytes" -gt 2953 ]; then
    echo "$file is $bytes bytes: one code holds 2953 at most. Leave --plain out to spread it over several." >&2
    exit 1
  fi
  qrencode -8 -l L -s 6 -m 4 -o "$out/$name.png" < "$file"
  echo "$out/$name.png"
  exit 0
fi

id=$(sha256sum < "$file" | cut -c1-8 | tr a-f A-F)
data=$(
  gzip -9nc "$file" | od -An -v -tu1 | awk '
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
count=$(((${#data} + size - 1) / size))
each=$(((${#data} + count - 1) / count))
for ((i = 1; i <= count; i++)); do
  picture=$(printf '%s/%s-%02d-of-%02d.png' "$out" "$name" "$i" "$count")
  printf '%s' "LOOKOUTQR1:$id:$i/$count:${data:(i - 1) * each:each}" | qrencode -l L -s 6 -m 4 -o "$picture"
  echo "$picture"
done
