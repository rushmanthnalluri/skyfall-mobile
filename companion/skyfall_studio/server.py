"""Skyfall Studio: Reverse WebSocket hub + local HTTP web control deck."""

from __future__ import annotations

import argparse
import asyncio
import json
import threading
import time
import uuid
from collections import deque
from dataclasses import dataclass, field
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Deque, Dict, Optional
from urllib.parse import parse_qs, urlparse

from .planner import relay
from ..skyfall_sdk import SkyfallAdbBridge, SkyfallClient
from ..skyfall_sdk.ws_proto import AsyncWsConnection, compute_accept_key, read_http_headers

UI_HTML_PATH = Path(__file__).with_name("ui.html")
# Match the reverse WebSocket message limit so valid file uploads still work.
MAX_CONTROL_BODY_BYTES = 40 * 1024 * 1024


@dataclass
class ConnectedDevice:
    device_id: str
    device_name: str
    country: str
    connected_at: float
    conn: AsyncWsConnection
    pending: Dict[str, asyncio.Future] = field(default_factory=dict)


class ReverseHubState:
    """Thread-safe hub managing reverse-connected Skyfall Android devices and live event logs."""

    def __init__(self, loop: Optional[asyncio.AbstractEventLoop] = None):
        self.loop = loop
        self.devices: Dict[str, ConnectedDevice] = {}
        self.events: Deque[Dict[str, Any]] = deque(maxlen=250)
        self.signals: Deque[Dict[str, Any]] = deque(maxlen=512)
        self.adb_client: Optional[SkyfallClient] = None
        self.adb_device_id: Optional[str] = None

    def list_devices(self) -> list[Dict[str, Any]]:
        out = [
            {
                "id": d.device_id,
                "name": d.device_name,
                "country": d.country,
                "transport": "reverse_ws",
                "connectedAt": d.connected_at,
            }
            for d in self.devices.copy().values()
        ]
        if self.adb_client is not None and self.adb_device_id:
            out.append(
                {
                    "id": self.adb_device_id,
                    "name": f"ADB ({self.adb_device_id})",
                    "country": "",
                    "transport": "adb_local",
                    "connectedAt": time.time(),
                }
            )
        return out

    async def handle_reverse_client(
        self,
        reader: asyncio.StreamReader,
        writer: asyncio.StreamWriter,
    ) -> None:
        try:
            req_line, headers = await read_http_headers(reader)
        except Exception:
            writer.close()
            return

        ws_key = headers.get("sec-websocket-key")
        if not ws_key:
            writer.write(b"HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n")
            await writer.drain()
            writer.close()
            return

        accept = compute_accept_key(ws_key)
        resp = (
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Accept: {accept}\r\n\r\n"
        )
        writer.write(resp.encode("ascii"))
        await writer.drain()

        conn = AsyncWsConnection(reader, writer, is_client=False)
        path_id = req_line.split(" ")[1].strip("/").split("/")[-1] if " " in req_line else ""
        device_id = headers.get("x-device-id") or path_id or str(uuid.uuid4())[:8]
        device_name = headers.get("x-device-name") or "Android Device"
        country = headers.get("x-device-country") or ""

        device = ConnectedDevice(
            device_id=device_id,
            device_name=device_name,
            country=country,
            connected_at=time.time(),
            conn=conn,
        )
        self.devices[device_id] = device
        self.events.appendleft(
            {
                "deviceId": device_id,
                "type": "UPLINK_CONNECTED",
                "timestamp": int(time.time() * 1000),
                "payload": {"name": device_name},
            }
        )

        try:
            while True:
                frame = await conn.recv()
                if frame is None:
                    break
                msg = json.loads(frame.text)
                msg_id = msg.get("id")
                if msg_id is not None and str(msg_id) in device.pending:
                    fut = device.pending.pop(str(msg_id))
                    if not fut.done():
                        fut.set_result(msg)
                else:
                    method = msg.get("method")
                    params = msg.get("params", {})
                    if method == "events/device" and isinstance(params, dict):
                        self.events.appendleft({**params, "deviceId": device_id})
                    elif method in ("webrtc/offer", "webrtc/answer", "webrtc/ice", "stream/stopped",
                                    "stream/ready", "stream/error") and isinstance(params, dict):
                        if self.devices.get(device_id) is device:
                            self.signals.append({"deviceId": device_id, "type": method, "payload": params})
                    elif method:
                        self.events.appendleft(
                            {
                                "deviceId": device_id,
                                "type": method,
                                "timestamp": int(time.time() * 1000),
                                "payload": params,
                            }
                        )
        except Exception:
            pass
        finally:
            was_current = self.devices.get(device_id) is device
            if was_current:
                del self.devices[device_id]
            for fut in device.pending.values():
                if not fut.done():
                    fut.set_exception(ConnectionError("Device disconnected"))
            device.pending.clear()
            await conn.close()
            if was_current and device_id not in self.devices:
                self.events.appendleft(
                    {
                        "deviceId": device_id,
                        "type": "UPLINK_DISCONNECTED",
                        "timestamp": int(time.time() * 1000),
                        "payload": {},
                    }
                )

    async def rpc_call(
        self,
        device_id: str,
        method: str,
        params: Optional[Dict[str, Any]] = None,
        timeout: float = 20.0,
    ) -> Any:
        if device_id == self.adb_device_id and self.adb_client is not None:
            return await self.adb_client.ws_rpc(method, params or {})

        device = self.devices.get(device_id)
        if device is None:
            raise KeyError(f"Device not connected: {device_id}")
        req_id = str(uuid.uuid4())
        loop = asyncio.get_running_loop()
        fut = loop.create_future()
        device.pending[req_id] = fut
        try:
            await device.conn.send_text(
                json.dumps({"id": req_id, "method": method, "params": params or {}})
            )
            resp = await asyncio.wait_for(fut, timeout=timeout)
        finally:
            device.pending.pop(req_id, None)
            if not fut.done():
                fut.cancel()
            elif not fut.cancelled():
                fut.exception()  # a disconnect can race the write before wait_for starts
        if resp.get("status") == "error":
            raise RuntimeError(resp.get("error", "Device RPC error"))
        return resp.get("result")

    def connect_adb_device(self, http_port: int = 8080, ws_port: int = 8081) -> Dict[str, Any]:
        adb = SkyfallAdbBridge()
        devs = [d for d in adb.devices() if d.state == "device"]
        if not devs:
            raise RuntimeError("No authorized ADB device detected")
        adb.serial = devs[0].serial
        adb.forward_ports(http_port, ws_port)
        token = adb.fetch_token()
        self.adb_client = SkyfallClient(http_port=http_port, ws_port=ws_port, token=token)
        self.adb_device_id = f"adb:{devs[0].serial}"
        return {"deviceId": self.adb_device_id, "model": devs[0].model}


