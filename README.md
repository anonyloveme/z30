# Z30 Auto

App Android nhỏ để **ảnh chụp từ Nikon Z30 tự động về điện thoại** qua Wi-Fi (PTP/IP, TCP 15740).
Viết mới bằng Kotlin + Compose, không quảng cáo, không telemetry, APK ~2,3 MB.

## Tính năng

- Kết nối PTP/IP: `Init_Command` → `Init_Event` → `OpenSession`, hiển thị model / serial / firmware / pin.
- Liệt kê thẻ nhớ (`GetStorageIDs`, `GetObjectHandles`, `GetObjectInfo`).
- **Tự động nhận ảnh**: foreground service quét thẻ 4 s/lần (hoặc 1 s khi camera báo event qua `NikonGetEvent 0x90C7`), tải file mới về máy.
- Tải theo chunk 256 KB / 1 MB / 4 MB, có tiến trình, huỷ, **resume** phần tải dở.
- Dedupe theo `filename:size` (file `files/z30auto/ledger.txt`), không tải lại.
- Ghi vào thư viện media: `Pictures/Z30Auto` (JPG/HEIF/NEF), `Movies/Z30Auto` (MOV/MP4).
- Lọc loại file: Tất cả / JPG / RAW / Video.
- Tự reconnect (backoff 2 s → 15 s), notification tiến trình + nút dừng.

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

Có sẵn "máy ảnh giả" để test không cần máy ảnh thật (xem `_aerocam/test/` trong workspace phát triển).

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
