#!/usr/bin/env bash
# Shows a kubeconfig, a talosconfig or an AWS config as the QR codes Lookout
# scans.
#
#   lookout-qr.sh                      a menu: a context, all of them, the talosconfig,
#                                      the AWS config (Enter takes the current context)
#   lookout-qr.sh -c <context>         that context, no menu
#   lookout-qr.sh -a                   every context of the kubeconfig
#   lookout-qr.sh -w                   the AWS config, its access keys left out
#   lookout-qr.sh -W                   the AWS config and the credentials file
#   lookout-qr.sh <file>               a file as it is (a talosconfig, a kubeconfig)
#   lookout-qr.sh -o <dir> ...         SVG files in <dir> instead of the terminal
#   lookout-qr.sh -s <chars> ...       at most <chars> characters of data per code
#
# Contexts are read with `kubectl config view --minify --flatten`, so certificate
# files are inlined and other contexts left out. The file is gzipped, written
# in Base45 (RFC 9285) and cut into codes holding
# LOOKOUTQR1:<id>:<part>/<parts>:<data>, where <id> is the first 8 hexadecimal
# digits, in capitals, of the file's SHA-256. In a terminal the codes are as
# large as the window allows; Enter shows the next one and the screen is
# cleared at the end. Needs only bash, awk, gzip and od (kubectl for contexts):
# the QR codes are drawn by the awk program below.
#
# The AWS config is $AWS_CONFIG_FILE or ~/.aws/config, the credentials file
# $AWS_SHARED_CREDENTIALS_FILE or ~/.aws/credentials. The credentials file goes
# only with -W or its menu entry, after a line #lookout:aws-credentials; else
# the access keys a config file may hold are left out.
#
# A code is the credential itself for anyone who photographs it.
set -euo pipefail

usage() {
  echo "usage: lookout-qr.sh [-c context | -a | -w | -W | file] [-o dir] [-s chars]" >&2
  exit 2
}

