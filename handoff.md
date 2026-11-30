# HANDOFF — App riêng cho Nikon Z30: "Z30 Auto"

> File này là bộ nhớ của dự án. Mỗi phiên làm việc: đọc file này trước, làm theo thứ tự trong **§9 Checklist**, cập nhật **§11 Nhật ký** khi xong từng mục.
> Cập nhật lần cuối: phiên khởi tạo (sau khi phân tích AeroCam 92.04.08.19).

---

## 1. Mục tiêu

Chụp ảnh bằng Nikon Z30 → ảnh **tự động xuất hiện trong điện thoại Android** (không cần bấm gì trên máy ảnh), chạy được trên Android mới nhất (16/API 36), không ads, không telemetry, app của riêng người dùng.

**Không** phải mục tiêu: mod/ patch APK AeroCam (đã loại bỏ, xem §2), điều khiển máy ảnh từ xa (v1), live view (v1), USB (v2).

## 2. Quyết định đã chốt (không bàn lại)

| # | Quyết định | Ghi chú |
|---|---|---|
| 1 | **Viết app mới** bằng Kotlin + Compose, không fork, không patch | Lý do: code của mình, license sạch, APK 3–5 MB, không native lib ⇒ tự động 16 KB page-safe, targetSdk 36 |
| 2 | Kết nối theo **hướng B**: máy ảnh join **hotspot điện thoại** hoặc **router nhà** (menu máy: `連接到電腦` = Connect to computer → tạo network profile) | Giữ internet trên điện thoại. Fallback: A = điện thoại join AP của máy (Z30 phát `NIKON Z30_...`), dùng khi không set được profile |
| 3 | **Tải tất cả** file mới: JPEG + NEF + MOV (mọi thứ máy có) | Không lọc |
| 4 | Lưu vào **mặc định**: `Pictures/Z30Auto/` qua MediaStore, tên file giữ nguyên như trên máy | Không watermark, không đổi tên, không chia thư mục ngày (v1) |
| 5 | Được cài Android SDK vào `G:/Z30_APP/_aerocam/sdk` | Người dùng đã đồng ý (~4–5 GB) |
| 6 | Bỏ hoàn toàn: update checker, telemetry, FTP server, share server, edit/LUT/pano | App tối giản |

## 3. Đường dẫn & môi trường

| Thứ | Đường dẫn |
|---|---|
| Project app | `G:/Z30_APP/z30auto/` |
| Android SDK | `G:/Z30_APP/_aerocam/sdk/` |
| JDK | `C:/Program Files/Java/jdk-21` (JDK 21, đã có sẵn) |
| Gradle (dùng chung) | `G:/Z30_APP/_aerocam/tools/gradle-8.14.8/` |
| Nghiên cứu AeroCam (tham chiếu) | `G:/Z30_APP/_aerocam/` — `REPORT.md`, `DIFF-*.md`, `RESEARCH-Z30-CUSTOM.md`, `manual_*.md` |
| Source decompile AeroCam | `G:/Z30_APP/_aerocam/work/jadx/sources/com/forest/aerocam/` (**chỉ đọc để hiểu, không copy code**) |
| Smali AeroCam | `G:/Z30_APP/_aerocam/work/apktool/` |

Chưa có: Gradle (dùng Gradle wrapper, tự tải distribution lần build đầu), `adb` (sẽ có trong SDK platform-tools).

## 4. Phạm vi v1 (MVP)

1. **Kết nối**: nhập IP tay hoặc tự dò subnet → `Init_Command_Request` → `Init_Event_Request` → `OpenSession`.
2. **Hiển thị**: model, serial, pin %, số ảnh còn chụp được, trạng thái sync (để biết chắc đang nói chuyện được với máy).
3. **Auto-pull**: watcher `NikonGetEvent(0x90C7)` mỗi 1 s (**chính**) + fallback poll `GetObjectHandles` mỗi 5 s (**lưới an toàn**) → file mới → tải về.
4. **Tải file**: `GetObjectInfo` → `GetPartialObjectEx` / `GetPartialObject` chunk 256 KB → ghi file tạm → MediaStore insert.
5. **Dedupe**: Room (bảng `file(key, filename, size, handle, downloadedAt)`) — không tải lại file đã có.
6. **Bền bỉ**: reconnect tự động khi rớt, resume từ offset khi mạng chập, foreground service + notification tiến trình.
7. **1 nút Start/Stop** + 1 màn Settings (IP, chunk size, loại file).

## 5. Kiến trúc code (đề xuất)

```
z30auto/
├─ app/src/main/java/com/z30auto/app/
│  ├─ ptp/        PtpIpClient.kt      # framing type 1..14, session, transaction
│  │              PtpCodes.kt          # op/response/event codes + Nikon private
│  │              PtpReader.kt / PtpWriter.kt   # little-endian, container 9/10/12
│  ├─ camera/     Z30Profile.kt        # hằng số riêng Z30 + UI strings
│  │              CameraSession.kt     # state machine, keep-alive 2s, reconnect
│  │              CameraInfo.kt        # model/serial/battery/objects
│  ├─ sync/       AutoPullService.kt   # foreground service, watcher + poll
│  │              PullEngine.kt        # queue, chunk, resume, progress
│  │              ObjectIndex.kt       # so sánh handle/filename+size
│  ├─ store/      MediaStoreSink.kt    # Pictures/Z30Auto
│  │              Db.kt (Room)         # file ledger
│  └─ ui/         MainScreen.kt, SettingsScreen.kt, MainActivity.kt
└─ gradle, settings.gradle.kts, build.gradle.kts
```

