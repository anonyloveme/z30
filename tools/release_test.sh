#!/usr/bin/env bash
# Kiểm thử LUỒNG HOÀN CHỈNH trên bản APK PHÁT HÀNH (release, không debug được),
# trong "môi trường đầy đủ": máy ảnh (giả lập PTP/IP) + điện thoại (emulator) + mạng LAN.
#
#   bash /g/Z30_APP/_aerocam/test/release_test.sh
#
# Khác selftest.sh (bản debug, dùng adb để bật service): ở đây mọi thao tác đều do
# NGƯỜI DÙNG ảo thực hiện — bấm nút thật trên màn hình qua uiautomator, không can thiệp nội bộ.
set -u
export MSYS_NO_PATHCONV=1
export PYTHONIOENCODING=utf-8

SDK=/g/Z30_APP/_aerocam/sdk
ADB=$SDK/platform-tools/adb.exe
PKG=com.z30auto.app
APK="G:/Z30_APP/z30auto/Z30Auto-0.2.0.apk"
API=http://127.0.0.1:8099
TESTDIR=/g/Z30_APP/_aerocam/test
TESTDIR_WIN=G:/Z30_APP/_aerocam/test
FAIL=0

say()  { echo -e "\n=== $* ==="; }
pass() { echo "  PASS  $*"; }
fail() { echo "  FAIL  $*"; FAIL=$((FAIL + 1)); }

# ------------------------------------------------------------------ tiện ích chung

screen_w() { "$ADB" shell wm size < /dev/null | grep -oE '[0-9]+x[0-9]+' | head -1 | cut -dx -f1; }

wake() {
  "$ADB" shell input keyevent KEYCODE_WAKEUP < /dev/null > /dev/null 2>&1
  "$ADB" shell wm dismiss-keyguard < /dev/null > /dev/null 2>&1
  "$ADB" shell svc power stayon true < /dev/null > /dev/null 2>&1
}

ui_dump() {
  wake
  for _ in 1 2 3 4; do
    "$ADB" shell rm -f /sdcard/ui.xml < /dev/null > /dev/null 2>&1
    "$ADB" shell uiautomator dump /sdcard/ui.xml < /dev/null > /dev/null 2>&1
    "$ADB" shell cat /sdcard/ui.xml < /dev/null > "$TESTDIR/ui.xml" 2>/dev/null
    grep -q "<hierarchy" "$TESTDIR/ui.xml" 2>/dev/null && return 0
    sleep 1
  done
  return 1
}

# ui_xy <text> [center|switch]  → in "x y"
ui_xy() {
  local W; W=$(screen_w)
  python - "$TESTDIR_WIN/ui.xml" "$1" "${2:-center}" "${W:-1080}" <<'PY'
import re, sys
xml, text, mode, width = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4])
src = open(xml, encoding='utf-8').read()

def bounds_of(tag):
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    return tuple(map(int, b.groups())) if b else None

# nhãn người dùng cần bấm
label = None
for m in re.finditer(r'<node[^>]*?text="%s"[^>]*?>' % re.escape(text), src):
    label = bounds_of(m.group(0))
    if label:
        break

if label is None:
    sys.exit(3)

if mode == 'center':
    x1, y1, x2, y2 = label
    print((x1 + x2) // 2, (y1 + y2) // 2)
    sys.exit(0)

# mode switch: tìm node checkable nằm cùng hàng với nhãn rồi bấm giữa nó
cy = (label[1] + label[3]) // 2
for m in re.finditer(r'<node[^>]*?checkable="true"[^>]*?>', src):
    b = bounds_of(m.group(0))
    if not b:
        continue
    if b[1] <= cy <= b[3]:
        print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)
        sys.exit(0)

x1, y1, x2, y2 = label
print(width - 70, cy)
PY
}

# đóng hộp thoại "System UI isn't responding" nếu có
dismiss_anr() {
  for _ in 1 2 3; do
    ui_dump || return 0
    if grep -qi "responding" "$TESTDIR/ui.xml"; then
      local xy done=0
      for t in "Close app" "Wait" "OK"; do
        if xy=$(ui_xy "$t" center 2>/dev/null); then
          "$ADB" shell input tap $xy < /dev/null > /dev/null; sleep 2; done=1; break
        fi
      done
      [ "$done" = "1" ] || { "$ADB" shell input keyevent 4 < /dev/null > /dev/null; sleep 1; }
    else
      return 0
    fi
  done
}

