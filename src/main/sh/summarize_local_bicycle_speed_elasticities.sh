#!/usr/bin/env bash
set -euo pipefail

usage() {
    echo "Usage: $0 [search-directory] [summary-csv]" >&2
    exit 2
}

[[ $# -le 2 ]] || usage

search_dir=${1:-.}
summary_csv=${2:-"$search_dir/summary_all_speed_factors_local_elasticities.csv"}

if [[ ! -d $search_dir ]]; then
    echo "Error: not a directory: $search_dir" >&2
    exit 1
fi

# Match only overall speed-factor CSVs whose filenames include
# local_elasticities. The other local elasticity files have different data.
files=()
while IFS= read -r -d '' file; do
    filename=$(basename -- "$file")
    if [[ $filename == overall_bicycle_speed_elasticity*_all_speed_factors_local_elasticities.csv \
        && $filename == *local_elasticities* ]]; then
        files+=("$file")
    fi
done < <(find "$search_dir" -type f -name '*all_speed_factors*local_elasticities*.csv' -print0)

if (( ${#files[@]} == 0 )); then
    echo "Error: no matching overall local-elasticities CSV files found under $search_dir" >&2
    exit 1
fi

header=''
for file in "${files[@]}"; do
    if [[ ! -r $file ]]; then
        echo "Error: cannot read $file" >&2
        exit 1
    fi

    file_header=''
    IFS= read -r file_header < "$file" || [[ -n $file_header ]]
    # Treat CRLF and LF files as having the same header.
    file_header=${file_header%$'\r'}

    if [[ -z $header ]]; then
        header=$file_header
        if [[ -z $header ]]; then
            echo "Error: empty CSV header in $file" >&2
            exit 1
        fi
    elif [[ $file_header != "$header" ]]; then
        echo "Error: CSV header mismatch in $file" >&2
        exit 1
    fi
done

summary_dir=$(dirname -- "$summary_csv")
mkdir -p "$summary_dir"
tmp_file=$(mktemp "$summary_dir/.summary_all_speed_factors_local_elasticities.XXXXXX")
trap 'rm -f -- "$tmp_file"' EXIT

printf '%s\n' "$header" > "$tmp_file"
for file in "${files[@]}"; do
    # Skip each source header and append its data rows.
    tail -n +2 -- "$file" >> "$tmp_file"
done

mv -f -- "$tmp_file" "$summary_csv"
trap - EXIT
echo "Wrote ${#files[@]} files to $summary_csv"
