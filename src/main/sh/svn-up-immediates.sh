#!/usr/bin/env bash
set -euo pipefail

parent_dir=${1:-.}
if [[ ! -d "$parent_dir" ]]; then
  printf 'Not a directory: %s\n' "$parent_dir" >&2
  exit 1
fi

shopt -s dotglob nullglob
for dir in "$parent_dir"/*; do
  [[ -d "$dir" ]] || continue
  printf 'Updating %s\n' "$dir"
  (cd -- "$dir" && svn up . --set-depth=immediates)
done