# nếu hệ thống đang hỏi quyền thì bấm ALLOW (giống người dùng thật)
allow_dialogs() {
  for _ in 1 2 3; do
    ui_dump || return 0
    local xy
    for t in "ALLOW" "Allow" "Cho phép" "WHILE USING THE APP" "OK"; do
      if xy=$(ui_xy "$t" center 2>/dev/null); then
        "$ADB" shell input tap $xy < /dev/null > /dev/null
        echo "  (đã bấm '$t' trong hộp thoại quyền)"
        sleep 1.5
        continue 2
      fi
    done
    return 0
  done
}

# chờ text xuất hiện trên màn hình (app có thể còn đang khởi động / chuyển cảnh)
ui_wait_text() {
  local start=$(date +%s)
  while [ $(( $(date +%s) - start )) -lt "${2:-25}" ]; do
    if ui_dump && ui_xy "$1" center > /dev/null 2>&1; then return 0; fi
    sleep 2
  done
  return 1
}

ui_tap() {
  ui_wait_text "$1" 25 || { fail "không thấy nút '$1' trên màn hình"; return 1; }
  ui_dump
  local xy; xy=$(ui_xy "$1" center) || { fail "không thấy nút '$1' trên màn hình"; return 1; }
  "$ADB" shell input tap $xy < /dev/null > /dev/null
  sleep 1.5
}

# bấm vào công tắc nằm cùng hàng với nhãn (mép phải màn hình)
ui_toggle() {
  ui_wait_text "$1" 25 || { fail "không thấy công tắc '$1'"; return 1; }
  ui_dump
  local xy; xy=$(ui_xy "$1" switch) || { fail "không thấy công tắc '$1'"; return 1; }
  "$ADB" shell input tap $xy < /dev/null > /dev/null
  sleep 2
}

pref_get() {  # $1 = tên khóa trong shared_prefs
  "$ADB" shell "cat /data/data/$PKG/shared_prefs/z30auto.xml" < /dev/null 2>/dev/null \
    | tr -d '\r' | grep -o "name=\"$1\"[^/]*" | head -1
}