Hiện có thêm: `app/.../Session.kt` (giữ client + StateFlow status/device/log; P4 sẽ chuyển sang Service) và `app/src/test/.../ptp/FakeCameraServer.kt` + `PtpIpClientTest.kt`.

Kỹ thuật: Kotlin 2.x, Compose (BOM mới), Room, Coroutines/Flow, minSdk 29, targetSdk 36, `applicationId = "com.z30auto.app"`, không NDK, không thư viện mạng (chỉ `java.net.Socket`).

## 6. Kiến thức giao thức (đã xác minh — KHÔNG cần tra lại)

### 6.1 PTP/IP (CIPA DC-005) trên TCP **15740**
Hai socket: command/data (initiator mở) + event (camera mở ngược lại).

Header mọi gói: `uint32 length` (LE, tính cả header) + `uint32 type`.

| type | Tên | Chiều | Payload |
|---|---|---|---|
| 1 | Init_Command_Request | → | 16B GUID + WCHAR computer name + `\0` |
| 2 | Init_Command_Ack | ← | uint32 connectionNumber + 16B GUID + WCHAR camera name |
| 3 | Init_Event_Request | → | uint32 connectionNumber |
| 4 | Init_Event_Ack | ← | (rỗng) |
| 5 | Init_Fail | ← | uint32 reason |
| 6 | Cmd_Request | → | uint32 (1) + uint16 opcode + uint32 txn + N×uint32 params |
| 7 | Cmd_Response | ← | uint16 response + uint32 txn + N×uint32 |
| 8 | Event | ← | uint16 event code + data |
| 9 | Start_Data | ↔ | uint32 txn + uint32 total data size |
| 10 | Data | ↔ | uint32 txn + payload |
| 12 | End_Data | ↔ | uint32 txn + payload cuối |
| 13/14 | Ping / Pong | ↔ | — |

Bắt buộc: mỗi transaction tuần tự (1 lock), event socket đọc riêng thread.

### 6.2 Op / property cần dùng (PTP chuẩn)
`GetDeviceInfo 0x1001`, `OpenSession 0x1002`, `CloseSession 0x1003`, `GetStorageIDs 0x1004`, `GetStorageInfo 0x1005`, `GetNumObjects 0x1006`, `GetObjectHandles 0x1007`, `GetObjectInfo 0x1008`, `GetObject 0x1009`, `GetThumb 0x100A`, `GetPartialObject 0x101B`, `GetDevicePropValue 0x1015`, `DeviceReady 0x90C8`.
Response chuẩn: `OK 0x2001`, `GeneralError 0x2002`, `SessionNotOpen 0x2003`, `InvalidTransactionID 0x2004`, `OperationNotSupported 0x2005`, `DeviceBusy 0x2019`.

### 6.3 Op riêng Nikon (đã đối chiếu từ digiCamControl MIT + AeroCam)
| Op | Ý nghĩa |
|---|---|
| `0x90C7` | **NikonGetEvent** — poll sự kiện (dùng cho auto-pull) |
| `0x90C8` | DeviceReady |
| `0x90C0` / `0x90CB` | InitiateCaptureRecInSdram / AfAndCaptureRecInSdram (v2) |
| `0x90C4` | NikonGetLargeThumb (thumbnail lớn) |
| `0x9201`/`0x9202` | StartLiveView / EndLiveView (v2) |
| `0x9203` | GetLiveViewImage (v2) |
| `0x9204`/`0x9205` | MfDrive / ChangeAfArea (v2) |
| `0x9207` | InitiateCaptureRecInMedia |
| `0x920A`/`0x920B` | StartMovieRecInCard / EndMovieRec |
| `0x90CA`? | *(chưa xác nhận — AeroCam dùng `NIKON_GET_PARTIAL_OBJECT_EX`)* cần log thực tế |

Property: `0x5001 BatteryLevel`, `0x5003 ImageSize`, `0x5007 Fnumber`, `0x500F ExposureIndex`, `0xD0B4 ExposureIndexEx`.

### 6.4 Mẹo thực chiến (từ decompile AeroCam, đã kiểm chứng)
- Tải file: ưu tiên `NIKON_GET_PARTIAL_OBJECT_EX` (nếu `DeviceInfo` báo hỗ trợ), fallback `GetPartialObject`; chunk **262144 B** (AeroCam `PROGRESS_STEP`), báo progress mỗi chunk; `DATA_TIMEOUT_MS` cho mỗi lần đọc.
- Nikon có thể trả `DeviceBusy` ngay sau khi chụp → retry với backoff 300–800 ms.
- Camera chỉ nhận **1 kết nối** PTP/IP: trước khi mở session phải chắc máy không ở chế độ khác (SnapBridge đang kết nối, đang ghi movie…).
- Event socket có thể **ping/pong (13/14)** — phải trả lời/hoặc bỏ qua đúng cách, nếu không camera ngắt.
- Z30 (EXPEED 6): nhiều khả năng **không** cần PIN pairing (chỉ Z đời mới có, xem `gphoto/libgphoto2#1314`: pairing theo GUID, mDNS `_ptp._tcp` TXT `apps=PAIR`/`$DSC`). Nếu gặp `Init_Fail reason 0x1` ⇒ cần xoá/tạo lại network profile trên máy.

