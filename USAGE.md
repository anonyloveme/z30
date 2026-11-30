# Hướng dẫn sử dụng — Z30 Auto

Mục đích: **chụp ảnh bằng Nikon Z30 → ảnh tự động nằm trong điện thoại**, không cần cắm cáp, không cần bấm gì trên máy ảnh sau khi đã thiết lập.

```
┌──────────────┐   Wi-Fi (PTP/IP, TCP 15740)   ┌───────────────────────────┐
│  Nikon Z30   │ ────────────────────────────▶ │  Z30 Auto (Android)       │
│  chụp ảnh    │   app hỏi "có ảnh mới?"       │  phát hiện → tải → lưu    │
└──────────────┘   rồi tải file về            └───────────────────────────┘
                                                          │
                                        ┌─────────────────┴─────────────────┐
                                        │ Pictures/Z30Auto (JPG, NEF)       │
                                        │ Movies/Z30Auto   (MOV, MP4)       │
                                        └───────────────────────────────────┘
```

## 1. Cần có

- Nikon Z30 (máy khác dòng Z cũng có thể chạy nhưng **chưa test**).
- Điện thoại **Android 10 trở lên** (app targetSdk 36).
- App cài từ file `Z30Auto-0.2.0.apk` trong repo này.

## 2. Chuẩn bị kết nối (chọn 1 trong 2 cách)

### Cách B — khuyến nghị: máy ảnh vào hotspot/router của bạn

Ưu điểm: **điện thoại vẫn có internet** trong khi nhận ảnh.

1. Điện thoại: bật hotspot **2.4 GHz** (Z30 chỉ hỗ trợ 2.4 GHz), hoặc dùng chung router Wi-Fi nhà.
2. Máy ảnh: `MENU → 網路選單 (Network) → 連接到電腦 (Connect to computer) → 建立設定檔 (Create profile)`
3. Chọn tên Wi-Fi của hotspot/router → nhập mật khẩu → chọn lấy IP tự động (DHCP).
4. Trên máy ảnh chọn profile vừa tạo để **kết nối**. Máy ảnh sẽ hiện trạng thái đã kết nối.
5. Ghi lại **địa chỉ IP** máy ảnh nhận được (thường xem ở màn hình kết nối của máy; hoặc tìm trong danh sách thiết bị của router).

### Cách A — máy ảnh phát Wi-Fi riêng (nhanh, nhưng mất internet)

1. Máy ảnh: `MENU → 連接至智慧型裝置 (Connect to smart device) → Wi-Fi 連接 → 建立 Wi-Fi 連接`.
2. Màn hình máy hiện **SSID** (dạng `NIKON Z30_xxxxxxxx`) và **mật khẩu**.
3. Điện thoại: vào Cài đặt Wi-Fi, nối vào SSID đó bằng mật khẩu trên màn hình.
4. IP máy ảnh trong chế độ này luôn là **`192.168.1.1`**.

> Khi dùng cách A, điện thoại **không có internet** (4G vẫn dùng được nếu nhà mạng hỗ trợ song song). Muốn vừa nhận ảnh vừa online thì dùng cách B.

## 3. Cài app

1. Tải `Z30Auto-0.2.0.apk` trong repo → mở trên điện thoại.
2. Android sẽ hỏi cho phép "Cài từ nguồn không xác định" → bật cho ứng dụng đang mở file (Files/Chrome…).
3. Cài xong, mở app **Z30 Auto**.

## 4. Lần đầu chạy — 6 bước

| Bước | Thao tác | Kết quả mong đợi |
|---|---|---|
| 1 | Bật Wi-Fi điện thoại, nối đúng mạng như mục 2 | Điện thoại cùng mạng với máy ảnh |
| 2 | Mở app, nhập IP vào ô **“IP máy ảnh”** | Cách A: `192.168.1.1` · Cách B: IP router cấp cho máy ảnh |
| 3 | Bấm **Kết nối** | Thẻ thông tin hiện `Model: Z30`, `Serial`, `Firmware`, `Op hỗ trợ…`; dòng trạng thái: `Đã kết nối Z30` |
| 4 | Cấp quyền **thông báo** khi Android hỏi | Cần cho notification tiến trình |
| 5 | Bấm **Tự động nhận** | Nút đổi thành **Dừng tự động**; notification “Z30 Auto · Đang chờ ảnh mới…” |
| 6 | Chụp thử 1 kiểu | Sau ~1–3 giây ảnh xuất hiện trong `Pictures/Z30Auto`, số **Đã lưu** tăng lên |

> **Lần đầu tiên app sẽ tải toàn bộ ảnh đang có trên thẻ** (vì sổ ghi còn trống), không phải chỉ ảnh mới. Thẻ càng nhiều ảnh thì lần đầu càng lâu. Từ lần sau chỉ tải ảnh mới.

Từ lúc này, mỗi lần chụp:

```
bấm máy → ảnh ghi lên thẻ → app phát hiện (~0,3–1,5 s) → tải về (JPEG ~0,5 s/ảnh, NEF ~2–5 s) → có trong thư viện ảnh
```

