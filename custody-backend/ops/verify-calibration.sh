#!/usr/bin/env bash
set -euo pipefail
unset CUSTODY_CALIBRATION_INPUT
if [[ $# == 1 && "$1" == /* && -f "$1" && ! -L "$1" ]]; then
  export CUSTODY_CALIBRATION_INPUT="$1"
elif [[ $# != 0 ]]; then
  echo 'Usage: verify-calibration.sh [/absolute/anonymized.csv]' >&2
  exit 2
fi
cd "$(dirname "$0")/.."
mvn -o -B -q -Dtest=CalibrationDrill test
