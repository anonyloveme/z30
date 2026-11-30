#!/usr/bin/env python3
"""Camera Nikon Z30 giả (PTP/IP) + API điều khiển để test tự động.

PTP/IP: 127.0.0.1:15740  (emulator vào bằng 10.0.2.2:15740)
Điều khiển (HTTP): 127.0.0.1:8099

API:
  GET  /state                        -> JSON: files, bytes_served, faults
  POST /shot?name=DSC_0010.JPG&size=800000&kind=jpg
                                     -> thêm 1 file mới (mô phỏng bấm máy) + event ObjectAdded
  POST /fault?percent=50&count=1     -> lần tải kế tiếp chỉ trả `percent`% số byte yêu cầu (test resume)
  POST /reset                        -> xoá hết file, ledger phía camera, faults
"""
import argparse
import json
import socket
import struct
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

try:
    import sys
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

PKT_NAMES = {
    1: "Init_Command_Request", 2: "Init_Command_Ack", 3: "Init_Event_Request",
    4: "Init_Event_Ack", 5: "Init_Fail", 6: "Cmd_Request", 7: "Cmd_Response",
    8: "Event", 9: "Start_Data", 10: "Data", 11: "Cancel", 12: "End_Data",
    13: "Ping", 14: "Pong",
}
OP_NAMES = {
    0x1001: "GetDeviceInfo", 0x1002: "OpenSession", 0x1003: "CloseSession",
    0x1004: "GetStorageIDs", 0x1005: "GetStorageInfo", 0x1006: "GetNumObjects",
    0x1007: "GetObjectHandles", 0x1008: "GetObjectInfo", 0x1009: "GetObject",
    0x100A: "GetThumb", 0x1015: "GetDevicePropValue", 0x101B: "GetPartialObject",
    0x95C1: "NikonGetPartialObjectEx", 0x90C7: "NikonGetEvent", 0x90C8: "NikonDeviceReady",
}

LOCK = threading.Lock()
STATE = {
    "model": "Z30",
    "serial": "6009876",
    "firmware": "C 1.20",
    "files": [],          # [{name, format, size, data}]
    "bytes_served": {},   # name -> bytes
    "events": [],         # [(code, param)] chờ app hỏi qua 0x90C7
    "fault_percent": 0,   # >0: chỉ trả percent% mỗi lần đọc (giả lập mạng chập)
    "fault_count": 0,     # số lần còn áp dụng
    "requests": 0,
}


def add_file(name: str, size: int, fmt: int = None, emit_event: bool = True):
    if fmt is None:
        fmt = 0x3801 if name.upper().endswith((".JPG", ".JPEG")) else (
            0x3000 if name.upper().endswith((".NEF", ".NRW")) else 0x300D)
    data = bytes((i * 7 + len(name)) % 256 for i in range(size))
    with LOCK:
        STATE["files"].append({"name": name, "format": fmt, "size": size, "data": data})
        handle = len(STATE["files"])
        if emit_event:
            STATE["events"].append((0x4002, handle))
    return handle


def reset():
    with LOCK:
        STATE["files"].clear()
        STATE["bytes_served"].clear()
        STATE["events"].clear()
        STATE["fault_percent"] = 0
        STATE["fault_count"] = 0
        STATE["drop_next"] = 0
        STATE["drop_skip"] = 0


# --------------------------------------------------------------- PTP helpers

def ptp_str(s: str) -> bytes:
    if not s:
        return b"\x00"
    chars = s + "\x00"
    return bytes([len(chars)]) + b"".join(struct.pack("<H", ord(c)) for c in chars)


def u32(v): return struct.pack("<I", v & 0xFFFFFFFF)
def u16(v): return struct.pack("<H", v & 0xFFFF)


def packet(ptype, payload):
    return struct.pack("<II", 8 + len(payload), ptype) + payload


def recv_exact(sock, n):
    buf = b""
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("peer đóng kết nối")
        buf += chunk
    return buf


def read_packet(sock):
    length, ptype = struct.unpack("<II", recv_exact(sock, 8))
    body = recv_exact(sock, length - 8) if length > 8 else b""
    return ptype, body