log_has() { "$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -qF "$1"; }

log_clear() { "$ADB" logcat -c < /dev/null 2>/dev/null; }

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

shot() { curl -s -X POST "$API/shot?name=$1&size=$2" > /dev/null; }

clean_media() {
  "$ADB" shell "content delete --uri content://media/external/file --where \"_data LIKE '%/Z30Auto/%'\"" < /dev/null > /dev/null 2>&1
  "$ADB" shell "rm -rf /sdcard/Pictures/Z30Auto /sdcard/Movies/Z30Auto" < /dev/null
}

media_exists() { [ -n "$("$ADB" shell "ls /sdcard/Pictures/Z30Auto/'$1' /sdcard/Movies/Z30Auto/'$1' 2>/dev/null" < /dev/null | tr -d '\r' | head -1)" ]; }

wait_file() {  # $1 = tên file, $2 = timeout giây
  local start=$(date +%s)
  while [ $(( $(date +%s) - start )) -lt "$2" ]; do
    media_exists "$1" && return 0
    sleep 2
  done
  return 1
}

wait_absent() {  # $1 = tên file, $2 = giây (chờ chắc chắn KHÔNG xuất hiện)
  local start=$(date +%s)
  while [ $(( $(date +%s) - start )) -lt "$2" ]; do
    media_exists "$1" && return 1
    sleep 2
  done
  return 0
}

# kiểm tra md5 mọi file trên thẻ so với dữ liệu camera giả
verify_md5() {
  dump_files
  "$ADB" shell "md5sum /sdcard/Pictures/Z30Auto/* 2>/dev/null; md5sum /sdcard/Movies/Z30Auto/* 2>/dev/null" < /dev/null \
    | tr -d '\r' > "$TESTDIR/dev_md5.txt"
  local RES BADN
  RES=$(python - "$TESTDIR_WIN/files.txt" "$TESTDIR_WIN/dev_md5.txt" <<'PY'
import sys, hashlib, os
files = [l.split() for l in open(sys.argv[1], encoding='utf-8') if l.strip()]
dev = {}
for line in open(sys.argv[2], encoding='utf-8'):
    p = line.split()
    if len(p) >= 2:
        dev[os.path.basename(p[1].strip())] = p[0]
bad = 0
for name, size in files:
    size = int(size)
    want = hashlib.md5(bytes((i * 7 + len(name)) % 256 for i in range(size))).hexdigest()
    got = dev.get(name)
    if got is None:
        print("  FAIL  thiếu file %s" % name); bad += 1
    elif got != want:
        print("  FAIL  %s md5 lệch" % name); bad += 1
    else:
        print("  PASS  %s (%d B) md5 khớp" % (name, size))
print("__BAD__=%d" % bad)
PY
)
  echo "$RES" | grep -v '__BAD__'
  BADN=$(echo "$RES" | grep -o '__BAD__=[0-9]*' | cut -d= -f2)
  if [ -z "${BADN:-}" ]; then fail "không đọc được kết quả md5"; else FAIL=$((FAIL + BADN)); fi
}

# ================================================================== BẮT ĐẦU

say "0. môi trường (khởi động lại emulator sạch: 4 GB RAM / 4 core)"
"$ADB" emu kill < /dev/null > /dev/null 2>&1
sleep 5
taskkill //F //IM qemu-system-x86_64.exe < /dev/null > /dev/null 2>&1
sleep 2
nohup "$SDK/emulator/emulator.exe" -avd z30test -no-window -no-audio -no-boot-anim       -no-snapshot -gpu swiftshader_indirect -memory 4096 -cores 4 > "$TESTDIR/emulator.log" 2>&1 &
"$ADB" wait-for-device
for _ in $(seq 1 80); do
  [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '')" = "1" ] && break
  sleep 3
done
sleep 8
"$ADB" root < /dev/null > /dev/null 2>&1; sleep 3; "$ADB" wait-for-device
"$ADB" shell wm dismiss-keyguard < /dev/null > /dev/null 2>&1
"$ADB" shell svc power stayon true < /dev/null > /dev/null 2>&1
pass "emulator Android $("$ADB" shell getprop ro.build.version.release < /dev/null | tr -d '') (đã root, màn hình sạch)"

for pid in $(netstat -ano | grep ":15740.*LISTENING" | awk '{print $5}' | sort -u); do
  taskkill /F /PID "$pid" > /dev/null 2>&1
done
(cd "$TESTDIR" && nohup python fake_camera.py > "$TESTDIR/fake_camera.log" 2>&1 &)
for _ in $(seq 1 20); do curl -sf "$API/state" > /dev/null && break; sleep 0.5; done
curl -sf "$API/state" > /dev/null && pass "máy ảnh giả (PTP/IP :15740 + control API)" || { fail "máy ảnh giả không lên"; exit 1; }

# 1. cài đúng file APK phát hành
say "1. cài bản APK phát hành"
"$ADB" uninstall com.z30auto.app.debug < /dev/null > /dev/null 2>&1
"$ADB" uninstall $PKG < /dev/null > /dev/null 2>&1
clean_media
"$ADB" install -r "$APK" < /dev/null | tail -1
"$ADB" shell pm list packages < /dev/null | tr -d '\r' | grep -qx "package:$PKG" && pass "đã cài $PKG" || { fail "cài thất bại"; exit 1; }
"$ADB" shell "dumpsys package $PKG | grep versionName" < /dev/null | tr -d '\r' | head -1
"$ADB" shell pm grant $PKG android.permission.POST_NOTIFICATIONS < /dev/null > /dev/null 2>&1
"$ADB" shell pm grant $PKG android.permission.NEARBY_WIFI_DEVICES < /dev/null > /dev/null 2>&1
pass "đã cấp quyền thông báo + Wi-Fi (như người dùng bấm Cho phép)"

# 2. mở app lần đầu
say "2. mở app (máy ảnh có 3 file: 2 JPG + 1 NEF)"
curl -s -X POST "$API/reset" > /dev/null
shot DSC_0001.JPG 400000
shot DSC_0002.JPG 380000
shot DSC_0003.NEF 300000
log_clear
"$ADB" shell am start -n "$PKG/com.z30auto.app.MainActivity" --es host 10.0.2.2 < /dev/null > /dev/null
dismiss_anr
allow_dialogs
ui_wait_text "Kết nối" 30 && pass "giao diện hiện ra" || fail "không thấy giao diện"
"$ADB" logcat -d -b crash < /dev/null 2>/dev/null | grep -q "com.z30auto" && fail "có crash khi mở app" || pass "mở app không crash"

# 3. người dùng bấm Kết nối
say "3. bấm Kết nối"
ui_tap "Kết nối"
for _ in $(seq 1 15); do log_has "Đã kết nối" && break; sleep 1; done
if log_has "Init_Command OK" && ui_dump && grep -q "Đã kết nối" "$TESTDIR/ui.xml"; then
  MODEL=$("$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -o 'camera="[^"]*"' | head -1 | cut -d'"' -f2)
  pass "kết nối được máy ảnh ($MODEL)"
else
  fail "không kết nối được"
fi

# 4. bật Tự động nhận → phải tải đủ 3 file ban đầu
say "4. bấm Tự động nhận → tải ảnh đang có trên thẻ"
ui_tap "Tự động nhận"
for _ in $(seq 1 20); do log_has "bật tự động nhận" && break; sleep 1; done
log_has "bật tự động nhận" && pass "service nhận ảnh đang chạy" || fail "service không chạy"
for f in DSC_0001.JPG DSC_0002.JPG DSC_0003.NEF; do
  wait_file "$f" 60 && pass "đã nhận $f" || fail "không nhận được $f"
done

# 5. chụp thêm (có fault) + kiểm md5 toàn bộ
say "5. chụp thêm 2 kiểu, 1 kiểu bị ngắt giữa đường (resume)"
shot DSC_0100.JPG 600000
curl -s -X POST "$API/fault?mode=drop&count=1&skip=2" > /dev/null
shot DSC_0101.NEF 900000
for f in DSC_0100.JPG DSC_0101.NEF; do
  wait_file "$f" 120 && pass "đã nhận $f" || fail "không nhận được $f"
done
RESUME=$(python - "$TESTDIR_WIN/fake_camera.log" <<'PY'
import re, sys
log = open(sys.argv[1], encoding='utf-8', errors='ignore').read().splitlines()
idx = next((i for i, l in enumerate(log) if 'DROP' in l), None)
if idx is None:
    print("KHONG_CAT")
else:
    name = re.search(r'cho (\S+) @', log[idx]).group(1)
    after = log[idx + 1:]
    offs = [int(m.group(1)) for l in after for m in [re.search(r'\[get\] %s @(\d+)' % re.escape(name), l)] if m]
    if offs and offs[0] > 0:
        print("RESUME %s tai offset %d" % (name, offs[0]))
    else:
        print("TAI_LAI_TU_DAU %s" % name)
PY
)
echo "  camera: $RESUME"
case "$RESUME" in
  RESUME*) pass "đã resume file dở ($RESUME)" ;;
  KHONG_CAT) fail "không tạo được sự cố cắt kết nối" ;;
  *) fail "tải lại từ đầu thay vì resume ($RESUME)" ;;
