#!/usr/bin/env bash
# Publishes the Android APK on the server. Meant to be forced from authorized_keys:
#   command="/path/to/publish-apk.sh",restrict ssh-ed25519 AAAA... deploy
# so the client's request arrives in SSH_ORIGINAL_COMMAND; arguments passed directly ($@) are used otherwise.
#
# Commands:
#   fetch <tag> <filename> <build> <versionName> <sha256>
#        download the APK from the GitHub Release (URL is built here from env, never taken from the client),
#        verify the checksum, replace latest.apk, then update Redis
#   fetch-check <tag> <filename> <sha256>
#        dry run: download and verify, then discard; touches neither latest.apk nor Redis
#   publish <build> <versionName> <sha256>   manual fallback: APK on stdin, same replace flow as fetch
#   check <sha256>                           manual fallback: APK on stdin, verify and discard
#   rollback                                 swap latest.apk with latest.prev.apk and restore Redis
#
# Config: publish-apk.env next to this script (APK_DIR, REDIS_CLI, RELEASE_BASE, GH_PROXY, FETCH_MAX_TIME, CURL).
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${PUBLISH_APK_ENV:-$HERE/publish-apk.env}"
KEY_NAME="android_latest_app_version"
KEY_BUILD="android_latest_version_number"
MAX_BYTES=104857600 # 100 MiB (stdin mode)

die() { echo "publish-apk: $*" >&2; exit 1; }

[[ -r "$ENV_FILE" ]] || die "missing config $ENV_FILE"
# shellcheck disable=SC1090
source "$ENV_FILE"
[[ -n "${APK_DIR:-}" && -d "$APK_DIR" ]] || die "APK_DIR is not a directory"
[[ -n "${REDIS_CLI:-}" ]] || die "REDIS_CLI not set"
read -r -a REDIS <<< "$REDIS_CLI"
read -r -a CURL_CMD <<< "${CURL:-curl}"
FETCH_MAX_TIME="${FETCH_MAX_TIME:-1800}"
LOCK_WAIT="${LOCK_WAIT:-2400}"
PROGRESS_INTERVAL="${PROGRESS_INTERVAL:-30}"
RELEASE_BASE="${RELEASE_BASE:-}"
GH_PROXY="${GH_PROXY:-}"

# --- argument parsing (never eval'ed) ---
if [[ -n "${SSH_ORIGINAL_COMMAND:-}" ]]; then
  read -r -a ARGS <<< "$SSH_ORIGINAL_COMMAND"
else
  ARGS=("$@")