## 7. Sự thật về Z30 (đã xác định)

- Z30 = EXPEED 6, entry-level. Có Bluetooth 4.2 (SnapBridge) + Wi-Fi 2.4 GHz (AP mode). **Không có FTP client** ⇒ đường FTP của AeroCam không dùng được.
- Đường "chụp là tự về" chỉ có: BLE 2 MP (SnapBridge/BLE của AeroCam) hoặc **PTP/IP auto-pull** (app của chúng ta).
- iOS/Android cũ (minSdk 29) đều chạy; app thuần Kotlin ⇒ không có vấn đề 16 KB page size (AeroCam thì fail: `libopencv_java4.so`/`libaerocamraw.so` `p_align=0x1000`).

## 8. License — được và không được copy

| Nguồn | License | Được làm gì |
|---|---|---|
| `dukus/digiCamControl` | **MIT** | Copy/translate code được, phải giữ copyright notice |
| `jaminxx-aha/ZPill` | **MIT** | Copy được, giữ notice |
| `subhashraveendran/aero-shutter` | **MIT** | Copy được |
| `erik-sutton95/OpenZCine` | **Apache-2.0** | Copy được, có NOTICE |
| `libgphoto2` | LGPL-2.1 | Chỉ link động; không copy code vào app |
| `AchooLuv/NikonLink`, `Wan-1230/N-link`, `big-watermalon/NikonLink` | **không ghi license** | **Không copy code**; chỉ đọc hành vi/tính năng để tham khảo |
| AeroCam (`com.forest.aerocam`) | app đóng | **Không copy code/smali**; chỉ dùng facts giao thức |
| CIPA DC-005 / ISO 15740 | chuẩn công khai | Dùng tự do |

→ Cách làm: viết mới, dựa trên facts + tài liệu chuẩn; nếu copy đoạn nào từ MIT thì ghi nguồn trong comment + file `NOTICE.md`.

## 9. Checklist thực thi (làm lần lượt, tick khi xong)

**P0 — Môi trường** ✅
- [x] Tải `commandlinetools-win-16111833_latest.zip` → `_aerocam/sdk/cmdline-tools/latest`
- [x] licenses accepted
- [x] Cài `platform-tools` (37.0.3), `platforms/android-36`, `build-tools/36.0.0`
- [x] `adb version` OK (`_aerocam/sdk/platform-tools/adb.exe`)

**P1 — Khung project** ✅
- [x] Gradle project `z30auto/` (Kotlin DSL), wrapper 8.14.8, `compileSdk 36`, `minSdk 29`, `targetSdk 36`
- [x] `./gradlew assembleDebug` OK → `app/build/outputs/apk/debug/app-debug.apk`
- [x] Verify `aapt2 dump badging`: `com.z30auto.app.debug`, targetSdk 36, label "Z30 Auto"
- [x] **Cài + chạy thử trên emulator Android 16 (API 36)**: app hiển thị đúng màn hình "Z30 Auto", không crash, không có log FATAL

**P1b — Môi trường kiểm thử tự động (emulator)** ✅
- [x] AVD `z30test`: `system-images;android-36;default;x86_64`, device `pixel_6`, accel WHPX
- [x] Emulator 37.3.10, boot headless ~55 s
- [x] Script một lệnh: `bash /g/Z30_APP/_aerocam/test/emu_test.sh` (boot → chờ → install → start → screenshot → log lỗi)
- [x] Ảnh kiểm chứng: `_aerocam/test/emu_home.png` (đã xem bằng vision: layout đúng, không cắt chữ)

**P2 — Tầng PTP (không UI)** ✅
- [x] `ptp/PtpCodes.kt` (container type, op/response/event/prop codes, Nikon private)
- [x] `ptp/PtpIo.kt` (`PtpReader`/`PtpWriter` little-endian, PTP string UTF-16, `buildPacket`)
- [x] `ptp/PtpIpClient.kt` — Init_Command → Init_Event → OpenSession, transaction (Cmd_Request → Start_Data/Data/End_Data → Cmd_Response), event thread (trả `Pong` cho `Ping`), `readDeviceInfo`, `getStorageIds`, `getObjectHandles`, `getObjectInfo`, `getPartialObject` (Ex → fallback chuẩn), `getDeviceProp`
- [x] `ptp/PtpData.kt` — parse `DeviceInfo` + `ObjectInfo`
- [x] **4 unit test JVM pass** với `FakeCameraServer` (socket thật trên 127.0.0.1): handshake, DeviceInfo (model/serial), StorageIDs/Handles/ObjectInfo, mã hoá gói + PTP string
- [x] **E2E trên emulator**: app Android → fake camera ở host qua **10.0.2.2:15740** → log: Init_Command OK, Init_Event OK, OpenSession OK, GetDeviceInfo, GetStorageIDs, storage 0x00010001 có 2 object; UI hiện "Đã kết nối Z30" + Model/Serial/Firmware
- [x] Ảnh kiểm chứng: `_aerocam/test/emu_connected.png`