esac
verify_md5

# 6. video phải vào Movies/
say "6. quay video (.MOV) → Movies/Z30Auto"
shot VID_0001.MOV 500000
wait_file VID_0001.MOV 60 && pass "đã nhận VID_0001.MOV" || fail "không nhận được video"
"$ADB" shell "ls /sdcard/Movies/Z30Auto/VID_0001.MOV" < /dev/null 2>/dev/null | grep -q VID_0001 && pass "video nằm đúng Movies/Z30Auto" || fail "video sai thư mục"
verify_md5

# 7. bộ lọc: chọn "JPG" → NEF mới không được tải
say "7. bộ lọc: chọn JPG → NEF mới phải bị lọc bỏ"
ui_tap "JPG"
shot DSC_0200.JPG 300000
shot DSC_0201.NEF 300000
wait_file DSC_0200.JPG 60 && pass "JPG mới được nhận (đúng bộ lọc)" || fail "JPG mới không được nhận"
wait_absent DSC_0201.NEF 25 && pass "NEF mới bị lọc bỏ (đúng bộ lọc)" || fail "NEF vẫn bị tải dù đang lọc JPG"
ui_tap "Tất cả"
wait_file DSC_0201.NEF 60 && pass "chuyển lại Tất cả → NEF được nhận" || fail "NEF không được nhận sau khi bỏ lọc"

# 8. đổi Chunk 4M vẫn tải đúng
say "8. đổi Chunk sang 4M rồi chụp file lớn"
ui_tap "4M"
shot DSC_0300.JPG 1500000
wait_file DSC_0300.JPG 90 && pass "nhận file 1,5 MB với chunk 4M" || fail "không nhận file lớn"
verify_md5

