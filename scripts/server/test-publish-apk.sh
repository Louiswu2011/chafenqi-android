#!/usr/bin/env bash
# Shell tests for publish-apk.sh: temp dir + fake redis-cli that logs every call.
set -u
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SCRIPT="${PUBLISH_SCRIPT:-$HERE/publish-apk.sh}"
FAILS=0
PASSES=0

sha() { if command -v sha256sum >/dev/null; then sha256sum | cut -d' ' -f1; else shasum -a 256 | cut -d' ' -f1; fi; }

ok() { PASSES=$((PASSES + 1)); echo "ok   - $1"; }
bad() { FAILS=$((FAILS + 1)); echo "FAIL - $1"; }
assert() { # desc, command...
  local d="$1"; shift
  if "$@" >/dev/null 2>&1; then ok "$d"; else bad "$d"; fi
}

new_env() {
  T="$(mktemp -d)"
  mkdir -p "$T/bin" "$T/apks" "$T/state" "$T/work"
  cp "$SCRIPT" "$T/bin/publish-apk.sh"
  # Fake redis-cli: logs "<seq> <args>" with a snapshot of latest.apk checksum; keeps keys in files.
  cat > "$T/bin/fake-redis" <<FAKE
#!/usr/bin/env bash
echo "\$* | latest=\$(cat "$T/apks/latest.apk" 2>/dev/null)" >> "$T/state/redis.log"
case "\$1" in
  SET) printf '%s' "\$3" > "$T/state/key_\$2" ;;
  GET) cat "$T/state/key_\$2" 2>/dev/null || true ;;
esac
FAKE
  chmod +x "$T/bin/fake-redis"
  cat > "$T/bin/publish-apk.env" <<ENV
APK_DIR="$T/apks"
REDIS_CLI="$T/bin/fake-redis"
ENV
  # initial state: build 1667 online
  printf 'OLD-APK' > "$T/apks/latest.apk"
  printf '1.2.11' > "$T/state/key_android_latest_app_version"
  printf '1667' > "$T/state/key_android_latest_version_number"
  : > "$T/state/redis.log"
}

run() { # stdin file as $1, then args
  local in="$1"; shift
  "$T/bin/publish-apk.sh" "$@" < "$in"
}

NEWSHA="$(printf 'NEW-APK' | sha)"
NEWFILE="$(mktemp)"
printf 'NEW-APK' > "$NEWFILE"
trap 'rm -f "$NEWFILE"' EXIT

# 1. normal publish: file replaced before Redis written
new_env
run "$NEWFILE" publish 1801 1.2.12 "$NEWSHA" >"$T/out" 2>&1; rc=$?
assert "publish exits 0" test $rc -eq 0
assert "latest.apk replaced" test "$(cat "$T/apks/latest.apk")" = "NEW-APK"
assert "previous apk kept" test "$(cat "$T/apks/latest.prev.apk")" = "OLD-APK"
assert "no tmp left" test ! -e "$T/apks/latest.apk.tmp"
assert "redis version name set" test "$(cat "$T/state/key_android_latest_app_version")" = "1.2.12"
assert "redis build set" test "$(cat "$T/state/key_android_latest_version_number")" = "1801"
assert "redis SET happened" grep -q '^SET' "$T/state/redis.log"
assert "every redis SET saw the new apk already in place" bash -c "! grep '^SET' '$T/state/redis.log' | grep -q 'latest=OLD-APK'"
assert "prev.version records old values" bash -c "grep -q '1.2.11' '$T/apks/latest.prev.version' && grep -q '1667' '$T/apks/latest.prev.version'"
assert "output prints new values" bash -c "grep -q '1.2.12' '$T/out' && grep -q '1801' '$T/out'"

# 2. checksum mismatch
new_env
run "$NEWFILE" publish 1801 1.2.12 "$(printf 'x' | sha)" >"$T/out" 2>&1; rc=$?
assert "mismatch exits non-zero" test $rc -ne 0
assert "mismatch keeps latest.apk" test "$(cat "$T/apks/latest.apk")" = "OLD-APK"
assert "mismatch removes tmp" test ! -e "$T/apks/latest.apk.tmp"
assert "mismatch writes no redis" test ! -s "$T/state/redis.log"

# 3. illegal args
new_env
for args in "publish 18x 1.2.12 $NEWSHA" "publish 1801 1.2 $NEWSHA" "publish 1801 1.2.12;id $NEWSHA" \
            "publish 1801 1.2.12 abc" "publish 0 1.2.12 $NEWSHA" "publish 1801 1.2.12" "bogus" "" \
            "publish 1801 1.2.12 $NEWSHA extra" 'publish 1801 $(id) '"$NEWSHA"; do
  # shellcheck disable=SC2086
  SSH_ORIGINAL_COMMAND="$args" "$T/bin/publish-apk.sh" < "$NEWFILE" >/dev/null 2>&1; rc=$?
  assert "rejects: '$args'" test $rc -ne 0