def make_http_handler(hub: ReverseHubState):
    class StudioHttpHandler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def _send_json(self, code: int, data: Any) -> None:
            raw = json.dumps(data).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def do_GET(self) -> None:
            parsed = urlparse(self.path)
            if parsed.path in ("/", "/index.html"):
                html = UI_HTML_PATH.read_bytes()
                self.send_response(HTTPStatus.OK)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(html)))
                self.end_headers()
                self.wfile.write(html)
                return
            if parsed.path == "/api/devices":
                self._send_json(200, {"devices": hub.list_devices()})
                return
            if parsed.path == "/api/signals":
                query = parse_qs(parsed.query)
                device = query.get("deviceId", [""])[0]
                session = query.get("sessionId", [""])[0]
                if not device or not session:
                    self._send_json(400, {"error": "deviceId and sessionId are required"})
                    return
                frames = [frame for frame in list(hub.signals)
                          if frame["deviceId"] == device and frame["payload"].get("sessionId") == session]
                self._send_json(200, {"signals": frames})
                return
            if parsed.path == "/api/events":
                self._send_json(200, {"events": list(hub.events)})
                return
            self._send_json(404, {"error": "Not found"})

        def do_POST(self) -> None:
            if self.path == "/v1/chat/completions":
                return relay(self)
            origin = self.headers.get("Origin")
            if origin and origin != "http://" + self.headers.get("Host", ""):
                self._send_json(403, {"error": "Cross-origin control is disabled"})
                return
            parsed = urlparse(self.path)
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 <= length <= MAX_CONTROL_BODY_BYTES:
                    self._send_json(413, {"status": "error", "error": "Invalid request size"})
                    return
                body = json.loads(self.rfile.read(length).decode("utf-8")) if length else {}
                if not isinstance(body, dict):
                    raise ValueError("Expected an object")
            except (ValueError, UnicodeError):
                self._send_json(400, {"status": "error", "error": "Expected a JSON object"})
                return

            if parsed.path == "/api/adb/connect":
                try:
                    info = hub.connect_adb_device()
                    self._send_json(200, {"status": "success", "result": info})
                except Exception as exc:
                    self._send_json(400, {"status": "error", "error": str(exc)})
                return

            if parsed.path == "/api/rpc":
                device_id = body.get("deviceId", "")
                method = body.get("method", "")
                params = body.get("params", {})
                if not isinstance(device_id, str) or not device_id.strip() or not isinstance(method, str) or not method.strip():
                    self._send_json(400, {"status": "error", "error": "deviceId and method are required"})
                    return
                if not isinstance(params, dict):
                    self._send_json(400, {"status": "error", "error": "params must be an object"})
                    return
                if hub.loop is None:
                    self._send_json(500, {"status": "error", "error": "Async loop unavailable"})
                    return
                # Allow Android time to present the screen capture prompt.
                timeout = 40.0 if method == "stream/start" else 20.0
                fut = asyncio.run_coroutine_threadsafe(
                    hub.rpc_call(device_id, method, params, timeout=timeout),
                    hub.loop,
                )
                try:
                    res = fut.result(timeout=timeout + 5.0)
                    self._send_json(200, {"status": "success", "result": res})
                except Exception as exc:
                    self._send_json(400, {"status": "error", "error": str(exc)})
                return

            self._send_json(404, {"error": "Not found"})

    return StudioHttpHandler