# Draws one QR code (ISO/IEC 18004, alphanumeric mode, error correction level
# L, the smallest version that fits, the mask of lowest penalty) from the text
# on its input. out=term draws it with half blocks, light modules white on
# black, two rows of modules per line; out=svg as an SVG picture; out=size
# prints only its width in modules.
QR_AWK=$(
  cat << 'AWK'
function bxor(a, b,   r, p) {
  r = 0; p = 1
  while (a > 0 || b > 0) { if (a % 2 != b % 2) r += p; a = int(a / 2); b = int(b / 2); p *= 2 }
  return r
}
function gmul(a, b) { return (a == 0 || b == 0) ? 0 : EXP[(LOG[a] + LOG[b]) % 255] }
function bit(v, i) { return int(v / 2 ^ i) % 2 }
function put(v, n,   i) { for (i = n - 1; i >= 0; i--) B[nb++] = bit(v, i) }
function setf(x, y, d) { M[y, x] = d; F[y, x] = 1 }
function absv(v) { return v < 0 ? -v : v }
function rawmods(v,   r, na) {
  r = (16 * v + 128) * v + 64
  if (v >= 2) { na = int(v / 7) + 2; r -= (25 * na - 10) * na - 55; if (v >= 7) r -= 36 }
  return r
}
function finder(cx, cy,   dx, dy, d, x, y) {
  for (dy = -4; dy <= 4; dy++) for (dx = -4; dx <= 4; dx++) {
    d = absv(dx); if (absv(dy) > d) d = absv(dy)
    x = cx + dx; y = cy + dy
    if (x >= 0 && x < N && y >= 0 && y < N) setf(x, y, d != 2 && d != 4)
  }
}
function align(cx, cy,   dx, dy, d) {
  for (dy = -2; dy <= 2; dy++) for (dx = -2; dx <= 2; dx++) {
    d = absv(dx); if (absv(dy) > d) d = absv(dy)
    setf(cx + dx, cy + dy, d != 1)
  }
}
function format(mask,   data, rem, i, bits) {
  data = 8 + mask
  rem = data
  for (i = 0; i < 10; i++) rem = bxor(rem * 2, int(rem / 512) * 1335)
  bits = bxor(data * 1024 + rem, 21522)
  for (i = 0; i <= 5; i++) setf(8, i, bit(bits, i))
  setf(8, 7, bit(bits, 6)); setf(8, 8, bit(bits, 7)); setf(7, 8, bit(bits, 8))
  for (i = 9; i < 15; i++) setf(14 - i, 8, bit(bits, i))
  for (i = 0; i < 8; i++) setf(N - 1 - i, 8, bit(bits, i))
  for (i = 8; i < 15; i++) setf(8, N - 15 + i, bit(bits, i))
  setf(8, N - 8, 1)
}
function version(   rem, i, bits, a, b, v) {
  rem = V
  for (i = 0; i < 12; i++) rem = bxor(rem * 2, int(rem / 2048) * 7973)
  bits = V * 4096 + rem
  for (i = 0; i < 18; i++) { v = bit(bits, i); a = N - 11 + i % 3; b = int(i / 3); setf(a, b, v); setf(b, a, v) }
}
function masked(k, x, y) {
  if (k == 0) return (x + y) % 2 == 0
  if (k == 1) return y % 2 == 0
  if (k == 2) return x % 3 == 0
  if (k == 3) return (x + y) % 3 == 0
  if (k == 4) return (int(x / 3) + int(y / 2)) % 2 == 0
  if (k == 5) return x * y % 2 + x * y % 3 == 0
  if (k == 6) return (x * y % 2 + x * y % 3) % 2 == 0
  return ((x + y) % 2 + x * y % 3) % 2 == 0
}
function domask(k,   x, y) {
  for (y = 0; y < N; y++) for (x = 0; x < N; x++) if (!F[y, x] && masked(k, x, y)) M[y, x] = 1 - M[y, x]
}
function hadd(run,   k) {
  if (H[0] == 0) run += N
  for (k = 6; k > 0; k--) H[k] = H[k - 1]
  H[0] = run
}
function hcount(   n, core) {
  n = H[1]
  core = n > 0 && H[2] == n && H[3] == n * 3 && H[4] == n && H[5] == n
  return (core && H[0] >= n * 4 && H[6] >= n) + (core && H[6] >= n * 4 && H[0] >= n)
}
function hend(color, run) {
  if (color) { hadd(run); run = 0 }
  hadd(run + N)
  return hcount()
}
function line(a, b, vertical,   s, c, run, k, m) {
  s = 0; c = 0; run = 0
  for (k = 0; k < 7; k++) H[k] = 0
  for (b = 0; b < N; b++) {
    m = vertical ? M[b, a] : M[a, b]
    if (m == c) { run++; if (run == 5) s += 3; else if (run > 5) s++ }
    else { hadd(run); if (!c) s += hcount() * 40; c = m; run = 1 }
  }
  return s + hend(c, run) * 40
}
function penalty(   s, x, y, c, dark, t) {
  s = 0
  for (y = 0; y < N; y++) s += line(y, 0, 0) + line(y, 0, 1)
  for (y = 0; y < N - 1; y++) for (x = 0; x < N - 1; x++) {
    c = M[y, x]
    if (c == M[y, x + 1] && c == M[y + 1, x] && c == M[y + 1, x + 1]) s += 3
  }
  dark = 0
  for (y = 0; y < N; y++) for (x = 0; x < N; x++) dark += M[y, x]
  t = N * N
  return s + (int((absv(dark * 20 - t * 10) + t - 1) / t) - 1) * 10
}
function light(x, y) { return (x < 0 || y < 0 || x >= N || y >= N) ? 1 : !M[y, x] }
BEGIN {
  split("7 10 15 20 26 18 20 24 30 18 20 24 26 30 22 24 28 30 28 28 28 28 30 30 26 28 30 30 30 30 30 30 30 30 30 30 30 30 30 30", ECC, " ")
  split("1 1 1 1 1 2 2 2 2 4 4 4 4 4 6 6 6 6 7 8 8 9 9 10 12 12 12 13 14 15 16 17 18 19 19 20 21 22 24 25", NB, " ")
  A = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"
  EXP[0] = 1
  for (i = 1; i < 255; i++) { v = EXP[i - 1] * 2; if (v >= 256) v = bxor(v, 285); EXP[i] = v }
  for (i = 0; i < 255; i++) LOG[EXP[i]] = i
}
{ text = text $0 }
END {
  L = length(text)
  for (i = 1; i <= L; i++) if (!index(A, substr(text, i, 1))) { print "not a QR alphanumeric character: " substr(text, i, 1) > "/dev/stderr"; exit 1 }
  for (V = 1; V <= 40; V++) {
    cc = V < 10 ? 9 : V < 27 ? 11 : 13
    cap = (int(rawmods(V) / 8) - ECC[V] * NB[V]) * 8
    if (4 + cc + 11 * int(L / 2) + 6 * (L % 2) <= cap) break
  }
  if (V > 40) { print "too long for one QR code: " L " characters" > "/dev/stderr"; exit 1 }
  N = V * 4 + 17
  if (out == "size") { print N; exit 0 }

  nb = 0
  put(2, 4); put(L, cc)
  for (i = 1; i + 1 <= L; i += 2) put(45 * (index(A, substr(text, i, 1)) - 1) + index(A, substr(text, i + 1, 1)) - 1, 11)
  if (L % 2) put(index(A, substr(text, L, 1)) - 1, 6)
  t = cap - nb; if (t > 4) t = 4
  for (i = 0; i < t; i++) B[nb++] = 0
  while (nb % 8) B[nb++] = 0
  nd = nb / 8
  for (i = 0; i < nd; i++) { v = 0; for (j = 0; j < 8; j++) v = v * 2 + B[i * 8 + j]; D[i] = v }
  for (p = 0; nd < cap / 8; p++) D[nd++] = p % 2 ? 17 : 236

  nblk = NB[V]; ecl = ECC[V]; raw = int(rawmods(V) / 8)
  nshort = nblk - raw % nblk; slen = int(raw / nblk)
  for (j = 0; j < ecl; j++) G[j] = 0
  G[ecl - 1] = 1; root = 1
  for (i = 0; i < ecl; i++) {
    for (j = 0; j < ecl; j++) { G[j] = gmul(G[j], root); if (j + 1 < ecl) G[j] = bxor(G[j], G[j + 1]) }
    root = gmul(root, 2)
  }
  k = 0
  for (b = 0; b < nblk; b++) {
    DL[b] = slen - ecl + (b < nshort ? 0 : 1)
    for (j = 0; j < DL[b]; j++) BD[b, j] = D[k++]
    for (j = 0; j < ecl; j++) R[j] = 0
    for (j = 0; j < DL[b]; j++) {
      f = bxor(BD[b, j], R[0])
      for (m = 0; m < ecl - 1; m++) R[m] = R[m + 1]
      R[ecl - 1] = 0
      if (f) for (m = 0; m < ecl; m++) R[m] = bxor(R[m], gmul(G[m], f))
    }
    for (j = 0; j < ecl; j++) BE[b, j] = R[j]
  }
  nc = 0
  for (j = 0; j <= slen - ecl; j++) for (b = 0; b < nblk; b++) if (j < DL[b]) C[nc++] = BD[b, j]
  for (j = 0; j < ecl; j++) for (b = 0; b < nblk; b++) C[nc++] = BE[b, j]

  for (y = 0; y < N; y++) for (x = 0; x < N; x++) { M[y, x] = 0; F[y, x] = 0 }
  for (i = 0; i < N; i++) { setf(6, i, i % 2 == 0); setf(i, 6, i % 2 == 0) }
  finder(3, 3); finder(N - 4, 3); finder(3, N - 4)
  if (V > 1) {
    na = int(V / 7) + 2
    step = int((V * 8 + na * 3 + 5) / (na * 4 - 4)) * 2
    AP[0] = 6; p = N - 7
    for (i = na - 1; i >= 1; i--) { AP[i] = p; p -= step }
    for (i = 0; i < na; i++) for (j = 0; j < na; j++)
      if (!((i == 0 && j == 0) || (i == 0 && j == na - 1) || (i == na - 1 && j == 0))) align(AP[i], AP[j])
  }
  format(0)
  if (V >= 7) version()
  i = 0
  for (right = N - 1; right >= 1; right -= 2) {
    if (right == 6) right = 5
    for (vert = 0; vert < N; vert++) for (j = 0; j < 2; j++) {
      x = right - j
      y = int((right + 1) / 2) % 2 == 0 ? N - 1 - vert : vert
      if (!F[y, x] && i < nc * 8) { M[y, x] = bit(C[int(i / 8)], 7 - i % 8); i++ }
    }
  }
  best = 0; bs = -1
  for (k = 0; k < 8; k++) {
    domask(k); format(k); s = penalty(); domask(k)
    if (bs < 0 || s < bs) { best = k; bs = s }
  }
  domask(best); format(best)

  if (out == "svg") {
    S = N + 8
    printf "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 %d %d\" width=\"%d\" height=\"%d\" shape-rendering=\"crispEdges\">", S, S, S * 8, S * 8
    printf "<rect width=\"%d\" height=\"%d\" fill=\"#fff\"/><path fill=\"#000\" d=\"", S, S
    for (y = 0; y < N; y++) for (x = 0; x < N; x++) if (M[y, x]) printf "M%d %dh1v1h-1z", x + 4, y + 4
    print "\"/></svg>"
    exit 0
  }
  esc = sprintf("%c", 27)
  for (y = -2; y < N + 2; y += 2) {
    s = esc "[40;97m"
    for (x = -2; x < N + 2; x++) {
      a = light(x, y); b = light(x, y + 1)
      s = s (a && b ? "█" : a ? "▀" : b ? "▄" : " ")
    }
    print s esc "[0m"
  }
}
AWK
)

