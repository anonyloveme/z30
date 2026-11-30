#!/usr/bin/env bash
# Tự kiểm thử toàn bộ app Z30 Auto với "máy ảnh tự kiểm tra" (fake camera + control API).
#
#   bash /g/Z30_APP/_aerocam/test/selftest.sh
#
# Kịch bản: build → emulator → camera giả → cài app (debug) → bật tự động nhận
#           → chụp thêm 2 kiểu (1 kiểu có fault 40% để test resume)
#           → kiểm tra md5 từng file + ledger + part file + crash.
set -u
export MSYS_NO_PATHCONV=1
export PYTHONIOENCODING=utf-8

SDK=/g/Z30_APP/_aerocam/sdk
ADB=$SDK/platform-tools/adb.exe
PKG=com.z30auto.app.debug
PKG_REL=com.z30auto.app
ACT=com.z30auto.app.MainActivity
SVC=com.z30auto.app.sync.AutoPullService
APK="G:/Z30_APP/z30auto/app/build/outputs/apk/debug/app-debug.apk"
TESTDIR=/g/Z30_APP/_aerocam/test
TESTDIR_WIN=G:/Z30_APP/_aerocam/test   # cho công cụ Windows (curl -o, python) vì script tắt MSYS path conv
API=http://127.0.0.1:8099
FAIL=0

say()  { echo -e "\n=== $* ==="; }
pass() { echo "  PASS  $*"; }
fail() { echo "  FAIL  $*"; FAIL=$((FAIL + 1)); }

# Ghi danh sách file của camera (mỗi dòng: tên kích thước, LF) vào $TESTDIR/files.txt
dump_files() {
  curl -s "$API/state" -o "$TESTDIR_WIN/state.json"
  python - "$TESTDIR_WIN/state.json" "$TESTDIR_WIN/files.txt" <<'PY'
import json, sys
d = json.load(open(sys.argv[1], encoding='utf-8'))
with open(sys.argv[2], 'w', encoding='utf-8', newline='\n') as f:
    for x in d['files']:
        f.write("%s %d\n" % (x['name'], x['size']))
PY
}

count_files() { wc -l < "$TESTDIR/files.txt" | tr -d ' '; }

# Đường dẫn thật trên máy ảo (Pictures hoặc Movies). adb đọc stdin nên phải < /dev/null.
file_path() {
  "$ADB" shell "ls /sdcard/Pictures/Z30Auto/'$1' /sdcard/Movies/Z30Auto/'$1' 2>/dev/null" < /dev/null | tr -d '\r' | head -1
}

say "1. build APK"
(cd /g/Z30_APP/z30auto && bash build.sh) > "$TESTDIR/build_selftest.log" 2>&1
grep -q "BUILD SUCCESSFUL" "$TESTDIR/build_selftest.log" && pass "build debug" || { fail "build debug"; exit 1; }

say "2. emulator"
if ! "$ADB" devices | grep -q "emulator-.*device"; then
  nohup "$SDK/emulator/emulator.exe" -avd z30test -no-window -no-audio -no-boot-anim \
        -no-snapshot -gpu swiftshader_indirect > "$TESTDIR/emulator.log" 2>&1 &
  "$ADB" wait-for-device
