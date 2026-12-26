#!/usr/bin/env bash
# Tests the release commit on GitHub, on a release/ branch, then pushes master and the vX.Y.Z tag to
# origin and then to the `gitlab` remote, whose pipeline uploads to Central and creates the GitLab release.
# Needs git, gh (signed in, with access to otherlode-server), buf and jq. `--allow-stale-bindings`
# skips the check that the server and the collector carry bindings at least as new as the proto,
# for a schema change nothing reads. `--tests-on-gitlab` skips the GitHub tests, for when GitHub Actions
# is down: set the CI/CD variable TESTS_ON to gitlab there first, so the pipeline runs them.
set -euo pipefail

BSR_MODULE='buf.build/gen/go/otherlode/otherlode/protocolbuffers/go'
BSR_SCHEMA='buf.build/otherlode/otherlode'
SERVER_REPO='otherlodehq/otherlode-server'
COLLECTOR_REPO='otherlodehq/otherlode-collector'
AGENT_REPO='otherlodehq/otherlode-agent'
GITLAB_REPO='otherlodehq/otherlode-agent'

die() {
  echo "release.sh: $*" >&2
  exit 1
}

bsr_pin_from_gomod() {
  local line version
  line=$(grep -F "$BSR_MODULE " | head -n 1) || true
  [ -n "$line" ] || return 1
  version=$(echo "$line" | awk -v m="$BSR_MODULE" '{ for (i = 1; i <= NF; i++) if ($i == m) { print $(i + 1); exit } }')
  [[ "$version" =~ -([0-9]{14})-([0-9a-f]{12}) ]] || return 1
  echo "${BASH_REMATCH[1]} ${BASH_REMATCH[2]}"
}

# Seconds since the epoch for a YYYYMMDDHHMMSS UTC timestamp, on GNU and BSD date alike.
epoch_from_timestamp() {
  local ts=$1
  if date -u -d "${ts:0:4}-${ts:4:2}-${ts:6:2} ${ts:8:2}:${ts:10:2}:${ts:12:2}" +%s 2>/dev/null; then
    return 0
  fi
  date -u -j -f '%Y%m%d%H%M%S' "$ts" +%s
}

gomod_at() { # repo ref
  gh api "repos/$1/contents/go.mod?ref=$2" --jq .content | base64 -d
}

