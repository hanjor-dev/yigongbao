#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
umask 077
cd -- "$(dirname -- "$0")"
mode=${1:-}
action=${2:-}
db=${3:-}
[[ $mode == init || $mode == upgrade ]] && [[ $action == plan || $action == apply ]] && [[ $db =~ ^[a-zA-Z0-9_]+$ ]] || exit 2
shopt -s nullglob
files=([0-9][0-9]_*.sql)
(( ${#files[@]} )) || exit 1
previous=-1
for file in "${files[@]}"; do
  [[ -s $file && ! -L $file && $file =~ ^[0-9]{2}_[A-Za-z0-9._-]+\.sql$ ]] || exit 1
  number=$((10#${file:0:2}))
  if [[ $mode == init ]]; then
    (( number == previous + 1 )) || { echo "Missing or duplicate number before $file" >&2; exit 1; }
  else
    (( number > 0 && number > previous )) || { echo "Snapshot or duplicate in upgrade: $file" >&2; exit 1; }
  fi
  previous=$number
done
# Compare the complete ordered list, including names, against the build machine.
sha256sum -b -- "${files[@]}" | diff -u SHA256SUMS -
cat SHA256SUMS
[[ $action == apply ]] || exit 0
mysql_cmd=(mysql --protocol=SOCKET --binary-mode --default-character-set=utf8mb4 -u root -D "$db")
[[ $mode != upgrade ]] || mysql_cmd+=(-p)
"${mysql_cmd[@]}" -e 'SELECT DATABASE(), @@hostname, @@port, VERSION();'
if [[ $mode == init ]]; then
  count=$("${mysql_cmd[@]}" -Nse 'SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE();')
  [[ $count == 0 ]] || { echo 'Initialization requires an empty database' >&2; exit 1; }
fi
mkdir -m 0700 migration-run || { echo 'Execution record exists; inspect before proceeding' >&2; exit 1; }
for file in "${files[@]}"; do
  printf 'START\t%s\t%s\n' "$(date -Is)" "$file" >> migration-run/status.tsv
  if "${mysql_cmd[@]}" < "$file" > "migration-run/$file.log" 2>&1; then
    printf 'OK\t%s\t%s\n' "$(date -Is)" "$file" >> migration-run/status.tsv
    echo "OK $file"
  else
    printf 'FAIL\t%s\t%s\n' "$(date -Is)" "$file" >> migration-run/status.tsv
    echo "Stopped at $file; inspect migration-run/$file.log" >&2
    exit 1
  fi
done
