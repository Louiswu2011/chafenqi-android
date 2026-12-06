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
  # Fake curl: serves files from $T/releases by URL basename, logs every call; fails for the proxy when $T/state/proxy_fail exists.
  mkdir -p "$T/releases"
  cat > "$T/bin/fake-curl" <<FAKE
#!/usr/bin/env bash
echo "\$*" >> "$T/state/curl.log"
args=("\$@"); url="\${args[\${#args[@]}-1]}"; out=""
for ((i=0; i<\${#args[@]}; i++)); do [[ "\${args[i]}" == "-o" ]] && out="\${args[i+1]}"; done
if [[ "\$url" == https://proxy.test/* && -e "$T/state/proxy_fail" ]]; then exit 22; fi
[[ -f "$T/releases/\$(basename "\$url")" ]] || exit 22
cp "$T/releases/\$(basename "\$url")" "\$out"
FAKE
  chmod +x "$T/bin/fake-curl"
  : > "$T/state/curl.log"
  cat > "$T/bin/publish-apk.env" <<ENV
APK_DIR="$T/apks"
REDIS_CLI="$T/bin/fake-redis"
CURL="$T/bin/fake-curl"
RELEASE_BASE="https://example.test/releases/download"
GH_PROXY="https://proxy.test/"
FETCH_MAX_TIME=60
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

# ---- fetch (server pulls the APK from the GitHub Release) ----
FNAME="chafenqi-1.2.12-1801-arm64-v8a.apk"
fetch_env() { new_env; printf 'NEW-APK' > "$T/releases/$FNAME"; }
sshrun() { SSH_ORIGINAL_COMMAND="$1" "$T/bin/publish-apk.sh" </dev/null; }
FETCH="fetch v1.2.12 $FNAME 1801 1.2.12 $NEWSHA"

# 8. normal fetch
fetch_env
sshrun "$FETCH" >"$T/out" 2>&1; rc=$?
assert "fetch exits 0" test $rc -eq 0
assert "fetch replaces latest.apk" test "$(cat "$T/apks/latest.apk")" = "NEW-APK"
assert "fetch keeps previous apk" test "$(cat "$T/apks/latest.prev.apk")" = "OLD-APK"
assert "fetch records prev.version" bash -c "grep -q '1.2.11' '$T/apks/latest.prev.version' && grep -q 1667 '$T/apks/latest.prev.version'"
assert "fetch sets redis" bash -c "test \"\$(cat '$T/state/key_android_latest_version_number')\" = 1801 && test \"\$(cat '$T/state/key_android_latest_app_version')\" = 1.2.12"
assert "fetch redis written after replace" bash -c "grep -q '^SET' '$T/state/redis.log' && ! grep '^SET' '$T/state/redis.log' | grep -q 'latest=OLD-APK'"
assert "fetch leaves no .part" bash -c "! ls '$T/apks' | grep -q '\.part$'"
assert "fetch tries proxy URL first" bash -c "head -1 '$T/state/curl.log' | grep -q 'https://proxy.test/https://example.test/releases/download/v1.2.12/$FNAME\$'"
assert "fetch curl resumes and retries" bash -c "grep -q -- '-C -' '$T/state/curl.log' && grep -q -- '--retry 5' '$T/state/curl.log' && grep -q -- '--max-time 60' '$T/state/curl.log'"
assert "fetch prints new values" bash -c "grep -q 1801 '$T/out'"

# 9. symlinked latest.apk (as on the real server)
fetch_env
rm "$T/apks/latest.apk"; printf 'OLD-APK' > "$T/apks/chafenqi-1.2.11-Build1667-arm64-v8a-release.apk"
ln -s chafenqi-1.2.11-Build1667-arm64-v8a-release.apk "$T/apks/latest.apk"
sshrun "$FETCH" >/dev/null 2>&1; rc=$?
assert "symlink: fetch exits 0" test $rc -eq 0
assert "symlink: latest is the new content" test "$(cat "$T/apks/latest.apk")" = "NEW-APK"
assert "symlink: prev holds old content" test "$(cat "$T/apks/latest.prev.apk")" = "OLD-APK"
assert "symlink: old file untouched" test "$(cat "$T/apks/chafenqi-1.2.11-Build1667-arm64-v8a-release.apk")" = "OLD-APK"
"$T/bin/publish-apk.sh" rollback </dev/null >/dev/null 2>&1
assert "symlink: rollback restores old" test "$(cat "$T/apks/latest.apk")" = "OLD-APK"
# idempotency when latest is a symlink already pointing at the target content
fetch_env
rm "$T/apks/latest.apk"; printf 'NEW-APK' > "$T/apks/x.apk"; ln -s x.apk "$T/apks/latest.apk"
sshrun "$FETCH" >/dev/null 2>&1
assert "symlink: matching latest is not fetched" test ! -s "$T/state/curl.log"

# 10. sha mismatch
fetch_env
sshrun "fetch v1.2.12 $FNAME 1801 1.2.12 $(printf x | sha)" >/dev/null 2>&1; rc=$?
assert "fetch mismatch exits non-zero" test $rc -ne 0
assert "fetch mismatch keeps latest" test "$(cat "$T/apks/latest.apk")" = "OLD-APK"
assert "fetch mismatch writes no redis" test ! -s "$T/state/redis.log"
assert "fetch mismatch removes .part" bash -c "! ls '$T/apks' | grep -q '\.part$'"
assert "fetch mismatch creates no prev" test ! -e "$T/apks/latest.prev.apk"

# 11. proxy failure falls back to direct
fetch_env; touch "$T/state/proxy_fail"
sshrun "$FETCH" >/dev/null 2>&1; rc=$?
assert "fallback exits 0" test $rc -eq 0
assert "fallback published" test "$(cat "$T/apks/latest.apk")" = "NEW-APK"
assert "fallback tried proxy then direct" bash -c "test \$(wc -l < '$T/state/curl.log') -eq 2 && sed -n 2p '$T/state/curl.log' | grep -q ' https://example.test/releases/download/v1.2.12/$FNAME\$'"
# both fail
fetch_env; touch "$T/state/proxy_fail"; rm "$T/releases/$FNAME"
sshrun "$FETCH" >/dev/null 2>&1; rc=$?
assert "both fail exits non-zero" test $rc -ne 0
assert "both fail changes nothing" bash -c "test \"\$(cat '$T/apks/latest.apk')\" = OLD-APK && test ! -s '$T/state/redis.log'"

# 12. illegal fetch arguments
fetch_env
for args in "fetch v1.2 $FNAME 1801 1.2.12 $NEWSHA" "fetch ci-dry-run $FNAME 1801 1.2.12 $NEWSHA" \
            "fetch ../x $FNAME 1801 1.2.12 $NEWSHA" "fetch v1.2.12 chafenqi-1.2.12-1801-universal.apk 1801 1.2.12 $NEWSHA" \
            "fetch v1.2.12 ../$FNAME 1801 1.2.12 $NEWSHA" "fetch v1.2.12 chafenqi-1.2.12-1800-arm64-v8a.apk 1801 1.2.12 $NEWSHA" \
            "fetch v1.2.12 $FNAME 1801 1.2.12 abc" "fetch v1.2.12 $FNAME 18x 1.2.12 $NEWSHA" \
            "fetch v1.2.12 $FNAME 1801 1.2.12 $NEWSHA extra" "fetch v1.2.12 $FNAME 1801 1.2.12" \
            "fetch-check v1.2 $FNAME $NEWSHA" "fetch-check ci-dry-run ../$FNAME $NEWSHA" "fetch-check ci-dry-run $FNAME" \
            "fetch https://evil.test/a.apk $FNAME 1801 1.2.12 $NEWSHA"; do
  sshrun "$args" >/dev/null 2>&1; rc=$?
  assert "rejects: '$args'" test $rc -ne 0
done
assert "illegal fetch args do nothing" bash -c "test ! -s '$T/state/curl.log' && test ! -s '$T/state/redis.log' && test \"\$(cat '$T/apks/latest.apk')\" = OLD-APK"

# 13. fetch-check
fetch_env
sshrun "fetch-check ci-dry-run $FNAME $NEWSHA" >"$T/out" 2>&1; rc=$?
assert "fetch-check exits 0" test $rc -eq 0
assert "fetch-check prints bytes" grep -q '7 bytes' "$T/out"
assert "fetch-check changes nothing" bash -c "test \"\$(ls '$T/apks')\" = latest.apk && test \"\$(cat '$T/apks/latest.apk')\" = OLD-APK && test ! -s '$T/state/redis.log'"
assert "fetch-check fetched dry-run URL" grep -q '/ci-dry-run/' "$T/state/curl.log"
sshrun "fetch-check v1.2.12 $FNAME $(printf x | sha)" >/dev/null 2>&1; rc=$?
assert "fetch-check mismatch exits non-zero" test $rc -ne 0
assert "fetch-check mismatch leaves nothing" test "$(ls "$T/apks")" = "latest.apk"

# 14. fetch idempotency: no re-download, prev preserved
fetch_env
sshrun "$FETCH" >/dev/null 2>&1
: > "$T/state/curl.log"
sshrun "$FETCH" >"$T/out" 2>&1; rc=$?
assert "repeat fetch exits 0" test $rc -eq 0
assert "repeat fetch does not download" test ! -s "$T/state/curl.log"
assert "repeat fetch says already published" grep -q 'already published 1.2.12 (1801)' "$T/out"
assert "repeat fetch keeps real prev" test "$(cat "$T/apks/latest.prev.apk")" = "OLD-APK"
# file replaced but redis not written: fill redis only, no download
fetch_env
printf 'NEW-APK' > "$T/apks/latest.apk"; printf 'REAL-PREV' > "$T/apks/latest.prev.apk"
sshrun "$FETCH" >/dev/null 2>&1; rc=$?
assert "fetch resume exits 0" test $rc -eq 0
assert "fetch resume fills redis" test "$(cat "$T/state/key_android_latest_version_number")" = "1801"
assert "fetch resume no download, prev kept" bash -c "test ! -s '$T/state/curl.log' && test \"\$(cat '$T/apks/latest.prev.apk')\" = REAL-PREV"

# 15. stdin publish idempotent branch must not read stdin (a never-ending stdin must not hang it)
new_env
printf 'NEW-APK' > "$T/apks/latest.apk"
printf '1.2.12' > "$T/state/key_android_latest_app_version"; printf '1801' > "$T/state/key_android_latest_version_number"
mkfifo "$T/fifo"
"$T/bin/publish-apk.sh" publish 1801 1.2.12 "$NEWSHA" 0<>"$T/fifo" >/dev/null 2>&1 &
pid=$!
for _ in $(seq 1 50); do kill -0 $pid 2>/dev/null || break; sleep 0.1; done
if kill -0 $pid 2>/dev/null; then kill $pid; bad "stdin publish idempotent branch does not read stdin"; else wait $pid; ok "stdin publish idempotent branch does not read stdin"; fi

# 16. lock waiting
new_env; printf 'NEW-APK' > "$T/releases/$FNAME"
if command -v flock >/dev/null; then
  hold() { flock "$T/apks/.publish-apk.lock" sleep "$1" & }
else
  hold() { mkdir "$T/apks/.publish-apk.lock.d"; ( sleep "$1"; rmdir "$T/apks/.publish-apk.lock.d" ) & }
fi
hold 2
sleep 0.3
LOCK_WAIT=10 sshrun "$FETCH" >/dev/null 2>&1; rc=$?
wait
assert "waits for the lock then publishes" bash -c "test $rc -eq 0 && test \"\$(cat '$T/apks/latest.apk')\" = NEW-APK"
new_env; printf 'NEW-APK' > "$T/releases/$FNAME"
hold 4
sleep 0.3
LOCK_WAIT=1 sshrun "$FETCH" >/dev/null 2>&1; rc=$?
assert "gives up when the lock is held too long" test $rc -ne 0
wait

echo "passed=$PASSES failed=$FAILS"
test "$FAILS" -eq 0