**P3 — Tải file** ✅
- [x] `sync/PullEngine.kt` — `GetPartialObject` (Nikon Ex → fallback), chunk chọn được 256 KB / 1 MB / 4 MB, progress + cancel
- [x] `store/MediaStoreSink.kt` — JPEG/HEIF → `Pictures/Z30Auto`, MOV/MP4 → `Movies/Z30Auto`, còn lại (NEF) → `Pictures/Z30Auto` qua `MediaStore.Files`; dùng `IS_PENDING` và xoá entry nếu lỗi
- [x] `store/FileLedger.kt` — dedupe theo `filename:size`, lưu `files/z30auto/ledger.txt` (không Room, không cần KSP)
- [x] **Unit test**: tải 2 file đúng từng byte (contentEquals), lượt 2 skip hết, chunk 1000 B vẫn ghép đúng

**P4 — Tự động** ✅ (bản poll)
- [x] `sync/AutoPullService.kt` — foreground service `dataSync`, notification tiến trình + nút Dừng, tự reconnect backoff 2s→15s
- [x] Vòng quét 4 s: `GetStorageIDs` → `GetObjectHandles` → `GetObjectInfo` → tải file mới (ledger chặn file cũ)
- [x] UI: nút **Tự động nhận / Dừng tự động**, đếm Đã lưu/Bỏ qua/Lỗi, progress từng file
- [x] **E2E trên emulator**: 3 file (JPG 1,2 MB · NEF 300 KB · MOV 200 KB) — md5 trên máy ảo **khớp tuyệt đối** với dữ liệu gốc
- [x] **Event watcher `NikonGetEvent 0x90C7`**: hỏi mỗi 1 s, có `ObjectAdded` (0x4002) là quét ngay; poll 4 s làm lưới an toàn
- [x] **Resume giữa file**: tải vào `cache/pull/<tên>.<size>.part`, lần sau đọc `part.length()` và `GetPartialObject` tiếp từ offset đó; xong mới đẩy sang MediaStore rồi xoá part
- [x] Lọc loại file (Tất cả / JPG / RAW / Video) + giới hạn dung lượng (`SyncFilter`, lưu trong prefs)
- [x] Log cả sang Logcat (`adb logcat -s Z30Auto`) để debug trên máy thật

**P5 — Đóng gói dùng hằng ngày** ✅ (còn test trên máy thật)
- [x] Settings nhẹ trong màn chính: IP, chunk size (lưu SharedPreferences)
- [x] Icon + tên app riêng ("Z30 Auto"), theme tối
- [x] Keystore riêng `keystore/z30auto.jks` + `keystore.properties` (xem §14)
- [x] **Release build**: R8 + shrink, `app-release.apk` **2,26 MB**, đã verify chữ ký và **chạy thử trên emulator**: tự tải lại đủ 3 file, không crash
- [ ] Test 30 phút chụp liên tục với Z30 thật: pin, nhiệt, không mất file

**P6 — Tuỳ chọn sau**
- [ ] Thumbnail trong app, thông báo có ảnh mới
- [ ] USB-C PTP transport
- [ ] Live view / remote shutter

## 10. Rủi ro & cách xử lý

| Rủi ro | Xử lý |
|---|---|
| Z30 không tự join hotspot (profile "Connect to computer" khác chế độ smart device) | Test sớm ở P2; nếu fail → chuyển mode A (join AP của máy) + hướng dẫn cài đặt |
| Camera ngắt khi mở event socket sai thứ tự | Init_Command xong mới Init_Event, dùng đúng connectionNumber |
| Tải NEF lớn (25–30 MB) chậm/rớt | chunk 256 KB + resume theo offset, timeout mỗi chunk |
| Pin máy ảnh tụt (Wi-Fi luôn bật) | Cảnh báo trong UI; tự dừng khi pin < 15% (đọc property battery) |
| Điện thoại ngủ → mất socket | Foreground service + WifiLock/`WifiManager.MulticastLock` nếu cần |

## 11. Nhật ký

| Ngày | Việc | Kết quả |
|---|---|---|
| phiên này | Chốt yêu cầu (B, tải tất cả, mặc định, SDK OK) + viết handoff | ✅ |
| phiên này | Cài Android SDK (`_aerocam/sdk`): cmdline-tools 23.0.0, platform-tools 37.0.3, platform 36, build-tools 36.0.0 | ✅ log: `_aerocam/sdk_install*.log` |
| phiên này | Tải Gradle 8.14.8 (`_aerocam/tools/`) + tạo wrapper | ✅ |
| phiên này | Scaffold project + build APK đầu tiên | ✅ `BUILD SUCCESSFUL in 2m51s`, log `_aerocam/gradle_build2.log` |
| phiên này | Dựng emulator Android 16 (`z30test`) + cài & chạy app | ✅ boot ~55 s, `topResumedActivity` = MainActivity, ảnh `_aerocam/test/emu_home.png`, không crash |
| phiên này | Tự kiểm thử lại bằng 1 lệnh `_aerocam/test/emu_test.sh` (2 lần) | ✅ install Success, resumed ok, crash buffer trống |
| phiên này | P2: viết tầng PTP + 4 unit test với camera giả | ✅ BUILD SUCCESSFUL, 4/4 test pass |
| phiên này | E2E emulator ↔ fake camera (10.0.2.2:15740) | ✅ handshake + OpenSession + DeviceInfo + Storage/Handles; ảnh `test/emu_connected.png` |
| phiên này | P3: PullEngine + MediaStore + ledger + 3 unit test mới | ✅ 7/7 test pass |
| phiên này | P4: AutoPullService (foreground, poll 4 s) + UI counters/progress | ✅ |
| phiên này | E2E tải file thật trên emulator (debug) | ✅ JPG/NEF/MOV, md5 khớp gốc; ảnh `test/emu_synced.png` |
| phiên này | P5: keystore + release build (R8) | ✅ `app-release.apk` 2,26 MB, chữ ký `CN=Z30 Auto`; chạy thử trên emulator OK (`test/emu_release.png`) |
| phiên này | Dung lượng đã dùng | `_aerocam/sdk` 3.9 GB · `_aerocam/tools` 445 MB · `z30auto` 64 MB |

