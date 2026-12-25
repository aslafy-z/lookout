#!/usr/bin/env bash
# The last changes merged to the branch of HEAD, the newest first, as the list a release manifest carries:
# {"commit": the first 7 characters of the merge, "title": that of its pull request}.
#   dev/changes.sh [count]
set -euo pipefail

# %x1f parts the fields of a commit and %x1e the commits: a title may hold any character that is typed.
git log --first-parent "-${1:-100}" --format='%H%x1f%s%x1f%b%x1e' |
  jq -Rsc '
    split("\u001e") | map(ltrimstr("\n") | select(. != "") | split("\u001f")
      | (.[2] | split("\n")[0] // "") as $body
      | {commit: .[0][0:7], title: (if (.[1] | startswith("Merge pull request ")) and $body != "" then $body else .[1] end)[0:200]})'