context="" all=false out="" size="" file="" aws=""
awsconfig=${AWS_CONFIG_FILE:-$HOME/.aws/config}
awskeys=${AWS_SHARED_CREDENTIALS_FILE:-$HOME/.aws/credentials}
while [ $# -gt 0 ]; do
  case $1 in
    -c) [ $# -ge 2 ] || usage; context=$2; shift 2 ;;
    -a) all=true; shift ;;
    -w) aws=config; shift ;;
    -W) aws=keys; shift ;;
    -o) [ $# -ge 2 ] || usage; out=$2; shift 2 ;;
    -s) [ $# -ge 2 ] || usage; size=$2; shift 2 ;;
    -*) usage ;;
    *) file=$1; shift ;;
  esac
done

# With nothing named and a terminal to ask in, a menu of what can go to the
# device: the kubeconfig's contexts, all of them, the talosconfig and the AWS
# config, with or without the access keys of the credentials file. It reads
# the answer from the terminal itself, since piped into bash stdin is the script.
if [ -z "$context$file$aws" ] && ! $all && [ -t 1 ] && { : < /dev/tty; } 2> /dev/null; then
  names=() kinds=() current=""
  if command -v kubectl > /dev/null; then
    current=$(kubectl config current-context 2> /dev/null || true)
    while IFS= read -r name; do
      [ -n "$name" ] && names+=("$name") && kinds+=(context)
    done < <(kubectl config get-contexts -o name 2> /dev/null || true)
    [ "${#names[@]}" -gt 1 ] && names+=("All ${#names[@]} contexts") && kinds+=(all)
  fi
  talos=${TALOSCONFIG:-$HOME/.talos/config}
  [ -r "$talos" ] && names+=("Talosconfig $talos") && kinds+=(talos)
  if [ -r "$awsconfig" ]; then
    names+=("AWS config $awsconfig, without access keys") && kinds+=(aws)
    [ -r "$awskeys" ] && names+=("AWS config and access keys of $awskeys") && kinds+=(awskeys)
  fi
  if [ "${#names[@]}" -gt 1 ]; then
    pick=1
    for ((i = 0; i < ${#names[@]}; i++)); do [ "${kinds[i]}" = context ] && [ "${names[i]}" = "$current" ] && pick=$((i + 1)); done
    echo "What should go to the device?"
    for ((i = 0; i < ${#names[@]}; i++)); do
      mark=""; [ $((i + 1)) = "$pick" ] && [ "${kinds[i]}" = context ] && mark="  (current)"
      printf '  %d) %s%s\n' $((i + 1)) "${names[i]}" "$mark"
    done
    printf 'Enter = %d, or a number: ' "$pick"
    read -r answer < /dev/tty || answer=""
    [ -z "$answer" ] && answer=$pick
    case $answer in *[!0-9]* | 0) echo "not in the list: $answer" >&2; exit 2 ;; esac
    [ "$answer" -le "${#names[@]}" ] || { echo "not in the list: $answer" >&2; exit 2; }
    case ${kinds[answer - 1]} in
      context) context=${names[answer - 1]} ;;
      all) all=true ;;
      talos) file=$talos ;;
      aws) aws=config ;;
      awskeys) aws=keys ;;
    esac
  fi