fi
for _ in $(seq 1 60); do
  [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
  sleep 3
done
pass "emulator boot (Android $("$ADB" shell getprop ro.build.version.release < /dev/null | tr -d '\r'))"

say "3. camera giả"
for pid in $(netstat -ano | grep ":15740.*LISTENING" | awk '{print $5}' | sort -u); do
  taskkill /F /PID "$pid" > /dev/null 2>&1
done
for _ in $(seq 1 10); do netstat -ano | grep -q ":15740.*LISTENING" || break; sleep 1; done
if netstat -ano | grep -q ":15740.*LISTENING"; then fail "port 15740 vẫn bị chiếm"; exit 1; fi

(cd "$TESTDIR" && nohup python fake_camera.py > "$TESTDIR/fake_camera.log" 2>&1 &)
for _ in $(seq 1 20); do curl -sf "$API/state" > /dev/null && break; sleep 0.5; done
curl -sf "$API/state" > /dev/null && pass "fake camera + control API" || { fail "fake camera không lên"; exit 1; }

curl -s -X POST "$API/reset" > /dev/null
curl -s -X POST "$API/shot?name=DSC_0001.JPG&size=400000" > /dev/null
curl -s -X POST "$API/shot?name=DSC_0002.JPG&size=400000" > /dev/null
curl -s -X POST "$API/shot?name=DSC_0003.NEF&size=300000" > /dev/null
dump_files
echo "  camera có $(count_files) file"

# Dọn ảnh cũ: xoá cả dòng MediaStore (nếu chỉ rm thư mục, Android giữ dòng cũ và
# lần ghi sau sẽ vướng UNIQUE constraint → app tải lại mãi)
clean_media() {
  "$ADB" shell "content delete --uri content://media/external/file --where \"_data LIKE '%/Z30Auto/%'\"" < /dev/null > /dev/null 2>&1
  "$ADB" shell "rm -rf /sdcard/Pictures/Z30Auto /sdcard/Movies/Z30Auto" < /dev/null
}

say "4. cài app + bật tự động"
"$ADB" shell am force-stop $PKG_REL > /dev/null 2>&1
"$ADB" shell am force-stop $PKG > /dev/null 2>&1
clean_media
"$ADB" uninstall $PKG_REL < /dev/null > /dev/null 2>&1
"$ADB" install -r "$APK" < /dev/null | tail -1
"$ADB" shell pm clear $PKG < /dev/null > /dev/null
"$ADB" shell pm grant $PKG android.permission.POST_NOTIFICATIONS < /dev/null 2>/dev/null
"$ADB" logcat -c < /dev/null 2>/dev/null
"$ADB" shell am start -n "$PKG/$ACT" --es host 10.0.2.2 < /dev/null > /dev/null
sleep 5
"$ADB" shell am start-foreground-service -n "$PKG/$SVC" -a com.z30auto.app.action.START < /dev/null > /dev/null 2>&1
sleep 8
if "$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -q "bật tự động nhận"; then
  pass "AutoPullService đã chạy"
else
  fail "AutoPullService không chạy"
fi

# chờ tới khi mọi file trong danh sách camera có mặt trên máy ảo
wait_expected() {
  local timeout=$1 start=$(date +%s) missing
  while :; do
    dump_files
    missing=0
    while read -r name _size; do
      [ -z "${name:-}" ] && continue
      [ -n "$(file_path "$name")" ] || missing=$((missing + 1))
    done < "$TESTDIR/files.txt"
    [ "$missing" = "0" ] && return 0
    if [ $(( $(date +%s) - start )) -ge "$timeout" ]; then
      echo "  còn thiếu $missing file"
      return 1
    fi
    sleep 2
  done
}

wait_expected 60 && pass "đồng bộ ban đầu: $(count_files) file" || fail "đồng bộ ban đầu chưa đủ"
INITIAL_OK=$FAIL

say "5. chụp thêm (1 kiểu có fault 40% để test resume)"
curl -s -X POST "$API/shot?name=DSC_0100.JPG&size=600000" > /dev/null
curl -s -X POST "$API/fault?percent=40&count=2" > /dev/null
curl -s -X POST "$API/shot?name=DSC_0101.NEF&size=900000" > /dev/null
wait_expected 90 && pass "sau khi chụp: $(count_files) file" || fail "sau khi chụp chưa đủ file"

say "6. md5 từng file"
dump_files
"$ADB" shell "md5sum /sdcard/Pictures/Z30Auto/* 2>/dev/null; md5sum /sdcard/Movies/Z30Auto/* 2>/dev/null" < /dev/null \
  | tr -d '\r' > "$TESTDIR/dev_md5.txt"
RES=$(python - "$TESTDIR_WIN/files.txt" "$TESTDIR_WIN/dev_md5.txt" <<'PY'
import sys, hashlib, os
files = [l.split() for l in open(sys.argv[1], encoding='utf-8') if l.strip()]
dev = {}
for line in open(sys.argv[2], encoding='utf-8'):
    parts = line.split()
    if len(parts) >= 2:
        dev[os.path.basename(parts[1].strip())] = parts[0]
bad = 0
for name, size in files:
    size = int(size)
    want = hashlib.md5(bytes((i * 7 + len(name)) % 256 for i in range(size))).hexdigest()
    got = dev.get(name)
    if got is None:
        print("  FAIL  thiếu file %s" % name); bad += 1
    elif got != want:
        print("  FAIL  %s md5 lệch (%s != %s)" % (name, got, want)); bad += 1
    else:
        print("  PASS  %s (%d B) md5 khớp" % (name, size))
print("__BAD__=%d" % bad)
PY
)
echo "$RES" | grep -v '__BAD__'
BADN=$(echo "$RES" | grep -o '__BAD__=[0-9]*' | cut -d= -f2)
if [ -z "${BADN:-}" ]; then fail "không đọc được kết quả md5"; else FAIL=$((FAIL + BADN)); fi

say "7. ledger + part file + crash"
TOTAL=$(count_files)
for _ in $(seq 1 10); do
  LEDGER=$("$ADB" shell run-as $PKG cat /data/data/$PKG/files/z30auto/ledger.txt < /dev/null 2>/dev/null | grep -c "|" | tr -cd '0-9')
  [ "${LEDGER:-0}" = "$TOTAL" ] && break
  sleep 1
done
[ "${LEDGER:-0}" = "$TOTAL" ] && pass "ledger $LEDGER/$TOTAL dòng" || fail "ledger ${LEDGER:-0}/$TOTAL dòng"

PARTS=$("$ADB" shell run-as $PKG ls /data/data/$PKG/cache/pull < /dev/null 2>/dev/null | grep -c "part" | tr -cd '0-9')
[ "${PARTS:-0}" = "0" ] && pass "không còn part file" || fail "còn ${PARTS:-?} part file"

CRASH=$("$ADB" logcat -d -b crash < /dev/null 2>/dev/null | grep -c "com.z30auto" | tr -cd '0-9')
[ "${CRASH:-0}" = "0" ] && pass "không có crash" || fail "có ${CRASH:-?} dòng crash log"

"$ADB" exec-out screencap -p > "$TESTDIR/selftest_screen.png"

say "8. tự dò IP máy ảnh (không nhập IP, không truyền host)"
"$ADB" shell am force-stop $PKG < /dev/null
clean_media
"$ADB" shell pm clear $PKG < /dev/null > /dev/null
"$ADB" logcat -c < /dev/null 2>/dev/null
"$ADB" shell am start -n "$PKG/$ACT" --ez autostart true < /dev/null > /dev/null
for _ in $(seq 1 45); do
  "$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -q "tìm thấy máy ảnh" && break
  sleep 2
done
if "$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -q "tìm thấy máy ảnh: 10.0.2.2"; then
  pass "tự dò ra camera ở 10.0.2.2"
else
  fail "tự dò không tìm thấy camera"
fi
wait_expected 90 && pass "sau khi tự dò: tải đủ $(count_files) file" || fail "sau khi tự dò còn thiếu file"

say "9. tự chạy lại sau khi máy khởi động (BootReceiver)"
"$ADB" shell am force-stop $PKG < /dev/null
"$ADB" shell am start -n "$PKG/$ACT" --ez autoboot true < /dev/null > /dev/null
# SharedPreferences ghi bất đồng bộ → chờ tới khi thấy khóa auto_boot rồi mới tắt app
for _ in $(seq 1 10); do
  "$ADB" shell "cat /data/data/$PKG/shared_prefs/z30auto.xml" < /dev/null 2>/dev/null | grep -q "auto_boot" && break
  sleep 1
done
"$ADB" shell "cat /data/data/$PKG/shared_prefs/z30auto.xml" < /dev/null 2>/dev/null | grep -q "auto_boot"   && pass "đã bật tuỳ chọn tự chạy (auto_boot=true)" || fail "không ghi được tuỳ chọn tự chạy"
"$ADB" shell am force-stop $PKG < /dev/null
sleep 1
"$ADB" logcat -c < /dev/null 2>/dev/null
"$ADB" shell am broadcast -a android.intent.action.MY_PACKAGE_REPLACED -n "$PKG/com.z30auto.app.BootReceiver" < /dev/null > /dev/null 2>&1
sleep 8
if "$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -q "bật lại tự động nhận"; then
  pass "BootReceiver chạy khi app được cập nhật/khởi động lại"
else
  fail "BootReceiver không chạy"
fi
if "$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -Fq "Z30Auto : bật tự động nhận"; then
  pass "service tự bật lại ngay sau khởi động"
elif "$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -q "thông báo nhắc mở app"; then
  pass "Android 15+ chặn bật nền → đã để thông báo nhắc mở app (đúng thiết kế)"
else
  fail "không bật lại và cũng không có thông báo nhắc"
fi

say "KẾT QUẢ"
if [ "$FAIL" = "0" ]; then
  echo "  ✅ TẤT CẢ PASS"
else
  echo "  ❌ $FAIL mục FAIL (chi tiết camera: $TESTDIR/fake_camera.log)"
fi
echo "  ảnh màn hình: $TESTDIR/selftest_screen.png"
exit "$FAIL"
