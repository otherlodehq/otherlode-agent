#!/usr/bin/env bash
# Writes needed=false to $GITHUB_OUTPUT when every path changed since the
# base is docs, and needed=true otherwise.
#
# The base is a pull request's merge base, or for a push to master the head
# of its last successful gradle.yml run. A run that finds no base needs the
# build. A push to a release/ branch always needs it.
#
# It needs a full clone, and GH_TOKEN with actions: read for a push.
set -euo pipefail

docs='^(docs|\.claude)/|^(benchmark-overhead/)?[^/]+\.md$'

needed() {
  echo "needed=$1" >>"$GITHUB_OUTPUT"
  echo "build-needed: needed=$1 ($2)"
  exit 0
}

# In a called workflow this names the caller, such as a release.
[[ $GITHUB_WORKFLOW_REF == */.github/workflows/gradle.yml@* ]] || needed true "called by $GITHUB_WORKFLOW_REF"

[[ ${GITHUB_REF-} != refs/heads/release/* ]] || needed true "a release branch"

base=
case "$GITHUB_EVENT_NAME" in
  pull_request)
    base=$(git merge-base "$PR_BASE_SHA" HEAD) || true
    ;;
  push)
    base=$(gh api "repos/$GITHUB_REPOSITORY/actions/workflows/gradle.yml/runs?branch=master&event=push&status=success&per_page=1" \
      --jq '.workflow_runs[0].head_sha // empty') || true
    ;;
esac
# gh prints an error body to stdout, so anything but a sha counts as none.
[[ $base =~ ^[0-9a-f]{40}$ ]] || needed true "no base for a $GITHUB_EVENT_NAME run"
git merge-base --is-ancestor "$base" HEAD 2>/dev/null ||
  needed true "base $base is not an ancestor of HEAD"

# --no-renames also lists a moved file's old path.
changed=$(git diff -z --no-renames --name-only "$base" HEAD | tr '\0' '\n')
other=$(grep -vE -- "$docs" <<<"$changed" | sed '/^$/d' || true)
[ -z "$other" ] || needed true "$(head -n 1 <<<"$other") changed since $base"
needed false "only docs changed since $base"