fi
[[ ${#ARGS[@]} -ge 1 ]] || die "no command"
CMD="${ARGS[0]}"

RE_BUILD='^[1-9][0-9]{0,8}$'
RE_NAME='^[0-9]+\.[0-9]+\.[0-9]+$'
RE_SHA='^[0-9a-f]{64}$'
RE_TAG='^v[0-9]+\.[0-9]+\.[0-9]+$'
RE_FILE='^chafenqi-[0-9]+\.[0-9]+\.[0-9]+-[0-9]+-arm64-v8a\.apk$'

TAG=""; FILE=""; BUILD=""; NAME=""; SHA=""
case "$CMD" in
  publish)
    [[ ${#ARGS[@]} -eq 4 ]] || die "usage: publish <build> <versionName> <sha256>"
    BUILD="${ARGS[1]}"; NAME="${ARGS[2]}"; SHA="${ARGS[3]}"
    [[ "$BUILD" =~ $RE_BUILD ]] || die "invalid build"
    [[ "$NAME" =~ $RE_NAME ]] || die "invalid versionName"
    [[ "$SHA" =~ $RE_SHA ]] || die "invalid sha256"
    ;;
  fetch)
    [[ ${#ARGS[@]} -eq 6 ]] || die "usage: fetch <tag> <filename> <build> <versionName> <sha256>"
    TAG="${ARGS[1]}"; FILE="${ARGS[2]}"; BUILD="${ARGS[3]}"; NAME="${ARGS[4]}"; SHA="${ARGS[5]}"
    [[ "$TAG" =~ $RE_TAG ]] || die "invalid tag"
    [[ "$FILE" =~ $RE_FILE ]] || die "invalid filename"
    [[ "$BUILD" =~ $RE_BUILD ]] || die "invalid build"
    [[ "$NAME" =~ $RE_NAME ]] || die "invalid versionName"
    [[ "$SHA" =~ $RE_SHA ]] || die "invalid sha256"
    [[ "$FILE" == "chafenqi-$NAME-$BUILD-arm64-v8a.apk" ]] || die "filename does not match version"
    ;;
  fetch-check)
    [[ ${#ARGS[@]} -eq 4 ]] || die "usage: fetch-check <tag> <filename> <sha256>"
    TAG="${ARGS[1]}"; FILE="${ARGS[2]}"; SHA="${ARGS[3]}"
    [[ "$TAG" =~ $RE_TAG || "$TAG" == "ci-dry-run" ]] || die "invalid tag"
    [[ "$FILE" =~ $RE_FILE ]] || die "invalid filename"
    [[ "$SHA" =~ $RE_SHA ]] || die "invalid sha256"
    ;;
  check)
    [[ ${#ARGS[@]} -eq 2 ]] || die "usage: check <sha256>"
    SHA="${ARGS[1]}"
    [[ "$SHA" =~ $RE_SHA ]] || die "invalid sha256"
    ;;
  rollback)
    [[ ${#ARGS[@]} -eq 1 ]] || die "usage: rollback"
    ;;
  *) die "unknown command" ;;
esac
if [[ "$CMD" == fetch || "$CMD" == fetch-check ]]; then
  [[ "$RELEASE_BASE" =~ ^https://[A-Za-z0-9._/-]+$ ]] || die "RELEASE_BASE not configured"
  [[ -z "$GH_PROXY" || "$GH_PROXY" =~ ^https://[A-Za-z0-9._/-]+/$ ]] || die "GH_PROXY must end with /"
fi

# --- locking: one publish at a time; wait for a previous run (e.g. a CI retry) instead of failing ---
LOCK="$APK_DIR/.publish-apk.lock"
if command -v flock >/dev/null 2>&1; then
  exec 9> "$LOCK"
  flock -w "$LOCK_WAIT" 9 || die "timed out waiting for another publish"
else # fallback for systems without flock (e.g. local tests on macOS)
  waited=0
  until mkdir "$LOCK.d" 2>/dev/null; do
    if (( waited >= LOCK_WAIT * 2 )); then die "timed out waiting for another publish"; fi
    sleep 0.5; waited=$((waited + 1))
  done
  trap 'rmdir "$LOCK.d" 2>/dev/null || true' EXIT
fi

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1
  else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

redis_get() { "${REDIS[@]}" GET "$1"; }
redis_set() { "${REDIS[@]}" SET "$1" "$2" >/dev/null; }

print_state() {
  echo "$KEY_NAME=$(redis_get "$KEY_NAME")"
  echo "$KEY_BUILD=$(redis_get "$KEY_BUILD")"
}

verify_or_remove() { # <file> <expected sha>
  local actual
  actual="$(sha256_of "$1")"
  if [[ "$actual" != "$2" ]]; then
    rm -f "$1"
    die "sha256 mismatch (expected $2, got $actual)"
  fi
}

# If this exact APK is already online (a previous attempt finished, maybe after the client gave up), do not
# back up again (the real previous version would be lost); only fill in Redis if needed. Never reads stdin.
exit_if_already_published() {
  if [[ -f "$APK_DIR/latest.apk" && "$(sha256_of "$APK_DIR/latest.apk")" == "$SHA" ]]; then
    if [[ "$(redis_get "$KEY_NAME")" != "$NAME" || "$(redis_get "$KEY_BUILD")" != "$BUILD" ]]; then
      redis_set "$KEY_NAME" "$NAME"
      redis_set "$KEY_BUILD" "$BUILD"
    fi
    echo "already published $NAME ($BUILD)"
    print_state
    exit 0
  fi
}

# Replace latest.apk with the verified file <tmp>, then (and only then) update Redis.
install_verified() { # <tmp>
  local tmp="$1" old_name old_build
  old_name="$(redis_get "$KEY_NAME")"
  old_build="$(redis_get "$KEY_BUILD")"
  printf '%s\n%s\n' "$old_name" "$old_build" > "$APK_DIR/latest.prev.version.tmp"
  mv "$APK_DIR/latest.prev.version.tmp" "$APK_DIR/latest.prev.version"
  if [[ -f "$APK_DIR/latest.apk" ]]; then # cp follows a symlinked latest.apk
    cp "$APK_DIR/latest.apk" "$APK_DIR/latest.prev.apk.tmp"
    mv "$APK_DIR/latest.prev.apk.tmp" "$APK_DIR/latest.prev.apk"
  fi
  mv "$tmp" "$APK_DIR/latest.apk"            # atomic replace (also replaces a symlink)
  redis_set "$KEY_NAME" "$NAME"               # Redis only after the file is in place
  redis_set "$KEY_BUILD" "$BUILD"
  echo "published $NAME ($BUILD)"
  print_state
}

progress_loop() { # <file>; one line every PROGRESS_INTERVAL seconds keeps the SSH session and CI log alive
  local f="$1" i=0 size
  while :; do
    sleep 1; i=$((i + 1))
    if (( i % PROGRESS_INTERVAL == 0 )); then
      size="$( { wc -c < "$f"; } 2>/dev/null | tr -d ' ' || true)"
      echo "downloading... ${size:-0} bytes, ${i}s"
    fi
  done
}

# Downloads the release asset to <part> (kept on failure so the next attempt resumes). Proxy first, then direct.
download_release_asset() { # <part>
  local part="$1" url rc=1 urls=()
  [[ -n "$GH_PROXY" ]] && urls+=("${GH_PROXY}${RELEASE_BASE}/${TAG}/${FILE}")
  urls+=("${RELEASE_BASE}/${TAG}/${FILE}")
  progress_loop "$part" </dev/null &
  local ppid=$!
  for url in "${urls[@]}"; do
    echo "fetching $url"
    if "${CURL_CMD[@]}" -sS --fail -L --connect-timeout 30 --retry 5 --retry-all-errors --retry-delay 10 \
         -C - --max-time "$FETCH_MAX_TIME" -o "$part" "$url" </dev/null; then
      rc=0; break
    fi
    echo "download failed from $url"
  done
  kill "$ppid" 2>/dev/null || true
  wait "$ppid" 2>/dev/null || true
  return $rc
}

case "$CMD" in
  fetch)
    exit_if_already_published
    PART="$APK_DIR/fetch-${SHA:0:16}.part"
    download_release_asset "$PART" || die "download failed (partial file kept for resume)"
    verify_or_remove "$PART" "$SHA"
    install_verified "$PART"
    ;;
  fetch-check)
    PART="$APK_DIR/fetch-${SHA:0:16}.part"
    START=$SECONDS
    download_release_asset "$PART" || die "download failed (partial file kept for resume)"
    verify_or_remove "$PART" "$SHA"
    BYTES="$(wc -c < "$PART" | tr -d ' ')"
    rm -f "$PART"
    echo "fetch-check ok: $BYTES bytes, $((SECONDS - START))s"
    ;;
  publish)
    exit_if_already_published
    TMP="$APK_DIR/latest.apk.tmp"
    trap 'rm -f "$TMP"' ERR
    head -c "$MAX_BYTES" > "$TMP"
    verify_or_remove "$TMP" "$SHA"
    trap - ERR
    install_verified "$TMP"
    ;;
  check)
    TMP="$(mktemp "$APK_DIR/check.XXXXXX.tmp")"
    START=$SECONDS
    head -c "$MAX_BYTES" > "$TMP"
    verify_or_remove "$TMP" "$SHA"
    BYTES="$(wc -c < "$TMP" | tr -d ' ')"
    rm -f "$TMP"
    echo "check ok: $BYTES bytes, $((SECONDS - START))s"
    ;;
  rollback)
    [[ -f "$APK_DIR/latest.prev.apk" && -f "$APK_DIR/latest.prev.version" ]] || die "nothing to roll back to"
    { read -r PREV_NAME; read -r PREV_BUILD; } < "$APK_DIR/latest.prev.version"
    [[ "$PREV_BUILD" =~ $RE_BUILD && "$PREV_NAME" =~ $RE_NAME ]] || die "latest.prev.version is invalid"
    CUR_NAME="$(redis_get "$KEY_NAME")"
    CUR_BUILD="$(redis_get "$KEY_BUILD")"
    # swap so a second rollback goes forward again
    cp "$APK_DIR/latest.apk" "$APK_DIR/latest.swap.tmp"
    cp "$APK_DIR/latest.prev.apk" "$APK_DIR/latest.rollback.tmp"
    mv "$APK_DIR/latest.rollback.tmp" "$APK_DIR/latest.apk"
    mv "$APK_DIR/latest.swap.tmp" "$APK_DIR/latest.prev.apk"
    redis_set "$KEY_NAME" "$PREV_NAME"
    redis_set "$KEY_BUILD" "$PREV_BUILD"
    printf '%s\n%s\n' "$CUR_NAME" "$CUR_BUILD" > "$APK_DIR/latest.prev.version"
    echo "rolled back to $PREV_NAME ($PREV_BUILD)"
    print_state
    ;;
esac