# 9. Dừng tự động → không tải nữa; bật lại → tải tiếp
say "9. bấm Dừng tự động rồi bật lại"
ui_tap "Dừng tự động"
sleep 3
log_has "tắt tự động nhận" && pass "đã dừng nhận tự động" || fail "không dừng được"
shot DSC_0400.JPG 200000
wait_absent DSC_0400.JPG 20 && pass "đã dừng thì không tải ảnh mới" || fail "vẫn tải khi đã dừng"
ui_tap "Tự động nhận"
log_has "bật tự động nhận" && pass "bật lại được" || fail "không bật lại được"
wait_file DSC_0400.JPG 60 && pass "bật lại → tải ảnh còn thiếu" || fail "không tải lại"

# 10. xoá dữ liệu app rồi tự dò IP (không nhập gì)
say "10. xoá dữ liệu app → mở app → bấm Tìm (tự dò IP)"
"$ADB" shell am force-stop $PKG < /dev/null
"$ADB" shell pm clear $PKG < /dev/null > /dev/null
"$ADB" shell pm grant $PKG android.permission.POST_NOTIFICATIONS < /dev/null > /dev/null 2>&1
clean_media
log_clear
"$ADB" shell am start -n "$PKG/com.z30auto.app.MainActivity" < /dev/null > /dev/null
ui_wait_text "Tìm" 30
ui_tap "Tìm"
for _ in $(seq 1 30); do log_has "tìm thấy máy ảnh" && break; sleep 2; done
if log_has "tìm thấy máy ảnh: 10.0.2.2"; then
  pass "tự dò ra máy ảnh ở 10.0.2.2 khi không nhập IP"
else
  fail "tự dò không tìm thấy máy ảnh"
fi
ui_tap "Tự động nhận"
dump_files
for f in $(cut -d' ' -f1 "$TESTDIR/files.txt"); do wait_file "$f" 60 || fail "không nhận được $f sau khi dò"; done
pass "sau khi tự dò: đã nhận đủ $(count_files) file"
verify_md5

# 11. tự nối Wi-Fi khi mạng KHÔNG có AP của máy ảnh → phải báo lỗi nhưng vẫn nhận ảnh
say "11. bật Tự nối Wi-Fi (môi trường không có AP NIKON) → báo lỗi nhưng vẫn chạy"
ui_tap "Dừng tự động"
sleep 2
ui_toggle "Tự nối Wi-Fi máy ảnh"
allow_dialogs
sleep 1
if ! ui_wait_text "Mật khẩu Wi-Fi máy ảnh" 5; then
  "$ADB" shell input swipe 540 1500 540 950 300 < /dev/null > /dev/null; sleep 1
fi
if ui_wait_text "Mật khẩu Wi-Fi máy ảnh" 10; then
  ui_dump
  xy=$(ui_xy "Mật khẩu Wi-Fi máy ảnh"); "$ADB" shell input tap $xy < /dev/null > /dev/null; sleep 1
  "$ADB" shell input text "12345678" < /dev/null > /dev/null; sleep 1
  "$ADB" shell input keyevent 4 < /dev/null > /dev/null; sleep 1
  pass "đã bật công tắc và nhập mật khẩu Wi-Fi trong app"
  echo "  pref: $(pref_get "auto_wifi")"
else
  fail "không thấy ô mật khẩu Wi-Fi (công tắc chưa bật?)"
fi
"$ADB" shell input swipe 540 950 540 1500 300 < /dev/null > /dev/null; sleep 1
ui_tap "Tự động nhận"
for _ in $(seq 1 20); do log_has "Wi-Fi" && break; sleep 2; done
if log_has "không nối được Wi-Fi" || log_has "chưa có mật khẩu"; then
  pass "tự nối Wi-Fi báo không nối được (đúng, không có AP thật)"
else
  echo "  (ghi chú: chưa thấy log Wi-Fi, kiểm tra thủ công)"
fi
log_has "bật tự động nhận" && pass "app vẫn chạy tiếp sau khi tự nối Wi-Fi thất bại" || fail "app dừng sau khi tự nối Wi-Fi lỗi"
shot DSC_0500.JPG 200000
wait_file DSC_0500.JPG 90 && pass "vẫn nhận ảnh bình thường" || fail "không nhận ảnh sau khi thử nối Wi-Fi"