## 4b. Chế độ "bật là xong" (3 công tắc tự động)

Bật 3 công tắc trong thẻ **Tự động** để khỏi phải nhập gì mỗi lần:

| Công tắc | Việc nó làm |
|---|---|
| **Tự dò IP máy ảnh** | Mỗi lần không kết nối được IP đã lưu, app tự tìm máy ảnh trong mạng: hỏi mDNS `_ptp._tcp` rồi quét cổng **15740** trên 254 địa chỉ (song song, ~2–5 giây). Tìm thấy thì tự lưu IP và kết nối. Cũng có nút **Tìm** để dò ngay. |
| **Tự nối Wi-Fi máy ảnh** | Tự nối vào AP của máy ảnh. Nhập **SSID bắt đầu bằng** (mặc định `NIKON`) và **mật khẩu** hiện trên màn hình máy ảnh. App dùng `WifiNetworkSpecifier` nên không cần bạn vào Cài đặt Wi-Fi; traffic PTP/IP được buộc đi qua mạng của máy ảnh. Cần quyền Wi-Fi (`NEARBY_WIFI_DEVICES` trên Android 13+). |
| **Tự chạy lại khi khởi động máy / mở app** | Sau khi khởi động lại điện thoại hoặc mở app, app tự bật lại "Tự động nhận" mà không cần bấm. |

> ⚠️ **Android 15 trở lên** không cho app tự bật service nền kiểu `dataSync` ngay từ lúc khởi động máy. Khi đó app để lại thông báo **"Mở app để bật nhận ảnh tự động"** — bấm vào là chạy (một lần cho mỗi lần khởi động máy). Từ Android 14 trở xuống thì tự bật được luôn.

Nhờ 3 công tắc này, thao tác thường ngày chỉ còn: **chụp ảnh**. (Lần đầu vẫn nên mở app kiểm tra đã kết nối đúng.)

## 5. Đọc màn hình chính

| Thành phần | Ý nghĩa |
|---|---|
| `IP máy ảnh` | Địa chỉ máy ảnh, được lưu lại cho lần sau |
| **Kết nối** / **Ngắt** | Mở/đóng phiên PTP/IP |
| **Tự động nhận** / **Dừng tự động** | Bật/tắt service nhận ảnh nền |
| Dòng trạng thái | `Chưa kết nối` · `Đang kết nối …` · `Đã kết nối Z30` · `Mất kết nối, đang thử lại…` |
| `Model / Serial / Firmware / Op hỗ trợ` | Thông tin đọc từ máy ảnh — có nghĩa là đang nói chuyện được với máy |
| `Đã lưu` | Số file đã tải về trong phiên này |
| `Bỏ qua` | File đã có trong sổ (đã tải trước đó) nên không tải lại |
| `Lọc bỏ` | File bị bỏ vì không khớp bộ lọc `Nhận:` |
| `Lỗi` | Số file tải lỗi (máy bận, rớt mạng…) — app sẽ thử lại ở vòng sau |
| `Đang tải <tên> · x%` + thanh tiến trình | File đang tải |
| `Chunk: 256K / 1M / 4M` | Kích thước mỗi lần đọc. Wi-Fi yếu chọn 256K; mạng tốt chọn 4M cho nhanh |
| `Nhận: Tất cả / JPG / RAW / Video` | Lọc loại file sẽ tải |
| `Log` | Nhật ký chi tiết (xem mục 7) |

## 6. Cài đặt được lưu lại

- IP máy ảnh, kích thước chunk, bộ lọc loại file, GUID của điện thoại.
- Sổ file đã tải (`ledger.txt` trong bộ nhớ riêng của app) → không tải trùng.

Muốn **tải lại từ đầu** (ví dụ sau khi đổi thẻ nhớ hoặc muốn kéo lại toàn bộ): xoá dữ liệu app.

```bash
adb shell pm clear com.z30auto.app      # hoặc: Cài đặt Android → Ứng dụng → Z30 Auto → Xoá dữ liệu
```

## 7. Đọc Log (khi cần kiểm tra)

Các dòng log thường gặp và ý nghĩa:

| Log | Ý nghĩa |
|---|---|
| `kết nối tới 192.168.1.1:15740 …` | Bắt đầu mở phiên PTP/IP |
| `Init_Command OK · connection=1 · camera="Z30" · guid=…` | Máy ảnh chấp nhận, đã bắt tay |
| `Init_Event OK` | Kênh sự kiện mở thành công |
| `OpenSession OK (id=1)` | Đã mở phiên làm việc |
| `storage 0x00010001: 120 object` | Thẻ nhớ có 120 file |
| `tải DSC_0123.JPG (2800 KB, image/jpeg)` | Bắt đầu tải 1 file |
| `xong DSC_0123.JPG` | Tải xong, đã lưu vào thư viện ảnh |
| `camera báo event: 0x4002` | Máy ảnh báo “vừa có ảnh mới” (đường bắt nhanh) |
| `tiếp tục DSC_0123.NEF từ 524288/24000000` | Đang tải tiếp file dở (resume) |
| `camera bận, để lượt sau: …` | Máy ảnh đang bận (ghi ảnh/xem ảnh) → tự thử lại |
| `vòng quét lỗi: …` + `Mất kết nối, đang thử lại…` | Rớt Wi-Fi → tự kết nối lại (2 s → 4 s → 8 s → 15 s) |