## 12. Ghim phiên bản & bài học (đừng đổi mà không thử lại)

| Thành phần | Phiên bản | Ghi chú |
|---|---|---|
| Gradle | **8.14.8** | đường dẫn `_aerocam/tools/gradle-8.14.8/bin/gradle` |
| AGP | **8.13.2** | AGP 9.x chưa dùng (breaking changes) |
| Kotlin | **2.4.21** | kèm plugin `org.jetbrains.kotlin.plugin.compose` cùng version |
| Compose BOM | **2026.06.01** | ⚠️ BOM ≥ `2026.09.00` (ui 1.12+/material3 1.4+/1.5) **yêu cầu AGP ≥ 9.1** ⇒ build fail với AGP 8.13.2 |
| compileSdk/targetSdk | 36 | minSdk 29 |
| core-ktx / activity-compose / lifecycle | 1.17.0 / 1.11.0 / 2.9.4 | |
| junit | 4.13.2 | `testImplementation`, cho unit test JVM |

Bài học:
- `sdkmanager` (bản mới) nhận tên gói dạng **`platforms/android-36`** (dấu `/`), không phải `platforms;android-36`.
- SDK mới nhất dùng repository XML v4 → AGP 8.13 chỉ hiểu tới v3, in warning “SDK XML version 4” (vô hại).
- Build chạy bằng: `bash z30auto/build.sh` (export JAVA_HOME + ANDROID_HOME rồi `./gradlew assembleDebug`).

## 13. Kiểm thử trên emulator

| Việc | Lệnh |
|---|---|
| Boot + test tất cả trong 1 lệnh | `bash /g/Z30_APP/_aerocam/test/emu_test.sh` |
| Boot tay (headless) | `_aerocam/sdk/emulator/emulator.exe -avd z30test -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect` |
| AVD khác | `avdmanager list device -c` → `avdmanager create avd -n ten -k "system-images;android-36;default;x86_64" -d pixel_6` |
| Tắt emulator | `_aerocam/sdk/platform-tools/adb.exe emu kill` |

- AVD hiện tại: `z30test` (pixel_6, Android 16/API 36, page size **4096**).
- App không có native lib ⇒ không cần test 16 KB; nếu sau này thêm lib thì cần image/flag 16 KB riêng.
- Emulator không test được PTP/IP với máy ảnh thật ⇒ phần P2+ phải test trên **điện thoại thật cùng Wi-Fi với Z30** (emulator vẫn dùng được để test UI + logic thuần).

### 13.1 Camera giả để test E2E (không cần máy ảnh)

| Việc | Lệnh |
|---|---|
| Chạy camera giả ở host | `python /g/Z30_APP/_aerocam/test/fake_camera.py` (nghe `127.0.0.1:15740`) |
| Trong app (emulator) | nhập IP **`10.0.2.2`** rồi bấm Kết nối (10.0.2.2 = loopback của host) |
| Log camera giả | `_aerocam/test/fake_camera.log` |
| Tắt camera giả | `netstat -ano | grep :15740` → `taskkill //F //PID <pid>` (Windows cho phép 2 process cùng bind ⇒ phải kill hết) |

Camera giả trả lời: Init_Command/Init_Event, OpenSession, GetDeviceInfo (model `Z30`, serial `6009876`, FW `C 1.20`), GetStorageIDs, GetObjectHandles, GetObjectInfo.

### 13.2 Bài học khi viết tầng PTP

- Payload `Cmd_Request` = 4 (dataPhaseInfo) + **2 (opcode) + 4 (txn)** = 10 byte trước params ⇒ khi parse phải so `body.size > 10 + n*4` (lần đầu viết 6 → đọc lỗi EOF).
- Kotlin: property `deviceInfo` sinh getter `getDeviceInfo()` ⇒ **không** đặt tên method `getDeviceInfo()` (clash) → dùng `readDeviceInfo()`.
- `ByteArray.size` là property, không phải `size()`.
- Python trên Windows: `sys.stdout.reconfigure(encoding="utf-8")` để in tiếng Việt.
- Git Bash: thêm `export MSYS_NO_PATHCONV=1` khi truyền đường dẫn kiểu `/sdcard/...` cho adb.

## 14. Ký release (keystore riêng)

