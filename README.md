# Z30 Auto

App Android nhỏ để **ảnh chụp từ Nikon Z30 tự động về điện thoại** qua Wi-Fi (PTP/IP, TCP 15740).
Viết mới bằng Kotlin + Compose, không quảng cáo, không telemetry, APK ~2,3 MB.

## Tải APK

APK đã build sẵn nằm ngay trong repo (không cần build lại):

| File | Kích thước | SHA-256 |
|---|---|---|
| `Z30Auto-0.2.0.apk` | 2,33 MB | `a4fbb09e44c8e8562036b9b021c2499738f4d52122497f1274f6088ddf68dc0e` |

- Cài trực tiếp: tải file → mở trên điện thoại → cho phép "Cài từ nguồn không xác định".
- Yêu cầu Android 10+ (API 29), targetSdk 36.
- Khi có bản mới: build `bash release.sh`, copy APK vào gốc repo và `git add -f <tên>.apk`
  (`*.apk` nằm trong `.gitignore` nên phải dùng `-f`).

## Tính năng

### Tự động hoàn toàn (không cần nhập gì)
- **Tự dò IP máy ảnh**: mDNS `_ptp._tcp` + quét TCP 15740 song song 254 địa chỉ trong mạng → tự lưu IP.
- **Tự nối Wi-Fi máy ảnh**: `WifiNetworkSpecifier` nối AP `NIKON…` bằng SSID + mật khẩu, và buộc traffic đi qua mạng của máy ảnh.
- **Tự chạy lại**: `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` + tự bật khi mở app (Android 15+ chặn bật nền từ lúc khởi động máy → app để một thông báo "Mở app để bật nhận ảnh").

### Nhận ảnh

- Kết nối PTP/IP: `Init_Command` → `Init_Event` → `OpenSession`, hiển thị model / serial / firmware / pin.
- Liệt kê thẻ nhớ (`GetStorageIDs`, `GetObjectHandles`, `GetObjectInfo`).
- **Tự động nhận ảnh**: foreground service quét thẻ 4 s/lần (hoặc 1 s khi camera báo event qua `NikonGetEvent 0x90C7`), tải file mới về máy.
- Tải theo chunk 256 KB / 1 MB / 4 MB, có tiến trình, huỷ, **resume** phần tải dở.
- Dedupe theo `filename:size` (file `files/z30auto/ledger.txt`), không tải lại.
- Ghi vào thư viện media: `Pictures/Z30Auto` (JPG/HEIF/NEF), `Movies/Z30Auto` (MOV/MP4).
- Lọc loại file: Tất cả / JPG / RAW / Video.
- Tự reconnect (backoff 2 s → 15 s), notification tiến trình + nút dừng.
- Bắt ảnh mới nhanh: hỏi `NikonGetEvent 0x90C7` mỗi 1 s (poll 4 s làm dự phòng).
- Resume: tải dở thì lần sau tiếp tục từ offset, không tải lại từ đầu.

## Build

Yêu cầu: JDK 17+ (đã test JDK 21), Android SDK 36.

```bash
export JAVA_HOME="/path/to/jdk"
export ANDROID_HOME="/path/to/android-sdk"
./gradlew assembleDebug     # hoặc: bash build.sh
```

- APK debug: `app/build/outputs/apk/debug/app-debug.apk`
- APK release (R8 + shrink, cần `keystore.properties`): `./gradlew assembleRelease` hoặc `bash release.sh`

`local.properties` phải trỏ tới SDK:

```
sdk.dir=/path/to/android-sdk
```

### Ký release

Tạo `keystore.properties` ở gốc project (đã nằm trong `.gitignore`):

```
storeFile=keystore/z30auto.jks
storePassword=...
keyAlias=z30auto
keyPassword=...
```

## Test

```bash
./gradlew :app:testDebugUnitTest      # 12 unit test: transport PTP, tải file, resume, filter, event
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Test với máy ảnh giả (không cần Z30)

```bash
python tools/fake_camera.py          # PTP/IP :15740 + control API :8099
python -X utf8 - <<'PY'
import urllib.request
urllib.request.urlopen("http://127.0.0.1:8099/shot?name=DSC_0001.JPG&size=400000")
PY
# trong app: IP 10.0.2.2 (emulator) hoặc IP máy tính (điện thoại thật cùng Wi-Fi) → Tự động nhận
```

`tools/selftest.sh` chạy toàn bộ kịch bản tự động (build → emulator → cài → chụp + fault → kiểm md5 + ledger + crash).
Đường dẫn SDK/APK trong script đang đặt cho workspace hiện tại, sửa 3 biến đầu nếu chạy máy khác.

## Cấu trúc

```
app/src/main/java/com/z30auto/app/
├─ ptp/    PtpCodes · PtpIo · PtpIpClient · PtpData      (giao thức PTP/IP, thuần Kotlin)
├─ store/  FileLedger · MediaStoreSink · ObjectSink       (dedupe + ghi MediaStore)
├─ sync/   PullEngine · AutoPullService · SyncFilter      (tải file, service tự động)
├─ Session.kt      trạng thái + kết nối dùng chung
└─ MainScreen.kt   UI Compose
```

Ghi chú kỹ thuật chi tiết (bảng gói tin PTP/IP, op riêng của Nikon, kế hoạch, nhật ký) nằm ở
[`handoff.md`](handoff.md).

## Trạng thái

Đã test với máy ảnh giả trên emulator Android 16 (md5 khớp tuyệt đối, resume khi mạng chập).
**Chưa test với Nikon Z30 thật.**

## License

Code cá nhân, dùng tự do cho mục đích cá nhân. Phần tham khảo: hằng số Nikon từ
[digiCamControl](https://github.com/dukus/digiCamControl) (MIT).