fi

umask 077
config=$(mktemp)
trap 'rm -f "$config"' EXIT
if [ -n "$aws" ]; then
  [ -r "$awsconfig" ] || { echo "no AWS config at $awsconfig" >&2; exit 1; }
  if [ "$aws" = keys ]; then
    [ -r "$awskeys" ] || { echo "no AWS credentials file at $awskeys" >&2; exit 1; }
    { cat -- "$awsconfig"; printf '\n#lookout:aws-credentials\n'; cat -- "$awskeys"; } > "$config"
  else
    # Keys are case-insensitive in these files, as in Python's configparser.
    awk '{ l = tolower($0) } l !~ /^[ \t]*(aws_access_key_id|aws_secret_access_key|aws_session_token)[ \t]*[=:]/' "$awsconfig" > "$config"
  fi
elif [ -n "$file" ]; then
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

terminal=false hint=""
[ -z "$out" ] && [ -t 1 ] && terminal=true
# In a terminal, the most data per code whose picture fits the window: a code
# N modules wide takes N + 4 columns and (N + 4) / 2 lines. Otherwise 2000
# characters a code; 4264 fills the largest QR code.
if [ -z "$size" ]; then
  size=2000
  hint=""
  if $terminal; then
    # stty reads the window from the terminal itself: piped into bash, stdin is the script.
    read -r lines cols < <(stty size < /dev/tty 2> /dev/null || echo 24 80)
    size=500 hint=" The window is too small for these codes: enlarge it or zoom out, then start again."
    for s in 2000 1500 1000 700; do
      n=$(printf "%$((s + 26))s" | tr ' ' A | awk -v out=size "$QR_AWK")
      if [ $((n + 4)) -le "$cols" ] && [ $(((n + 5) / 2)) -le $((lines - 1)) ]; then
        size=$s hint=""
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
    picture=$(printf '%s/lookout-%s-%02d-of-%02d.svg' "$out" "$id" "$i" "$count")
    printf '%s' "$part" | awk -v out=svg "$QR_AWK" > "$picture"
    echo "$picture"
  elif $terminal; then
    wipe
    printf '%s' "$part" | awk -v out=term "$QR_AWK"
    if [ "$i" -lt "$count" ]; then
      printf 'Code %d of %d.%s Enter: next one. ' "$i" "$count" "$hint"
    else
      printf 'Code %d of %d. Enter: clear the screen. ' "$i" "$count"
    fi
    read -r _ < /dev/tty
  else
    printf 'Code %d of %d\n' "$i" "$count"
    printf '%s' "$part" | awk -v out=term "$QR_AWK"
  fi
done
if $terminal; then wipe; fi
