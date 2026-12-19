"""Pure-stdlib RFC-6455 WebSocket client and asyncio server helpers for Skyfall."""

from __future__ import annotations

import asyncio
import base64
import hashlib
import os
import struct
from dataclasses import dataclass
from typing import Dict, Optional, Tuple
from urllib.parse import urlparse

_WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

OP_CONT = 0x0
OP_TEXT = 0x1
OP_BINARY = 0x2
OP_CLOSE = 0x8
OP_PING = 0x9
OP_PONG = 0xA
# Accommodates Skyfall’s bounded APK/file transfers and base64 overhead.
_MAX_MESSAGE = 40 * 1024 * 1024


@dataclass
class WsFrame:
    opcode: int
    payload: bytes

    @property
    def text(self) -> str:
        return self.payload.decode("utf-8", errors="replace")


def compute_accept_key(sec_websocket_key: str) -> str:
    digest = hashlib.sha1((sec_websocket_key.strip() + _WS_GUID).encode("ascii")).digest()
    return base64.b64encode(digest).decode("ascii")


def encode_ws_frame(payload: bytes, opcode: int = OP_TEXT, mask: bool = False) -> bytes:
    fin_opcode = 0x80 | (opcode & 0x0F)
    length = len(payload)
    mask_bit = 0x80 if mask else 0x00

    header = bytearray([fin_opcode])
    if length < 126:
        header.append(mask_bit | length)
    elif length < 65536:
        header.append(mask_bit | 126)
        header.extend(struct.pack("!H", length))
    else:
        header.append(mask_bit | 127)
        header.extend(struct.pack("!Q", length))

    if mask:
        mask_key = os.urandom(4)
        header.extend(mask_key)
        masked = bytes(b ^ mask_key[i % 4] for i, b in enumerate(payload))
        return bytes(header) + masked
    return bytes(header) + payload


async def _read_wire_frame(reader: asyncio.StreamReader) -> Optional[tuple[bool, WsFrame]]:
    try:
        head = await reader.readexactly(2)
    except asyncio.IncompleteReadError as err:
        if not err.partial:
            return None
        raise

    b1, b2 = head
    fin = bool(b1 & 0x80)
    opcode = b1 & 0x0F
    masked = bool(b2 & 0x80)
    length = b2 & 0x7F
    if length == 126:
        length = struct.unpack("!H", await reader.readexactly(2))[0]
    elif length == 127:
        length = struct.unpack("!Q", await reader.readexactly(8))[0]
    if length > _MAX_MESSAGE or (opcode >= OP_CLOSE and (not fin or length > 125)):
        raise ConnectionError("Invalid WebSocket frame length")

    mask_key = await reader.readexactly(4) if masked else b""
    data = await reader.readexactly(length) if length else b""
    if masked:
        data = bytes(b ^ mask_key[i % 4] for i, b in enumerate(data))
    return fin, WsFrame(opcode, data)


async def read_http_headers(reader: asyncio.StreamReader) -> Tuple[str, Dict[str, str]]:
    """Reads the HTTP request/status line and headers up to the blank CRLF line."""
    raw_first = await reader.readline()
    if not raw_first:
        raise EOFError("Connection closed before HTTP header")
    first_line = raw_first.decode("latin-1").strip()
    headers: Dict[str, str] = {}
    while True:
        line = await reader.readline()
        if not line or line in (b"\r\n", b"\n"):
            break
        text = line.decode("latin-1").strip()
        if ":" in text:
            k, v = text.split(":", 1)
            headers[k.strip().lower()] = v.strip()
    return first_line, headers