def device_info():
    out = bytearray()
    out += u16(100) + u32(0x0A) + u16(100) + ptp_str("") + u16(0)
    ops = [0x1001, 0x1002, 0x1003, 0x1004, 0x1007, 0x1008, 0x101B, 0x95C1, 0x90C7]
    out += u32(len(ops)) + b"".join(u16(o) for o in ops)
    events = [0x4002, 0x4003, 0x400C, 0x400D]
    out += u32(len(events)) + b"".join(u16(e) for e in events)
    props = [0x5001, 0x5003]
    out += u32(len(props)) + b"".join(u16(p) for p in props)
    out += u32(1) + u16(0x3801)
    out += u32(2) + u16(0x3801) + u16(0x3000)
    out += ptp_str("Nikon Corporation") + ptp_str(STATE["model"]) + ptp_str(STATE["firmware"]) + ptp_str(STATE["serial"])
    return bytes(out)


def object_info(handle, name, size, fmt):
    out = bytearray()
    out += u32(0x00010001) + u16(fmt) + u16(0) + u32(size)
    out += u16(0x3801) + u32(160_000) + u32(160) + u32(120)
    out += u32(5568) + u32(3712) + u32(24)
    out += u32(0) + u16(0) + u32(0) + u32(handle)
    out += ptp_str(name) + ptp_str("20261130T120000") + ptp_str("20261130T120000") + ptp_str("")
    return bytes(out)


def send_data(out, txn, data):
    out.write(packet(9, u32(txn) + u32(len(data))))
    out.write(packet(12, u32(txn) + data))
    out.flush()


def respond(out, txn, code=0x2001):
    out.write(packet(7, u16(code) + u32(txn)))
    out.flush()


def handle_ptp(addr, sock):
    try:
        ptype, body = read_packet(sock)
        print(f"[ptp] {addr} <- {PKT_NAMES.get(ptype, ptype)} ({len(body)}B)", flush=True)

        if ptype == 3:  # event channel
            sock.sendall(packet(4, b""))
            while True:
                ptype, _ = read_packet(sock)
                if ptype == 13:
                    sock.sendall(packet(14, b""))
            return
        if ptype != 1:
            return

        out = sock.makefile("wb")
        out.write(packet(2, u32(1) + bytes(16) + ptp_str(f"{STATE['model']} (fake)")))
        out.flush()

        while True:
            ptype, body = read_packet(sock)
            if ptype != 6:
                continue
            _, op, txn = struct.unpack("<IHI", body[:10])
            params = [struct.unpack("<I", body[i:i + 4])[0] for i in range(10, len(body), 4)]
            with LOCK:
                STATE["requests"] += 1
                files = list(STATE["files"])

            if op in (0x1002, 0x1003):
                respond(out, txn)
            elif op == 0x1001:
                send_data(out, txn, device_info())
                respond(out, txn)
            elif op == 0x1004:
                send_data(out, txn, u32(1) + u32(0x00010001))
                respond(out, txn)
            elif op == 0x1005:
                # StorageInfo: tối thiểu để app không lỗi
                info = u16(0x0004) + u16(0) + u16(0) + u32(0) + u32(0xFFFFFFFF) + u32(0xFFFFFFFF) + ptp_str("SD")
                send_data(out, txn, info)
                respond(out, txn)
            elif op == 0x1007:
                send_data(out, txn, u32(len(files)) + b"".join(u32(i + 1) for i in range(len(files))))
                respond(out, txn)
            elif op == 0x1008:
                h = params[0] if params else 1
                if 1 <= h <= len(files):
                    f = files[h - 1]
                    send_data(out, txn, object_info(h, f["name"], f["size"], f["format"]))
                    respond(out, txn)
                else:
                    respond(out, txn, 0x2019)
            elif op in (0x101B, 0x95C1):
                h = params[0] if params else 1
                if op == 0x101B:
                    offset, maximum = params[1], params[2]
                else:
                    offset = params[1] | (params[2] << 32)
                    maximum = params[3]
                if not (1 <= h <= len(files)):
                    respond(out, txn, 0x2019)
                    continue
                f = files[h - 1]
                print(f"[get] {f['name']} @{offset} +{maximum}", flush=True)
                with LOCK:
                    if STATE["fault_count"] > 0:
                        maximum = max(1, int(maximum * STATE["fault_percent"] / 100))
                        STATE["fault_count"] -= 1
                        print(f"[ptp] FAULT: trả {maximum}B cho {f['name']} @{offset}", flush=True)
                chunk = f["data"][offset:offset + maximum]
                with LOCK:
                    if STATE["drop_next"] > 0 and STATE["drop_skip"] > 0:
                        STATE["drop_skip"] -= 1     # bỏ qua N lần đọc đầu để app kịp ghi .part
                        drop = False
                    else:
                        drop = STATE["drop_next"] > 0
                        if drop:
                            STATE["drop_next"] -= 1
                if drop and chunk:
                    # Test resume: gửi một nửa rồi đóng kết nối (app phải tải tiếp từ offset)
                    half = len(chunk) // 2
                    print(f"[ptp] DROP: gửi {half}B rồi cắt kết nối cho {f['name']} @{offset}", flush=True)
                    with LOCK:
                        STATE["bytes_served"][f["name"]] = STATE["bytes_served"].get(f["name"], 0) + half
                    send_data(out, txn, chunk[:half])
                    raise ConnectionAbortedError("drop để test resume")
                with LOCK:
                    STATE["bytes_served"][f["name"]] = STATE["bytes_served"].get(f["name"], 0) + len(chunk)
                send_data(out, txn, chunk)
                respond(out, txn)
            elif op == 0x90C7:
                with LOCK:
                    evs = STATE["events"]
                    STATE["events"] = []
                payload = b"".join(u16(c) + u32(p) for c, p in evs)
                send_data(out, txn, payload)
                respond(out, txn)
            else:
                print(f"[ptp] <- {OP_NAMES.get(op, hex(op))} -> OperationNotSupported", flush=True)
                respond(out, txn, 0x2005)
    except Exception as exc:  # noqa: BLE001
        print(f"[ptp] {addr} kết thúc: {exc}", flush=True)
    finally:
        try:
            sock.close()
        except Exception:
            pass