done
assert "illegal args change nothing" bash -c "test \"\$(cat '$T/apks/latest.apk')\" = OLD-APK && test ! -s '$T/state/redis.log' && test ! -e '$T/apks/latest.apk.tmp'"

# 3b. SSH_ORIGINAL_COMMAND path works for a valid command
new_env
SSH_ORIGINAL_COMMAND="publish 1801 1.2.12 $NEWSHA" "$T/bin/publish-apk.sh" < "$NEWFILE" >/dev/null 2>&1; rc=$?
assert "SSH_ORIGINAL_COMMAND publish works" test $rc -eq 0
assert "SSH_ORIGINAL_COMMAND publish replaced" test "$(cat "$T/apks/latest.apk")" = "NEW-APK"

# 4. check does not change anything
new_env
run "$NEWFILE" check "$NEWSHA" >"$T/out" 2>&1; rc=$?
assert "check ok exits 0" test $rc -eq 0
assert "check prints bytes" grep -q '7' "$T/out"
assert "check leaves latest" test "$(cat "$T/apks/latest.apk")" = "OLD-APK"
assert "check no prev/tmp" bash -c "test ! -e '$T/apks/latest.prev.apk' && test ! -e '$T/apks/latest.apk.tmp' && test ! -e '$T/apks/latest.prev.version'"
assert "check no redis" test ! -s "$T/state/redis.log"
run "$NEWFILE" check "$(printf 'x' | sha)" >/dev/null 2>&1; rc=$?
assert "check mismatch exits non-zero" test $rc -ne 0
assert "check mismatch no leftovers" test "$(ls "$T/apks")" = "latest.apk"

# 5. rollback
new_env
run "$NEWFILE" publish 1801 1.2.12 "$NEWSHA" >/dev/null 2>&1
: > "$T/state/redis.log"
"$T/bin/publish-apk.sh" rollback </dev/null >"$T/out" 2>&1; rc=$?
assert "rollback exits 0" test $rc -eq 0
assert "rollback restores apk" test "$(cat "$T/apks/latest.apk")" = "OLD-APK"
assert "rollback restores version name" test "$(cat "$T/state/key_android_latest_app_version")" = "1.2.11"
assert "rollback restores build" test "$(cat "$T/state/key_android_latest_version_number")" = "1667"
new_env
"$T/bin/publish-apk.sh" rollback </dev/null >/dev/null 2>&1; rc=$?
assert "rollback without prev fails" test $rc -ne 0

# 6. retry idempotency: second identical publish must not clobber the real previous version
new_env
run "$NEWFILE" publish 1801 1.2.12 "$NEWSHA" >/dev/null 2>&1
run "$NEWFILE" publish 1801 1.2.12 "$NEWSHA" >"$T/out" 2>&1; rc=$?
assert "repeat publish exits 0" test $rc -eq 0
assert "repeat publish says already published" grep -q 'already published 1.2.12 (1801)' "$T/out"
assert "repeat keeps prev apk as original old" test "$(cat "$T/apks/latest.prev.apk")" = "OLD-APK"
assert "repeat keeps prev.version as old" bash -c "grep -q '1.2.11' '$T/apks/latest.prev.version' && grep -q '1667' '$T/apks/latest.prev.version'"
"$T/bin/publish-apk.sh" rollback </dev/null >/dev/null 2>&1
assert "rollback after repeat returns to old apk" test "$(cat "$T/apks/latest.apk")" = "OLD-APK"
assert "rollback after repeat restores redis" test "$(cat "$T/state/key_android_latest_version_number")" = "1667"

# 7. file already replaced but Redis not written: only Redis is filled in, no backup
new_env
printf 'NEW-APK' > "$T/apks/latest.apk"
printf 'REAL-PREV' > "$T/apks/latest.prev.apk"
printf '1.2.10\n1600\n' > "$T/apks/latest.prev.version"
run "$NEWFILE" publish 1801 1.2.12 "$NEWSHA" >/dev/null 2>&1; rc=$?
assert "resume exits 0" test $rc -eq 0
assert "resume writes redis name" test "$(cat "$T/state/key_android_latest_app_version")" = "1.2.12"
assert "resume writes redis build" test "$(cat "$T/state/key_android_latest_version_number")" = "1801"
assert "resume keeps prev apk" test "$(cat "$T/apks/latest.prev.apk")" = "REAL-PREV"
assert "resume keeps prev.version" grep -q '1600' "$T/apks/latest.prev.version"

echo "passed=$PASSES failed=$FAILS"
test "$FAILS" -eq 0