Xem log nhanh bằng máy tính (bản debug):

```bash
adb logcat -s Z30Auto
```

## 8. Xử lý sự cố

| Hiện tượng | Nguyên nhân thường gặp | Cách xử lý |
|---|---|---|
| `Kết nối thất bại: Connection refused` | Máy ảnh không ở chế độ PTP/IP, hoặc đang bận (SnapBridge đang giữ kết nối, đang ghi video) | Đóng SnapBridge, kiểm tra máy đang ở `連接到電腦` hoặc Wi-Fi smart device, thử lại |
| `Camera từ chối Init (Init_Fail reason=0x00000001)` | Profile mạng trên máy đã “pair” với một GUID khác | Trên máy ảnh: xoá profile mạng rồi tạo lại, sau đó kết nối lại |
| Kết nối được nhưng `0 object` | Thẻ chưa có ảnh, hoặc đang ở chế độ xem/khác | Chụp 1 kiểu rồi bấm **Dừng tự động** → **Tự động nhận** |
| Ảnh không về dù đã chụp | Bộ lọc `Nhận:` đang loại loại file đó; hoặc file đã có trong sổ | Chọn `Nhận: Tất cả`; kiểm tra `Bỏ qua` có tăng |
| Ảnh về nhưng tên có `(1)`, `(2)` | Trong thư viện đã có file cùng tên từ lần trước | Bình thường — Android tự đổi tên; xoá dữ liệu app nếu muốn sạch |
| Tải rất chậm | Wi-Fi 2.4 GHz yếu / xa; chunk lớn | Đến gần máy ảnh, đổi `Chunk` = 256K |
| Điện thoại mất internet khi nhận ảnh | Đang dùng Cách A (AP của máy ảnh) | Chuyển sang Cách B (máy ảnh vào hotspot/router) |
| Pin máy ảnh tụt nhanh | Wi-Fi của máy bật liên tục | Tắt **Dừng tự động** khi không chụp; sạc dự phòng |
| Log: `tìm thấy máy ảnh` mãi không có | Máy ảnh chưa bật Wi-Fi/PTP-IP, hoặc điện thoại khác mạng | Kiểm tra máy ảnh đang ở `連接到電腦`/Wi-Fi smart device; bấm **Tìm** lại |
| Log: `yêu cầu nối Wi-Fi bị từ chối` / `không nối được Wi-Fi` | Thiếu quyền Wi-Fi, sai mật khẩu, hoặc SSID không khớp tiền tố | Cấp quyền Wi-Fi cho app; xem lại SSID/mật khẩu trên màn hình máy ảnh |
| Sau khi khởi động lại máy, không tự nhận ảnh | Android 15+ chặn tự bật nền | Bấm thông báo "Mở app để bật nhận ảnh tự động", hoặc mở app |
| Ảnh cũ bị tải lại thành `TÊN (1).JPG` | Đã **Xoá dữ liệu** app (sổ ghi trống) nhưng ảnh cũ còn trong thư viện | App tự dọn bản trùng khi tải lại; nếu còn, xoá thư mục `Pictures/Z30Auto` rồi tải lại |

## 9. Luồng bên trong app (cho người muốn hiểu kỹ)

```
AutoPullService (foreground)
  └─ loop mỗi 1 s:
       ├─ NikonGetEvent 0x90C7  ── có ObjectAdded (0x4002)? ──► quét ngay
       └─ nếu đã 4 s chưa quét (dự phòng) ────────────────────► quét
             └─ PullEngine.syncOnce()
                  ├─ GetStorageIDs
                  ├─ với mỗi storage: GetObjectHandles
                  ├─ với mỗi handle: GetObjectInfo (tên, size, loại)
                  │    ├─ đã có trong ledger (tên:size)?  → bỏ qua
                  │    ├─ không khớp bộ lọc?              → lọc bỏ
                  │    └─ còn lại: tải vào cache/pull/<tên>.<size>.part
                  │         GetPartialObject(handle, offset, chunk)  (Nikon Ex nếu hỗ trợ)
                  │         offset += số byte nhận được (resume nếu đứt)
                  ├─ xong: MediaStore insert → Pictures/Z30Auto | Movies/Z30Auto
                  └─ ghi ledger + notification tiến trình
```

## 10. Trạng thái kiểm thử

- Đã test tự động với **máy ảnh giả** trên emulator Android 16 (18 mục, tất cả PASS): 5/5 file về đúng **md5** kể cả khi mạng bị chập 40% (resume), ledger 5/5, **tự dò ra camera khi không nhập IP**, **BootReceiver tự bật lại**, không crash, không còn file thừa `(1)`.
- **Chưa test với Z30 thật.** Nếu gặp lỗi, gửi log (`adb logcat -s Z30Auto`) hoặc mô tả hiện tượng — xem `handoff.md §15` để biết checklist kiểm tra trên máy thật.
