#!/usr/bin/env bash
# Checks that a commit's tests passed on GitHub Actions.
#
#   scripts/github-tests.sh OWNER/REPO WORKFLOW_FILE SHA JOB...
#
# Exits 0 when one run of the workflow at exactly SHA ended with every
# named JOB in success, 2 while a run is not finished, 3 when GitHub gave no
# usable answer, and 1 otherwise. A run for a pull request does not count,
# since it tests a merge of the commit, and nor does a skipped job.
# GITHUB_TOKEN is optional and raises GitHub's request limit.
set -euo pipefail

[ $# -ge 4 ] || { echo "usage: $0 OWNER/REPO WORKFLOW_FILE SHA JOB..." >&2; exit 1; }
repo=$1 workflow=$2 sha=$3
shift 3
wanted=$(printf '%s\n' "$@")
[[ $sha =~ ^[0-9a-f]{40}$ ]] || { echo "github-tests: $sha is not a full commit id" >&2; exit 1; }

get() { # path
  local auth=() body
  [ -z "${GITHUB_TOKEN:-}" ] || auth=(-H "Authorization: Bearer $GITHUB_TOKEN")
  if ! body=$(curl --fail --silent --show-error --location --max-time 30 --retry 4 --retry-delay 5 --retry-all-errors \
    -H 'Accept: application/vnd.github+json' ${auth[@]+"${auth[@]}"} "https://api.github.com/repos/$repo/$1"); then
    echo "github-tests: GitHub did not answer for $1" >&2
    exit 3
  fi
  printf '%s' "$body"
}

query() { # json filter [jq arg...]
  local json=$1 filter=$2
  shift 2
  jq -r "$@" "$filter" <<<"$json" || { echo "github-tests: GitHub's answer could not be read" >&2; exit 3; }
}

runs=$(get "actions/workflows/$workflow/runs?head_sha=$sha&per_page=100") || exit
ids=$(query "$runs" '.workflow_runs[]
  | select(.head_sha == $sha and .head_repository.full_name == $repo)
  | select(.event == "push" or .event == "workflow_dispatch")
  | "\(.id) \(.status)"' --arg sha "$sha" --arg repo "$repo") || exit

pending=0
while read -r id status; do
  [ -n "$id" ] || continue
  url="https://github.com/$repo/actions/runs/$id"
  if [ "$status" != completed ]; then
    echo "github-tests: $url is $status"
    pending=1
    continue
  fi
  jobs=$(get "actions/runs/$id/jobs?filter=latest&per_page=100") || exit
  missing=$(query "$jobs" '[.jobs[] | select(.conclusion == "success") | .name] as $passed
    | ($wanted | split("\n")) - $passed | .[]' --arg wanted "$wanted") || exit
  if [ -z "$missing" ]; then
    echo "github-tests: $sha passed in $url"
    exit 0
  fi
  echo "github-tests: $url did not pass these jobs:"
  sed 's/^/  /' <<<"$missing"
done <<<"$ids"

[ "$pending" = 0 ] || exit 2
echo "github-tests: no run of $workflow at $sha passed"
exit 1
