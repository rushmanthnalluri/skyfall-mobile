"""Synchronous & async Skyfall client targeting Local HTTP, Local WebSocket, and ADB."""

from __future__ import annotations

import asyncio
import base64
import json
import urllib.error
import urllib.parse
import urllib.request
import uuid
from typing import Any, AsyncIterator, Dict, List, Optional

from .ws_proto import OP_BINARY, connect_websocket


class SkyfallRpcError(RuntimeError):
    """Raised when Skyfall returns an error status envelope."""


class SkyfallClient:
    """High-level client for Skyfall Portal HTTP + WebSocket APIs."""

    def __init__(
        self,
        host: str = "127.0.0.1",
        http_port: int = 8080,
        ws_port: int = 8081,
        token: str = "",
        timeout: float = 15.0,
    ):
        self.host = host
        self.http_port = http_port
        self.ws_port = ws_port
        self.token = token
        self.timeout = timeout

    @property
    def _url_host(self) -> str:
        return f"[{self.host}]" if ":" in self.host and not self.host.startswith("[") else self.host

    @property
    def base_http_url(self) -> str:
        return f"http://{self._url_host}:{self.http_port}"

    @property
    def base_ws_url(self) -> str:
        return f"ws://{self._url_host}:{self.ws_port}/?" + urllib.parse.urlencode({"token": self.token})

    def _http_request(
        self,
        http_method: str,
        path: str,
        body: Optional[Dict[str, Any]] = None,
        require_auth: bool = True,
    ) -> Any:
        url = f"{self.base_http_url}/{path.lstrip('/')}"
        headers: Dict[str, str] = {}
        if require_auth and self.token:
            headers["Authorization"] = f"Bearer {self.token}"

        data: Optional[bytes] = None
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"

        req = urllib.request.Request(url, data=data, headers=headers, method=http_method)
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                parsed = json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as err:
            try:
                err_body = err.read().decode("utf-8", errors="replace")
            finally:
                err.close()
            try:
                parsed_err = json.loads(err_body)
                message = parsed_err.get("error", err_body) if isinstance(parsed_err, dict) else err_body
                raise SkyfallRpcError(f"HTTP {err.code}: {message}") from err
            except json.JSONDecodeError as je:
                raise SkyfallRpcError(f"HTTP {err.code}: {err_body}") from je

        except (UnicodeError, json.JSONDecodeError) as err:
            raise SkyfallRpcError("Skyfall returned an invalid JSON response") from err
        if not isinstance(parsed, dict) or parsed.get("status") not in ("success", "error"):
            raise SkyfallRpcError("Skyfall returned an invalid response envelope")
        if parsed.get("status") == "error":
            raise SkyfallRpcError(parsed.get("error", "Unknown error"))
        return parsed.get("result")

    def ping(self) -> Dict[str, Any]:
        return self._http_request("GET", "ping", require_auth=False)

    def version(self) -> str:
        return str(self._http_request("GET", "version"))

    def state(self, full: bool = False, filter_small: bool = True) -> Dict[str, Any]:
        route = "state_full" if full else "state"
        return self._http_request("GET", f"{route}?filter={'true' if filter_small else 'false'}")

    def tree(self, full: bool = False, filter_small: bool = True) -> Dict[str, Any]:
        route = "a11y_tree_full" if full else "a11y_tree"
        return self._http_request("GET", f"{route}?filter={'true' if filter_small else 'false'}")

    def phone_state(self) -> Dict[str, Any]:
        return self._http_request("GET", "phone_state")

    def packages(self) -> List[Dict[str, Any]]:
        return self._http_request("GET", "packages")

    def screenshot(self, hide_overlay: bool = True) -> bytes:
        b64 = self._http_request("GET", f"screenshot?hideOverlay={'true' if hide_overlay else 'false'}")
        return base64.b64decode(b64)

    def tap(self, x: float, y: float) -> Dict[str, Any]:
        return self._http_request("POST", "tap", {"x": x, "y": y})

    def tap_index(self, index: int) -> Dict[str, Any]:
        return self._http_request("POST", "tap", {"index": index})

    def swipe(self, start_x: float, start_y: float, end_x: float, end_y: float, duration_ms: int = 300) -> Dict[str, Any]:
        return self._http_request(
            "POST",
            "swipe",
            {"startX": start_x, "startY": start_y, "endX": end_x, "endY": end_y, "duration": duration_ms},
        )

    def global_action(self, action_id: int) -> Dict[str, Any]:
        return self._http_request("POST", "global", {"action": action_id})

    def launch_app(self, package: str, activity: Optional[str] = None, stop_before_launch: bool = False) -> Dict[str, Any]:
        payload: Dict[str, Any] = {"package": package, "stopBeforeLaunch": stop_before_launch}
        if activity:
            payload["activity"] = activity
        return self._http_request("POST", "app", payload)

    def stop_app(self, package: str) -> Dict[str, Any]:
        return self._http_request("POST", "app/stop", {"package": package})

    def deep_links(self, package: str) -> Dict[str, Any]:
        return self._http_request("POST", "app/deep-links", {"package": package})

    def resolve_deep_link(self, package: str, deep_link: str, action: str = "android.intent.action.VIEW") -> Dict[str, Any]:
        return self._http_request("POST", "app/deep-link/resolve", {"package": package, "deepLink": deep_link, "action": action})

    def open_deep_link(self, deep_link: str, package: Optional[str] = None) -> Dict[str, Any]:
        payload: Dict[str, Any] = {"deepLink": deep_link}
        if package:
            payload["package"] = package
        return self._http_request("POST", "app/deep-link", payload)

    def type_text(self, text: str, clear: bool = True) -> Dict[str, Any]:
        b64 = base64.b64encode(text.encode("utf-8")).decode("ascii")
        return self._http_request("POST", "keyboard/input", {"base64_text": b64, "clear": clear})

    def clear_text(self) -> Dict[str, Any]:
        return self._http_request("POST", "keyboard/clear", {})

    def send_key(self, key_code: int) -> Dict[str, Any]:
        return self._http_request("POST", "keyboard/key", {"key_code": key_code})

    def clipboard_get(self) -> str:
        return str(self._http_request("GET", "clipboard/get"))

    def clipboard_set(self, text: str) -> Dict[str, Any]:
        return self._http_request("POST", "clipboard/set", {"text": text})

    def files_list(self, path: str = "") -> Dict[str, Any]:
        return self._http_request("POST", "files/list", {"path": path})

    def files_upload(self, path: str, data: bytes) -> Dict[str, Any]:
        b64 = base64.b64encode(data).decode("ascii")
        return self._http_request("POST", "files/upload", {"path": path, "data": b64})

    def sms_capabilities(self) -> Dict[str, Any]:
        return self._http_request("POST", "sms/capabilities", {})

    def sms_send(self, phone_number: str, message: str, delivery_report: bool = False) -> Dict[str, Any]:
        return self._http_request(
            "POST",
            "sms/send",
            {"phone_number": phone_number, "message": message, "delivery_report": delivery_report},
        )

    async def ws_rpc(self, method: str, params: Optional[Dict[str, Any]] = None) -> Any:
        ws = await connect_websocket(self.base_ws_url, timeout=self.timeout)
        req_id = str(uuid.uuid4())
        clock = asyncio.get_running_loop().time
        deadline = clock() + self.timeout
        try:
            await asyncio.wait_for(
                ws.send_text(json.dumps({"id": req_id, "method": method, "params": params or {}})),
                timeout=self.timeout,
            )
            while True:
                frame = await asyncio.wait_for(ws.recv(), timeout=deadline - clock())
                if frame is None:
                    raise SkyfallRpcError("WebSocket closed before response")
                if frame.opcode == OP_BINARY:
                    if len(frame.payload) >= 36 and frame.payload[:36].decode("utf-8", errors="ignore").strip() == req_id:
                        return frame.payload[36:]
                    continue
                try:
                    msg = json.loads(frame.text)
                except (ValueError, UnicodeError):
                    continue
                if not isinstance(msg, dict) or str(msg.get("id")) != req_id:
                    continue
                if msg.get("status") == "error":
                    raise SkyfallRpcError(msg.get("error", "RPC error"))
                return msg.get("result")
        finally:
            await ws.close()

    async def stream_events(self, rpc_envelope: bool = False) -> AsyncIterator[Dict[str, Any]]:
        url = self.base_ws_url + ("&eventFormat=rpc" if rpc_envelope else "")
        ws = await connect_websocket(url, timeout=self.timeout)
        try:
            while True:
                frame = await ws.recv()
                if frame is None:
                    break
                if frame.opcode == OP_BINARY:
                    continue
                yield json.loads(frame.text)
        finally:
            await ws.close()