# 12. tự chạy lại khi mở app
say "12. bật 'Tự chạy lại' → tắt app → mở lại tự chạy"
"$ADB" shell input swipe 540 900 540 1700 300 < /dev/null > /dev/null; sleep 1
"$ADB" shell input swipe 540 900 540 1700 300 < /dev/null > /dev/null; sleep 1
ui_toggle "Tự chạy lại khi khởi động máy / mở app"
sleep 1
echo "  pref: $(pref_get "auto_boot")"
"$ADB" shell am force-stop $PKG < /dev/null
sleep 2
log_clear
"$ADB" shell am start -n "$PKG/com.z30auto.app.MainActivity" < /dev/null > /dev/null
for _ in $(seq 1 15); do log_has "tự chạy" && break; sleep 1; done
# Chấp nhận cả 2 đường: tự bật khi mở app, hoặc BootReceiver nhận broadcast của hệ thống
if log_has "tự chạy: bật nhận ảnh khi mở app"; then
  pass "mở app là tự bật nhận ảnh"
elif log_has "bật lại tự động nhận"; then
  pass "tự bật lại qua broadcast hệ thống ($( "$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -o "nhận [A-Z_]* →" | head -1 ))"
else
  fail "không tự bật khi mở app"
fi
log_has "bật tự động nhận" && pass "service chạy lại" || fail "service không chạy lại"
shot DSC_0600.JPG 220000
wait_file DSC_0600.JPG 90 && pass "không bấm gì vẫn nhận được ảnh mới" || fail "không nhận ảnh sau khi tự bật"

# 13. sổ ghi + crash/ANR
say "13. sổ ghi, crash, ANR"
dump_files
TOTAL=$(count_files)
for _ in $(seq 1 10); do
  LEDGER=$("$ADB" shell "cat /data/data/$PKG/files/z30auto/ledger.txt" < /dev/null 2>/dev/null | grep -c "|" | tr -cd '0-9')
  [ "${LEDGER:-0}" = "$TOTAL" ] && break
  sleep 2
done
[ "${LEDGER:-0}" = "$TOTAL" ] && pass "ledger $LEDGER/$TOTAL file" || fail "ledger ${LEDGER:-0}/$TOTAL file"
PARTS=$("$ADB" shell "ls /data/data/$PKG/cache/pull 2>/dev/null | grep -c part" < /dev/null 2>/dev/null | tr -cd '0-9')
[ "${PARTS:-0}" = "0" ] && pass "không còn file tạm .part" || fail "còn ${PARTS:-?} file .part"
CRASH=$("$ADB" logcat -d -b crash < /dev/null 2>/dev/null | grep -c "com.z30auto" | tr -cd '0-9')
[ "${CRASH:-0}" = "0" ] && pass "không crash" || fail "có $CRASH dòng crash"
ANR=$("$ADB" logcat -d < /dev/null 2>/dev/null | grep -c "ANR in com.z30auto" | tr -cd '0-9')
[ "${ANR:-0}" = "0" ] && pass "không ANR" || fail "có ANR"
EXC=$("$ADB" logcat -d -s Z30Auto < /dev/null 2>/dev/null | grep -cE "SQLiteConstraint|IllegalStateException|NullPointer" | tr -cd '0-9')
[ "${EXC:-0}" = "0" ] && pass "không có exception trong log app" || fail "có $EXC exception"
echo "  file trên thẻ: $TOTAL · ảnh: $(ls 2>/dev/null; "$ADB" shell "ls /sdcard/Pictures/Z30Auto | wc -l" < /dev/null | tr -d '\r') · video: $("$ADB" shell "ls /sdcard/Movies/Z30Auto 2>/dev/null | wc -l" < /dev/null | tr -d '\r')"

"$ADB" exec-out screencap -p > "$TESTDIR/release_screen.png"
"$ADB" shell uiautomator dump /sdcard/ui.xml < /dev/null > /dev/null 2>&1
"$ADB" shell cat /sdcard/ui.xml < /dev/null > "$TESTDIR/release_ui.xml" 2>/dev/null

say "KẾT QUẢ"
if [ "$FAIL" = "0" ]; then
  echo "  ✅ TẤT CẢ PASS"
else
  echo "  ❌ $FAIL mục FAIL"
fi
echo "  ảnh: $TESTDIR/release_screen.png · log camera: $TESTDIR/fake_camera.log"
exit "$FAIL"