- Keystore: `z30auto/keystore/z30auto.jks` (RSA 4096, hiệu lực 10.000 ngày), alias `z30auto`.
- Mật khẩu nằm trong `z30auto/keystore.properties` (đã `.gitignore` cùng `keystore/`, `*.jks`). **Mất keystore = không thể cập nhật đè bản cũ** ⇒ nên copy sang nơi khác (USB/1Password).
- Build: `bash z30auto/release.sh` → `app/build/outputs/apk/release/app-release.apk`.
- Verify: `_aerocam/sdk/build-tools/36.0.0/apksigner.bat verify --print-certs <apk>`
  - Cert hiện tại: `CN=Z30 Auto, O=Personal, C=VN` · SHA-256 `1929bf95…901117`
- Bản release dùng `applicationId` `com.z30auto.app` (debug là `…debug`) nên cài song song được.

## 15. Khi có Z30 thật — việc cần làm

1. Trên máy ảnh: `MENU → 網路選單 (Network) → 連接到電腦 (Connect to computer)` → tạo profile trỏ vào **hotspot điện thoại** (hoặc router nhà), chọn automatic IP.
2. Trên điện thoại: bật hotspot 2.4 GHz (Z30 chỉ 2.4 GHz) hoặc nối cùng router; mở app → nhập IP máy ảnh (thường `192.168.1.1` khi camera phát AP, hoặc IP do router cấp khi máy join mạng) → **Kết nối**.
3. Kiểm tra: thẻ hiện Model/Serial đúng; bấm **Tự động nhận**; chụp 1 kiểu → đo thời gian ảnh xuất hiện trong `Pictures/Z30Auto`.
4. Nếu `Init_Fail reason=0x1` ⇒ profile đang paired với GUID khác: xoá profile trên máy và tạo lại (xem `gphoto/libgphoto2#1314`).
5. Nếu tên file bị trùng trong gallery, xoá dữ liệu app để reset ledger (`adb shell pm clear com.z30auto.app`).

## 16. Việc còn lại (chưa làm)

- [x] **Tự dò IP** (`net/DiscoveryPlan.kt`, `SubnetScan.kt`, `CameraFinder.kt`): mDNS `_ptp._tcp`/`_ptpip._tcp` + quét TCP 15740 song song 48 luồng, sắp host theo khoảng cách tới IP máy; kiểm chứng bằng Init_Command thật.
- [x] **Tự nối Wi-Fi** (`net/WifiJoiner.kt`): `WifiNetworkSpecifier` + `bindProcessToNetwork`, gateway lấy từ LinkProperties; quyền `NEARBY_WIFI_DEVICES` (33+) / `ACCESS_FINE_LOCATION` (≤32).
- [x] **Tự chạy** (`BootReceiver.kt`): BOOT_COMPLETED, MY_PACKAGE_REPLACED, QUICKBOOT_POWERON + tự bật khi mở app (MainScreen `LaunchedEffect`); Android 15+ chặn dataSync-FGS từ boot → rơi về thông báo "Mở app để bật nhận ảnh" (`AutoPullService.notifyNeedsOpen`).
- [ ] **Test với Z30 thật** (mục §15) — việc duy nhất còn lại về tính năng; cần thiết bị.
- [ ] USB-C transport (PTP qua USB host) — chưa làm, cần máy thật để đối chiếu; Wi-Fi đã đủ nhanh cho JPEG/NEF.
- [ ] Thông báo riêng "vừa lưu ảnh mới" (hiện đã có notification foreground hiển thị số file mới).

## 16b. Bài học MediaStore (đừng lặp lại)

- Từ Android 11, `ContentResolver.delete()` chỉ **đưa file vào thùng rác**, dòng trong bảng `files` vẫn giữ `_data`.
  Insert lại đúng tên đó → `SQLiteConstraintException: UNIQUE constraint failed: files._data`
  → `save()` ném lỗi, sổ ghi không có dòng mới, app **tải lại file đó mãi** và sinh ra `TÊN (1).JPG`, `(2)`…
- Cách xử lý trong `MediaStoreSink`: xoá 2 lượt (lượt 2 xoá vĩnh viễn dòng đang ở thùng rác) rồi mới insert;
  query phải kèm `QUERY_ARG_MATCH_TRASHED/MATCH_PENDING = MATCH_INCLUDE` mới thấy dòng ẩn.
- Query của app **chỉ thấy dòng do chính package tạo**. Dòng do bản release (`com.z30auto.app`) tạo thì bản debug
  (`com.z30auto.app.debug`) không thấy → không dọn được. Vì vậy harness phải:
  `adb root` + `content delete --uri content://media/external/file --where "_data LIKE '%/Z30Auto/%'"` + `uninstall` bản release.
- Ô lọc/`Chunk` dùng `Row` thường sẽ bị Compose bóp còn ~10dp (chữ "Video" dựng đứng); dùng
  `Modifier.horizontalScroll` + `contentPadding` nhỏ cho chip.

## 17. Môi trường tự kiểm thử (đã chạy PASS)

| Thành phần | Đường dẫn | Việc |
|---|---|---|
| Camera giả | `_aerocam/test/fake_camera.py` (bản repo: `z30auto/tools/`) | PTP/IP :15740 + control API :8099 (`/state`, `/shot`, `/fault`, `/reset`) |
| Harness | `_aerocam/test/selftest.sh` (bản repo: `z30auto/tools/`) | build → emulator → camera giả → cài app → bật service → chụp + fault → md5 + ledger + crash |
| Ảnh | `_aerocam/test/selftest_screen.png` | màn hình app sau khi test |

