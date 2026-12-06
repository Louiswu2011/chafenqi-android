#!/usr/bin/env bash
# Publishes the Android APK on the server. Meant to be forced from authorized_keys:
#   command="/path/to/publish-apk.sh",restrict ssh-ed25519 AAAA... deploy
# so the client's request arrives in SSH_ORIGINAL_COMMAND; arguments passed directly ($@) are used otherwise.
#
# Commands:
#   publish <build> <versionName> <sha256>   APK on stdin; replace latest.apk, then update Redis
#   check <sha256>                           APK on stdin; verify checksum and discard (dry run)
#   rollback                                 swap latest.apk with latest.prev.apk and restore Redis
#
# Config: publish-apk.env next to this script (APK_DIR, REDIS_CLI).
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${PUBLISH_APK_ENV:-$HERE/publish-apk.env}"
KEY_NAME="android_latest_app_version"
KEY_BUILD="android_latest_version_number"
MAX_BYTES=104857600 # 100 MiB

die() { echo "publish-apk: $*" >&2; exit 1; }

[[ -r "$ENV_FILE" ]] || die "missing config $ENV_FILE"
# shellcheck disable=SC1090
source "$ENV_FILE"
[[ -n "${APK_DIR:-}" && -d "$APK_DIR" ]] || die "APK_DIR is not a directory"
[[ -n "${REDIS_CLI:-}" ]] || die "REDIS_CLI not set"
read -r -a REDIS <<< "$REDIS_CLI"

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

case "$CMD" in
  publish)
    [[ ${#ARGS[@]} -eq 4 ]] || die "usage: publish <build> <versionName> <sha256>"
    BUILD="${ARGS[1]}"; NAME="${ARGS[2]}"; SHA="${ARGS[3]}"
    [[ "$BUILD" =~ $RE_BUILD ]] || die "invalid build"
    [[ "$NAME" =~ $RE_NAME ]] || die "invalid versionName"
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

# --- locking: one publish at a time ---
LOCK="$APK_DIR/.publish-apk.lock"
if command -v flock >/dev/null 2>&1; then
  exec 9> "$LOCK"
  flock -n 9 || die "another publish is running"
else # fallback for systems without flock (e.g. local tests on macOS)
  mkdir "$LOCK.d" 2>/dev/null || die "another publish is running"
  trap 'rmdir "$LOCK.d" 2>/dev/null || true' EXIT
fi

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1
  else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

redis_get() { "${REDIS[@]}" GET "$1"; }
redis_set() { "${REDIS[@]}" SET "$1" "$2" >/dev/null; }

receive_and_verify() { # <dest> <expected sha>; removes dest and fails on mismatch
  local dest="$1" expected="$2"
  trap 'rm -f "$dest"' ERR
  head -c "$MAX_BYTES" > "$dest"
  local actual
  actual="$(sha256_of "$dest")"
  if [[ "$actual" != "$expected" ]]; then
    rm -f "$dest"
    die "sha256 mismatch (expected $expected, got $actual)"
  fi
  trap - ERR
}

print_state() {
  echo "$KEY_NAME=$(redis_get "$KEY_NAME")"
  echo "$KEY_BUILD=$(redis_get "$KEY_BUILD")"
}

case "$CMD" in
  publish)
    # Idempotent retry: if this exact APK is already in place (a previous attempt finished server-side
    # but the connection dropped), do not back up again, otherwise the real previous version would be lost.
    if [[ -f "$APK_DIR/latest.apk" && "$(sha256_of "$APK_DIR/latest.apk")" == "$SHA" ]]; then
      cat > /dev/null || true
      if [[ "$(redis_get "$KEY_NAME")" != "$NAME" || "$(redis_get "$KEY_BUILD")" != "$BUILD" ]]; then
        redis_set "$KEY_NAME" "$NAME"
        redis_set "$KEY_BUILD" "$BUILD"
      fi
      echo "already published $NAME ($BUILD)"
      print_state
      exit 0
    fi
    TMP="$APK_DIR/latest.apk.tmp"
    receive_and_verify "$TMP" "$SHA"
    # remember what is online now (for rollback)
    OLD_NAME="$(redis_get "$KEY_NAME")"
    OLD_BUILD="$(redis_get "$KEY_BUILD")"
    printf '%s\n%s\n' "$OLD_NAME" "$OLD_BUILD" > "$APK_DIR/latest.prev.version.tmp"
    mv "$APK_DIR/latest.prev.version.tmp" "$APK_DIR/latest.prev.version"
    if [[ -f "$APK_DIR/latest.apk" ]]; then
      cp "$APK_DIR/latest.apk" "$APK_DIR/latest.prev.apk.tmp"
      mv "$APK_DIR/latest.prev.apk.tmp" "$APK_DIR/latest.prev.apk"
    fi
    mv "$TMP" "$APK_DIR/latest.apk"            # atomic replace
    redis_set "$KEY_NAME" "$NAME"               # Redis only after the file is in place
    redis_set "$KEY_BUILD" "$BUILD"
    echo "published $NAME ($BUILD)"
    print_state
    ;;
  check)
    TMP="$(mktemp "$APK_DIR/check.XXXXXX.tmp")"
    trap 'rm -f "$TMP"' EXIT
    START=$SECONDS
    receive_and_verify "$TMP" "$SHA" || exit 1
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
