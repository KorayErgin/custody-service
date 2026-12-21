#!/usr/bin/env bash
set -euo pipefail
[[ $# == 1 && "$1" == /* && -d "$1" ]] || { echo "Usage: verify-samples.sh /absolute/anonymized/fixtures" >&2; exit 2; }
export CUSTODY_REPLAY_DIRECTORY="$1"
cd "$(dirname "$0")/.."
mvn -o -B -q -Dtest=SampleReplayDrill test