Lần chạy gần nhất (`selftest_run16.log`): **18/18 PASS** (thêm tự dò IP + BootReceiver) — 3 file đồng bộ ban đầu, thêm 2 kiểu chụp (1 kiểu có fault 40% ×2 để test resume), **md5 khớp cả 5 file**, ledger 5/5, không còn part file, không crash. Logcat xác nhận event: `camera báo event: 0x4002, 0x4002, 0x4002`.

Chạy lại: `bash /g/Z30_APP/_aerocam/test/selftest.sh` (exit code = số mục FAIL).

### 17.1 Bài học khi viết harness (đừng lặp lại)

- `MSYS_NO_PATHCONV=1` thì các công cụ Windows (`curl -o`, `python`) **không hiểu** đường dẫn `/g/...` → phải dùng `G:/...`; còn `taskkill` phải viết `/F /PID` (không phải `//F`) vì đã tắt path conversion.
- `adb shell` **đọc stdin**: trong `while read ... done < file` phải thêm `< /dev/null` cho mọi lệnh adb, nếu không vòng lặp dừng sau 1 dòng.
- Service `exported=false` ⇒ `adb shell am start-foreground-service` bị `Permission Denial`. Đã thêm `app/src/debug/AndroidManifest.xml` override `exported=true` **chỉ cho bản debug** để test tự động; bản release vẫn đóng.
- Số liệu từ Windows (`python print`) có `
` → ghi file bằng `newline='
'` hoặc `tr -d '
'` trước khi so sánh.
- Nếu bản `com.z30auto.app` (release) đang chạy, nó cũng nối vào camera giả và tranh dữ liệu → harness phải `force-stop` nó trước.

## 18. Nhật ký kiểm thử bản APK phát hành (đang làm)

Mục tiêu: chạy chính file `Z30Auto-0.2.0.apk` (release, không debuggable) và để **người dùng ảo** bấm
từng nút thật trên màn hình (uiautomator) — không dùng adb can thiệp nội bộ như bản debug.
Script: `_aerocam/test/release_test.sh` (log: `release_run*.log`).

### 18.1 Lỗi phát hiện & đã sửa

| # | Hiện tượng | Nguyên nhân | Sửa |
|---|---|---|---|
| 1 | App tải lại 1 file mãi, sinh `TÊN (1).JPG`, `(2)`, `(3)`… | Android 11+: `delete()` chỉ đưa vào thùng rác, `_data` vẫn bị chiếm → `SQLiteConstraintException: UNIQUE constraint failed: files._data` khi insert lại | `MediaStoreSink`: xoá 2 lượt (lượt 2 xoá vĩnh viễn dòng trong thùng rác) trước khi insert; query kèm `MATCH_TRASHED/MATCH_PENDING = MATCH_INCLUDE` |
| 2 | MediaStore có dòng cũ do bản release tạo, bản debug không dọn được | Query chỉ thấy dòng do **cùng package** tạo | Harness: `adb root` + `content delete --where "_data LIKE '%/Z30Auto/%'"` + `uninstall` bản release |
| 3 | Bật công tắc "Tự nối Wi-Fi" thì không thấy ô mật khẩu | Toàn màn hình không cuộn được, thêm 2 ô nhập là tràn | `MainScreen`: phần trên `verticalScroll`, log cố định 150dp |
| 4 | Chip "Video" bị bóp dựng đứng | `Row` không `horizontalScroll`, Compose bóp còn ~10dp | `horizontalScroll` + `contentPadding` gọn cho chip |
| 5 | Test UI bấm trượt công tắc (không bật được) | Toạ độ bấm tính `width-70` nằm **ngoài** bounds của switch (`[869,1021][1006,1147]` → tâm x≈937) | `ui_xy ... switch`: tìm node `checkable="true"` cùng hàng với nhãn rồi bấm đúng tâm |
| 6 | Cả loạt bước UI fail dù app chạy đúng | Hàm `ui_wait_text` bị mất định nghĩa khi vá script | Định nghĩa lại; thêm `wake()` (đánh thức màn hình + bỏ khoá) trước mỗi lần đọc UI |
| 7 | Test resume không kích hoạt được sự cố | `/fault` chỉ trả thiếu byte (client tự xử lý, không đứt) | Thêm `POST /fault?mode=drop&count=1`: gửi nửa chunk rồi **cắt kết nối** → app phải tải tiếp từ offset |
| 8 | `screen_w` trả `1080x2400` → python `int()` lỗi → không bấm được gì | `awk -F'[:x] '` sai | `grep -oE '[0-9]+x[0-9]+' | cut -dx -f1` |

### 18.2 Kết quả các lần chạy