# ------------------------------------------------------------- control HTTP

class Control(BaseHTTPRequestHandler):
    def _json(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("content-type", "application/json")
        self.send_header("content-length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):  # noqa: N802
        u = urlparse(self.path)
        if u.path == "/state":
            with LOCK:
                self._json({
                    "files": [{"name": f["name"], "size": f["size"], "format": f["format"]} for f in STATE["files"]],
                    "bytes_served": STATE["bytes_served"],
                    "events_pending": len(STATE["events"]),
                    "fault_percent": STATE["fault_percent"],
                    "fault_count": STATE["fault_count"],
                    "requests": STATE["requests"],
                })
        else:
            self._json({"error": "not found"}, 404)

    def do_POST(self):  # noqa: N802
        u = urlparse(self.path)
        q = parse_qs(u.query)
        if u.path == "/shot":
            name = q.get("name", ["DSC_0001.JPG"])[0]
            size = int(q.get("size", ["800000"])[0])
            handle = add_file(name, size)
            print(f"[ctl] shot {name} ({size}B) -> handle {handle}", flush=True)
            self._json({"ok": True, "handle": handle})
        elif u.path == "/fault":
            mode = q.get("mode", ["short"])[0]
            percent = int(q.get("percent", ["50"])[0])
            count = int(q.get("count", ["1"])[0])
            with LOCK:
                if mode == "drop":
                    STATE["drop_next"] = count      # cắt kết nối giữa đường (test resume)
                    STATE["drop_skip"] = int(q.get("skip", ["0"])[0])
                else:
                    STATE["fault_percent"] = percent
                    STATE["fault_count"] = count    # trả thiếu byte (test chịu lỗi)
            print(f"[ctl] fault mode={mode} {percent}% x{count}", flush=True)
            self._json({"ok": True})
        elif u.path == "/reset":
            reset()
            print("[ctl] reset", flush=True)
            self._json({"ok": True})
        else:
            self._json({"error": "not found"}, 404)

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--ptp-port", type=int, default=15740)
    ap.add_argument("--api-port", type=int, default=8099)
    ap.add_argument("--files", type=int, default=2, help="số file có sẵn lúc khởi động")
    args = ap.parse_args()

    for i in range(args.files):
        add_file("DSC_%04d.JPG" % (i + 1), 400_000, emit_event=False)
    add_file("DSC_%04d.NEF" % (args.files + 1), 300_000, emit_event=False)

    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", args.ptp_port))
    srv.listen(8)

    api = ThreadingHTTPServer(("127.0.0.1", args.api_port), Control)
    threading.Thread(target=api.serve_forever, daemon=True).start()

    print(f"[fake] PTP/IP :{args.ptp_port} · control :{args.api_port} · {len(STATE['files'])} file sẵn có", flush=True)
    while True:
        sock, addr = srv.accept()
        threading.Thread(target=handle_ptp, args=(addr, sock), daemon=True).start()
