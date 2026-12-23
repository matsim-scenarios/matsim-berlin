#!/usr/bin/env bash
set -euo pipefail

usage() {
    echo "Usage: $0 [search-directory] [summary-csv] [local-summary-csv] [distance-summary-csv] [income-summary-csv] [distance-income-summary-csv]" >&2
    exit 2
}

[[ $# -le 6 ]] || usage

search_dir=${1:-.}
summary_csv=${2:-"$search_dir/summary_overall_bicycle_speed_elasticities.csv"}
local_summary_csv=${3:-"$search_dir/summary_overall_local_bicycle_speed_elasticities.csv"}
distance_summary_csv=${4:-"$search_dir/summary_bicycle_speed_elasticity_by_distance_bin.csv"}
income_summary_csv=${5:-"$search_dir/summary_bicycle_speed_elasticity_by_income_decile.csv"}
distance_income_summary_csv=${6:-"$search_dir/summary_bicycle_speed_elasticity_by_distance_and_income_decile.csv"}

if [[ ! -d $search_dir ]]; then
    echo "Error: not a directory: $search_dir" >&2
    exit 1
fi

summary_outputs=(
    "$summary_csv"
    "$local_summary_csv"
    "$distance_summary_csv"
    "$income_summary_csv"
    "$distance_income_summary_csv"
)
for ((i = 0; i < ${#summary_outputs[@]}; i++)); do
    for ((j = i + 1; j < ${#summary_outputs[@]}; j++)); do
        if [[ ${summary_outputs[i]} == "${summary_outputs[j]}" ]]; then
            echo "Error: summary output paths must be different" >&2
            exit 1
        fi
    done
done

summarize_files() {
    local label=$1 output=$2 tmp_prefix=$3
    shift 3
    local -a files=("$@")

    if (( ${#files[@]} == 0 )); then
        echo "No $label CSV files found; skipping $output" >&2
        return 0
    fi

    local header='' file file_header summary_dir tmp_file
    for file in "${files[@]}"; do
        if [[ ! -r $file ]]; then
            echo "Error: cannot read $file" >&2
            return 1
        fi

        file_header=''
        IFS= read -r file_header < "$file" || [[ -n $file_header ]]
        # Treat CRLF and LF files as having the same header.
        file_header=${file_header%$'\r'}

        if [[ -z $header ]]; then
            header=$file_header
            if [[ -z $header ]]; then
                echo "Error: empty CSV header in $file" >&2
                return 1
            fi
        elif [[ $file_header != "$header" ]]; then
            echo "Error: CSV header mismatch in $file" >&2
            return 1
        fi
    done

    summary_dir=$(dirname -- "$output")
    mkdir -p "$summary_dir"
    tmp_file=$(mktemp "$summary_dir/.${tmp_prefix}.XXXXXX")
    trap 'rm -f -- "$tmp_file"' RETURN

    printf '%s\n' "$header" > "$tmp_file"
    for file in "${files[@]}"; do
        # Skip each source header and append its data rows.
        tail -n +2 -- "$file" >> "$tmp_file"
    done

    mv -f -- "$tmp_file" "$output"
    trap - RETURN
    echo "Wrote ${#files[@]} files to $output"
}

all_files=()
local_files=()
distance_files=()
income_files=()
distance_income_files=()
while IFS= read -r -d '' file; do
    filename=$(basename -- "$file")
    if [[ $filename == overall_bicycle_speed_elasticity*_all_speed_factors_local_elasticities.csv* \
        && $filename == *local_elasticities* ]]; then
        local_files+=("$file")
    elif [[ $filename == overall_bicycle_speed_elasticity*_all_speed_factors.csv* \
        && $filename != *local_elasticities* ]]; then
        all_files+=("$file")
    elif [[ $filename == bicycle_speed_elasticity_by_distance_bin_*_all_speed_factors.csv* ]]; then
        distance_files+=("$file")
    elif [[ $filename == bicycle_speed_elasticity_by_income_decile_*_all_speed_factors.csv* ]]; then
        income_files+=("$file")
    elif [[ $filename == bicycle_speed_elasticity_by_distance_and_income_decile_*_all_speed_factors.csv* ]]; then
        distance_income_files+=("$file")
    fi
done < <(find "$search_dir" -type f -name '*all_speed_factors*.csv*' -print0)

if (( ${#all_files[@]} == 0 && ${#local_files[@]} == 0 \
    && ${#distance_files[@]} == 0 && ${#income_files[@]} == 0 \
    && ${#distance_income_files[@]} == 0 )); then
    echo "Error: no matching bicycle speed-factor CSV files found under $search_dir" >&2
    exit 1
fi

summarize_files "overall speed-factor" "$summary_csv" summary_all_speed_factors "${all_files[@]}"
summarize_files "local-elasticities" "$local_summary_csv" summary_all_speed_factors_local_elasticities "${local_files[@]}"
summarize_files "distance-bin" "$distance_summary_csv" summary_bicycle_speed_elasticity_by_distance_bin "${distance_files[@]}"
summarize_files "income-decile" "$income_summary_csv" summary_bicycle_speed_elasticity_by_income_decile "${income_files[@]}"
summarize_files "distance-and-income-decile" "$distance_income_summary_csv" summary_bicycle_speed_elasticity_by_distance_and_income_decile "${distance_income_files[@]}"