latest_collector_tag() {
  local names tag
  names=$(gh api "repos/$COLLECTOR_REPO/tags" --paginate --jq '.[].name') || die "cannot list the collector's tags through gh"
  tag=$(grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' <<<"$names" | sort -V | tail -n 1) || true
  [ -n "$tag" ] || die "the collector has no vX.Y.Z tag: cut the collector's first release before the agent's"
  gh api "repos/$COLLECTOR_REPO/releases/tags/$tag" --silent || die "cannot find a published GitHub release for the collector's $tag: finish that release first"
  echo "$tag"
}

stale_examples() { # last_version file...
  local last=${1//./\\.}
  shift
  grep -nE "otherlode-(agent|testkit)[-:]$last($|[^0-9.]|\\.($|[^0-9]))" "$@" || [ $? -eq 1 ]
}

test_on_github() { # tag
  local branch="release/$1" sha rc deadline undo
  sha=$(git rev-parse HEAD)
  undo="To undo: git push origin :$branch && git reset --hard origin/master"
  git push --quiet --force origin "HEAD:refs/heads/$branch" ||
    die "cannot push $branch to origin. To undo locally: git reset --hard origin/master"
  echo "Testing ${sha:0:12} on GitHub, which takes about 40 minutes: https://github.com/$AGENT_REPO/actions?query=branch%3A$branch"
  echo "Nothing is tagged until they pass. Leave this checkout alone meanwhile. If this script is interrupted: ${undo#To undo: }"
  deadline=$((SECONDS + ${RELEASE_TEST_TIMEOUT:-7200}))
  while :; do
    sleep "${RELEASE_TEST_POLL:-60}"
    rc=0
    GITHUB_TOKEN=$(gh auth token) scripts/github-tests.sh "$AGENT_REPO" gradle.yml "$sha" \
      "build (tests on JDK 17)" "build (tests on JDK 21)" "build (tests on JDK 25)" \
      "check with JaCoCo on every test JVM" >"$TEST_LOG" 2>&1 || rc=$?
    [ "$rc" -ne 0 ] || break
    # Just after the push GitHub may list no run yet.
    if [ "$rc" -eq 1 ] && grep -q 'did not pass these jobs' "$TEST_LOG"; then
      cat "$TEST_LOG" >&2
      die "the tests failed on GitHub, and nothing is tagged. $undo"
    fi
    if [ "$SECONDS" -ge "$deadline" ]; then
      cat "$TEST_LOG" >&2
      die "GitHub gave no result in time, and nothing is tagged. If GitHub Actions is down, undo, set TESTS_ON to gitlab in GitLab and use --tests-on-gitlab. $undo"
    fi
  done
  cat "$TEST_LOG"
  [ "$(git rev-parse HEAD)" = "$sha" ] && [ "$(git symbolic-ref --short HEAD)" = master ] &&
    [ -z "$(git status --porcelain --untracked-files=no)" ] ||
    die "this checkout changed while the tests ran, and nothing is tagged. Drop the commit ${sha:0:12} from your local master by hand, run git push origin :$branch and start again"
}

check_binding() { # label repo ref newest_commit newest_epoch
  local label=$1 repo=$2 ref=$3 newest=$4 newest_epoch=$5 gomod pin ts commit
  gomod=$(gomod_at "$repo" "$ref") || die "cannot read go.mod of $repo at $ref through gh"
  pin=$(echo "$gomod" | bsr_pin_from_gomod) || die "no BSR bindings requirement in go.mod of $repo at $ref"
  ts=${pin% *}
  commit=${pin#* }
  echo "  $label ($repo at $ref) pins schema commit $commit from $ts UTC"
  if [ "${newest:0:12}" = "$commit" ]; then return 0; fi
  local pin_epoch
  pin_epoch=$(epoch_from_timestamp "$ts") || die "cannot read the time $ts in $label's bindings version"
  [[ "$pin_epoch" =~ ^[0-9]+$ && "$newest_epoch" =~ ^[0-9]+$ ]] || die "cannot compare BSR times for $label"
  if [ "$pin_epoch" -lt "$newest_epoch" ]; then
    die "$label pins bindings older than the schema's newest BSR commit ${newest:0:12}: bump it and wait for its master (or release) to carry them, or pass --allow-stale-bindings if nothing reads the change"
  fi
}

check_bindings() { # last_tag
  local last=$1 label_json commit_json newest created source tag newest_epoch
  if [ -n "$last" ] && git diff --quiet "$last" HEAD -- src/main/proto; then
    echo "Bindings check: no proto change since $last, skipped"
    return 0
  fi
  label_json=$(buf registry module label info "$BSR_SCHEMA:master" --format json) || die "cannot read $BSR_SCHEMA:master through buf"
  newest=$(echo "$label_json" | jq -r .commit)
  commit_json=$(buf registry module commit info "$BSR_SCHEMA:$newest" --format json) || die "cannot read BSR commit $newest through buf"
  created=$(echo "$commit_json" | jq -r .create_time)
  source=$(echo "$commit_json" | jq -r '.source_control_url // ""' | sed -n 's#.*/commit/\([0-9a-f]*\)$#\1#p')
  [ -n "$source" ] || die "BSR commit $newest names no agent commit"
  git cat-file -e "$source^{commit}" 2>/dev/null || die "BSR's master label names agent commit $source, which this clone does not have"
  git diff --quiet "$source" HEAD -- src/main/proto ||
    die "BSR's master label is at agent commit ${source:0:12}, but src/main/proto changed after it: wait for the buf workflow to push the schema"
  # create_time is RFC 3339 UTC with fractional seconds.
  created=$(echo "$created" | sed -E 's/^([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2}):([0-9]{2}).*/\1\2\3\4\5\6/')
  [[ "$created" =~ ^[0-9]{14}$ ]] || die "cannot read the creation time of BSR commit $newest"
  newest_epoch=$(epoch_from_timestamp "$created") || die "cannot convert BSR time $created"
  echo "Bindings check: the schema's newest BSR commit is ${newest:0:12}, from $created UTC (agent ${source:0:12})"
  check_binding 'server' "$SERVER_REPO" master "$newest" "$newest_epoch"
  tag=$(latest_collector_tag) || exit 1
  check_binding 'collector' "$COLLECTOR_REPO" "$tag" "$newest" "$newest_epoch"
}

main() {
  local version='' dry_run=0 allow_stale=0 on_gitlab=0 arg
  for arg in "$@"; do
    case "$arg" in
      --dry-run) dry_run=1 ;;
      --allow-stale-bindings) allow_stale=1 ;;
      --tests-on-gitlab) on_gitlab=1 ;;
      -*) die "unknown option $arg" ;;
      *)
        [ -z "$version" ] || die "more than one version given"
        version=$arg
        ;;
    esac
  done
  [[ "$version" =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]] ||
    die "usage: scripts/release.sh X.Y.Z [--dry-run] [--allow-stale-bindings] [--tests-on-gitlab] (digits only, no leading zeros)"
  local major=${BASH_REMATCH[1]} minor=${BASH_REMATCH[2]} patch=${BASH_REMATCH[3]}
  local tag="v$version" next="$major.$minor.$((patch + 1))-SNAPSHOT"

  cd "$(git rev-parse --show-toplevel)"
  local tool
  for tool in git gh jq curl; do command -v "$tool" >/dev/null || die "$tool is not installed"; done
  if [ "$allow_stale" -eq 0 ]; then command -v buf >/dev/null || die "buf is not installed"; fi
  gh auth status >/dev/null 2>&1 || die "gh is not signed in: run gh auth login"

  [ "$(git rev-parse --abbrev-ref HEAD)" = master ] || die "not on master"
  [ -z "$(git status --porcelain --untracked-files=all)" ] || die "the working tree is not clean (tracked or untracked changes)"
  git fetch --quiet --tags origin
  [ "$(git rev-parse master)" = "$(git rev-parse origin/master)" ] || die "local master differs from origin/master: pull or push first"
  if git rev-parse --quiet --verify "refs/tags/$tag" >/dev/null; then die "tag $tag already exists locally"; fi
  if [ -n "$(git ls-remote --tags origin "refs/tags/$tag")" ]; then die "tag $tag already exists on origin"; fi
  git remote get-url gitlab >/dev/null 2>&1 || die "no git remote named gitlab"
  local gitlab_tag
  gitlab_tag=$(git ls-remote --tags gitlab "refs/tags/$tag") || die "cannot reach the gitlab remote"
  [ -z "$gitlab_tag" ] || die "tag $tag already exists on gitlab"
  git fetch --quiet gitlab master || die "cannot fetch master from the gitlab remote"
  git merge-base --is-ancestor gitlab/master master ||
    die "gitlab's master has commits that local master lacks: reconcile the mirror first"
  local declared last
  declared=$(sed -n 's/^version=//p' gradle.properties)
  [ "$declared" = "$version-SNAPSHOT" ] ||
    die "gradle.properties declares $declared; releasing $version needs $version-SNAPSHOT there first"
  last=$(git tag --list 'v*.*.*' | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -n 1 || true)
  if [ -n "$last" ] && [ "$(printf '%s\n%s\n' "${last#v}" "$version" | sort -V | tail -n 1)" != "$version" ]; then
    die "$version is not above the last release, $last"
  fi

  [ -f CHANGELOG.md ] || die "CHANGELOG.md is missing"
  local section
  section=$(scripts/changelog-section.sh "$version")
  [[ "$section" =~ [^[:space:]] ]] || die "CHANGELOG.md has no non-empty '## [$version]' section"
  local stale
  if [ -n "$last" ]; then
    stale=$(stale_examples "${last#v}" README.md docs/site/*.md) || die "cannot search the docs for old versions"
    [ -z "$stale" ] || die "these examples name ${last#v}; set them to $version first:
$stale"
  fi

  if [ "$allow_stale" -eq 1 ]; then
    echo "WARNING: --allow-stale-bindings given, the server and collector bindings are NOT checked." >&2
  else
    check_bindings "$last"
  fi

  if [ "$dry_run" -eq 1 ]; then
    cat <<EOT
Dry run: no file, commit or tag changed (the fetch updated remote-tracking refs). Without --dry-run this would:
  - commit version=$version in gradle.properties as "Release $version"
$([ "$on_gitlab" -eq 1 ] || echo "  - push that commit to release/$tag on origin, wait for its tests, then delete the branch")
  - tag $tag ("otherlode-agent $version") on that commit
  - commit version=${next} as "Begin ${next%-SNAPSHOT}"
  - git push --atomic origin master $tag
  - git push --atomic gitlab master $tag
EOT
    return 0
  fi

  sed -i.bak -E "s/^version=.*/version=$version/" gradle.properties && rm gradle.properties.bak
  git add gradle.properties
  git commit --quiet -m "Release $version"
  if [ "$on_gitlab" -eq 0 ]; then
    TEST_LOG=$(mktemp)
    trap 'rm -f "$TEST_LOG"' EXIT
    test_on_github "$tag"
  fi
  git tag -a "$tag" -m "otherlode-agent $version"
  sed -i.bak -E "s/^version=.*/version=$next/" gradle.properties && rm gradle.properties.bak
  git add gradle.properties
  git commit --quiet -m "Begin ${next%-SNAPSHOT}"
  if ! git push --atomic origin master "$tag"; then
    local on_origin
    on_origin=$(git ls-remote --tags origin "refs/tags/$tag" 2>/dev/null) ||
      die "the push reported a failure and origin can't be reached, so $tag may be there. Do not reset. When origin answers, run git ls-remote --tags origin $tag: if it prints nothing, undo with git tag -d $tag && git reset --hard origin/master; if it prints the tag, run git push --atomic gitlab master $tag"
    if [ -n "$on_origin" ]; then
      die "the push reported a failure but $tag is on origin, so it went through: run git push --atomic gitlab master $tag, and do not reset"
    fi
    die "the push failed and $tag is not on origin. To undo locally: git tag -d $tag && git reset --hard origin/master"
  fi
  git push --atomic gitlab master "$tag" ||
    die "$tag is on origin, but the push to GitLab failed, so nothing is uploaded yet. Retry: git push --atomic gitlab master $tag (if it is rejected as non-fast-forward, reconcile gitlab's master first). Do not reset"

  if [ "$on_gitlab" -eq 0 ]; then
    git push --quiet origin ":refs/heads/release/$tag" || echo "Delete the branch release/$tag on origin by hand." >&2
  fi

  cat <<EOT

Pushed $tag. The GitLab pipeline runs at:
  https://gitlab.com/$GITLAB_REPO/-/pipelines
It checks the tests, uploads one Central Portal deployment and names it in the upload job's log. While publishing is
USER_MANAGED: publish that deployment on central.sonatype.com, then run the pipeline's central-check job,
which creates the GitLab release once Central serves the jar. The GitHub release comes later, from the
release workflow run by hand on $tag (Actions, Run workflow, Use workflow from: $tag); it uploads nothing.
EOT
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  main "$@"
fi