| Lần | Kết quả | Ghi chú |
|---|---|---|
| run1 | 900 s timeout | toạ độ công tắc sai + `screen_w` sai → mọi bước UI fail |
| run2 | 8 FAIL | sau khi sửa `screen_w`; lộ thêm lỗi toạ độ switch, `ui_wait_text` mất |
| run3 | 8 FAIL / ~45 PASS | chuyển ảnh, md5, bộ lọc, chunk, dừng/bật, tự dò, ledger đều PASS |
| run4 | 5 FAIL / ~50 PASS | còn: nhãn kết nối, kiểm chứng resume, ô mật khẩu, tự chạy |
| run5 | timeout | `ui_wait_text` mất định nghĩa → toàn bộ bước UI fail (đã sửa) |
| 9 | Bước "tự nối Wi-Fi" và "tự chạy" fail dù công tắc đã bấm | Bấm công tắc → app xin quyền **NEARBY_WIFI_DEVICES**, hộp thoại hệ thống đè lên app; `pm grant` không ăn với quyền này | Harness: `allow_dialogs()` bấm **ALLOW** như người dùng thật (bằng chứng: `pref: auto_wifi=true`) |
| 10 | Không chứng minh được resume | `/fault mode=drop` cắt ngay chunk đầu → chưa có byte nào trong `.part` nên phải tải lại từ 0 | Thêm `skip=N` (bỏ qua N lần đọc đầu); test dùng `skip=2` → bằng chứng `RESUME DSC_0100.JPG tai offset 524288` |
| 11 | Không tìm thấy log "tự chạy: bật nhận ảnh khi mở app" dù service có chạy | App ghi 1 dòng Logcat cho **mỗi gói PTP** (`data-in bắt đầu txn=…`), log bị đẩy khỏi buffer trong vài giây | `PtpIpClient`: dòng chi tiết gói chuyển sang `Log.d("Z30AutoPtp", …)`; log app chỉ còn sự kiện có nghĩa |

| 12 | Unit test JVM fail: `Method d in android.util.Log not mocked` | Thêm `Log.d` vào `PtpIpClient` (được test bằng JVM) | Đưa log chi tiết thành tham số `debugLog` (mặc định null); app truyền `Log.d`, test không truyền |
| 13 | Selftest báo "BootReceiver không chạy" dù đúng | `SharedPreferences.apply()` ghi bất đồng bộ; harness tắt app quá sớm | Chờ tới khi thấy `auto_boot` trong XML rồi mới force-stop (kèm bước PASS riêng) |
| 14 | Cả loạt bước UI fail, dump toàn text rỗng | Emulator chạy lâu → "System UI isn't responding" đè lên app | Harness khởi động lại **emulator** (4 GB / 4 core) và có `dismiss_anr()` bấm "Close app" |
| 15 | `taskkill /F /PID` báo `Invalid argument/option - 'F:/'` | Git Bash đổi `/F` thành đường dẫn khi không đặt `MSYS_NO_PATHCONV` | Dùng `taskkill //F //PID` (hoặc export `MSYS_NO_PATHCONV=1` như trong script) |

### 18.4 Kết quả cuối (bản phát hành)

- `release_run12.log`: **68/68 PASS** trên `Z30Auto-0.2.0.apk` (release, minify R8, không debug được) trong emulator sạch.
- `selftest_run20.log`: **21/21 PASS** trên bản debug (kiểm md5, ledger, part file, crash, tự dò, BootReceiver).
- Unit test: **25/25 PASS**.

Luồng đã kiểm chứng trên bản release bằng **thao tác người dùng thật** (uiautomator):

| Luồng | Bằng chứng |
|---|---|
| Cài & mở app, không crash | `pm list packages`, crash buffer trống |
| Nhập IP → **Kết nối** | log `Init_Command OK · camera="Z30 (fake)"`, màn hình "Đã kết nối" |
| **Tự động nhận** → tải ảnh có sẵn | 3 file về `Pictures/Z30Auto`, md5 khớp |
| Chụp thêm + mạng đứt giữa đường | `RESUME DSC_0100.JPG tai offset 524288` (tải tiếp, không tải lại) |
| Video | `VID_0001.MOV` về `Movies/Z30Auto`, md5 khớp |
| Bộ lọc JPG / Tất cả | NEF mới bị lọc khi chọn JPG; bỏ lọc thì về |
| Chunk 4M | file 1,5 MB về đúng md5 |
| Dừng / bật lại tự động | dừng thì không tải; bật lại thì tải tiếp |
| **Tìm** (tự dò IP, không nhập gì) | `tìm thấy máy ảnh: 10.0.2.2`, sau đó nhận đủ 10 file |
| **Tự nối Wi-Fi** (môi trường không có AP NIKON) | `pref auto_wifi=true`, log `không nối được Wi-Fi`, app **vẫn nhận ảnh** |
| **Tự chạy lại** | mở app là service chạy lại (qua `BOOT_COMPLETED`/`tự chạy`), ảnh mới vẫn về dù không bấm gì |
| Sổ ghi & độ bền | ledger 11/11, không `.part`, không crash, không ANR, không exception |

### 18.3 Trạng thái mới nhất

- run6: 8 FAIL (lộ hộp thoại quyền + resume chunk đầu + log ồn)
- run7: **1 FAIL / ~55 PASS** — chỉ còn bước "tự chạy" do log bị ngập; đã sửa log ồn
- Bằng chứng chạy được trên **bản release** (không debug): ảnh/video về đúng thư mục, md5 khớp 11 file,
  bộ lọc JPG/RAW đúng, Chunk 4M đúng, Dừng/Bật tự động đúng, tự dò IP ra `10.0.2.2`, resume từ offset 524288,
  ledger 11/11, không crash/ANR/exception.