class AsyncWsConnection:
    """Bidirectional asyncio WebSocket connection wrapper."""

    def __init__(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter, is_client: bool):
        self.reader = reader
        self.writer = writer
        self.is_client = is_client
        self._closed = False
        self._write_lock = asyncio.Lock()

    async def send_text(self, text: str) -> None:
        if self._closed:
            raise ConnectionError("WebSocket closed")
        frame = encode_ws_frame(text.encode("utf-8"), opcode=OP_TEXT, mask=self.is_client)
        async with self._write_lock:
            self.writer.write(frame)
            await self.writer.drain()

    async def send_pong(self, payload: bytes = b"") -> None:
        if self._closed:
            return
        frame = encode_ws_frame(payload, opcode=OP_PONG, mask=self.is_client)
        async with self._write_lock:
            self.writer.write(frame)
            await self.writer.drain()

    async def recv(self) -> Optional[WsFrame]:
        fragments = bytearray()
        message_opcode: Optional[int] = None
        while not self._closed:
            result = await _read_wire_frame(self.reader)
            if result is None:
                self._closed = True
                self.writer.close()
                if message_opcode is not None:
                    raise ConnectionError("WebSocket closed mid-message")
                return None
            fin, frame = result
            if frame.opcode == OP_PING:
                await self.send_pong(frame.payload)
                continue
            if frame.opcode == OP_PONG:
                continue
            if frame.opcode == OP_CLOSE:
                await self.close()
                return None
            if frame.opcode in (OP_TEXT, OP_BINARY) and message_opcode is None:
                if fin:
                    return frame
                message_opcode = frame.opcode
            elif frame.opcode != OP_CONT or message_opcode is None:
                raise ConnectionError("Unexpected WebSocket fragment")
            if len(fragments) + len(frame.payload) > _MAX_MESSAGE:
                raise ConnectionError("WebSocket message too large")
            fragments.extend(frame.payload)
            if fin:
                return WsFrame(message_opcode, bytes(fragments))
        return None

    async def close(self) -> None:
        if self._closed:
            return
        self._closed = True
        try:
            async with self._write_lock:
                self.writer.write(encode_ws_frame(b"", opcode=OP_CLOSE, mask=self.is_client))
                await self.writer.drain()
        except Exception:
            pass
        try:
            self.writer.close()
        except Exception:
            pass


async def connect_websocket(
    url: str,
    headers: Optional[Dict[str, str]] = None,
    timeout: float = 10.0,
) -> AsyncWsConnection:
    """Opens a ws:// WebSocket connection using asyncio."""
    parsed = urlparse(url)
    if parsed.scheme not in ("ws", "wss"):
        raise ValueError(f"Unsupported WebSocket scheme: {parsed.scheme}")
    host = parsed.hostname or "127.0.0.1"
    port = parsed.port or (443 if parsed.scheme == "wss" else 80)
    path = parsed.path or "/"
    if parsed.query:
        path = f"{path}?{parsed.query}"

    ssl_ctx = True if parsed.scheme == "wss" else None
    reader, writer = await asyncio.wait_for(
        asyncio.open_connection(host, port, ssl=ssl_ctx),
        timeout=timeout,
    )

    key = base64.b64encode(os.urandom(16)).decode("ascii")
    req_headers = {
        "Host": f"{host}:{port}",
        "Upgrade": "websocket",
        "Connection": "Upgrade",
        "Sec-WebSocket-Key": key,
        "Sec-WebSocket-Version": "13",
    }
    if headers:
        req_headers.update(headers)

    raw_req = f"GET {path} HTTP/1.1\r\n" + "".join(
        f"{k}: {v}\r\n" for k, v in req_headers.items()
    ) + "\r\n"
    try:
        writer.write(raw_req.encode("ascii"))
        await asyncio.wait_for(writer.drain(), timeout=timeout)
        status_line, resp_headers = await asyncio.wait_for(read_http_headers(reader), timeout=timeout)
        if status_line.split()[1:2] != ["101"]:
            raise ConnectionError(f"WebSocket handshake rejected: {status_line}")
        expected = compute_accept_key(key)
        if resp_headers.get("sec-websocket-accept", "") != expected:
            raise ConnectionError("Invalid Sec-WebSocket-Accept header")
    except (Exception, asyncio.CancelledError):
        writer.close()
        raise
    return AsyncWsConnection(reader, writer, is_client=True)