async def start_reverse_ws_server(hub: ReverseHubState, host: str = "0.0.0.0", port: int = 8765):
    hub.loop = asyncio.get_running_loop()
    return await asyncio.start_server(hub.handle_reverse_client, host, port)


def run_studio(http_port: int = 8899, reverse_ws_port: int = 8765) -> None:
    hub = ReverseHubState()
    loop = asyncio.new_event_loop()
    hub.loop = loop

    httpd = ThreadingHTTPServer(("127.0.0.1", http_port), make_http_handler(hub))
    http_thread = threading.Thread(target=httpd.serve_forever, daemon=True)
    http_thread.start()

    async def runner():
        srv = await start_reverse_ws_server(hub, "0.0.0.0", reverse_ws_port)
        print(f"Skyfall Studio Web UI   -> http://127.0.0.1:{http_port}")
        print(f"Skyfall Reverse Uplink  -> ws://0.0.0.0:{reverse_ws_port}/ws/{{deviceId}}")
        async with srv:
            await srv.serve_forever()

    try:
        loop.run_until_complete(runner())
    except KeyboardInterrupt:
        pass
    finally:
        httpd.shutdown()


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description="Skyfall Studio Server")
    ap.add_argument("--http-port", type=int, default=8899)
    ap.add_argument("--ws-port", type=int, default=8765)
    args = ap.parse_args()
    run_studio(http_port=args.http_port, reverse_ws_port=args.ws_port)
