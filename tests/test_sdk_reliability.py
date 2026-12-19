import asyncio
import contextlib
import io
import unittest
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock, patch
from urllib.parse import parse_qs, urlsplit

from companion import skyfall_cli
from companion.skyfall_sdk import SkyfallClient
from companion.skyfall_sdk.ws_proto import AsyncWsConnection, OP_CONT, OP_PING, OP_TEXT, encode_ws_frame
from companion.skyfall_studio.server import ConnectedDevice, ReverseHubState


class CliReliabilityTests(unittest.TestCase):
    def test_invalid_input_does_not_open_a_device_connection(self):
        cases = (["tap", "1"], ["tap", "1", "2", "--index", "3"],
                 ["tap", "nan", "2"], ["tap", "--index", "-1"], ["key", "unknown"])
        for args in cases:
            with self.subTest(args=args), patch.object(skyfall_cli, "_resolve_client") as resolve:
                with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as err:
                    skyfall_cli.main(args)
                self.assertEqual(err.exception.code, 2)
                resolve.assert_not_called()

    def test_nonlocal_host_never_uses_adb_defaults(self):
        args = SimpleNamespace(host="phone.example", token="", no_adb=False, http_port=8080, ws_port=8081)
        with patch.object(skyfall_cli, "SkyfallAdbBridge") as adb:
            self.assertEqual(skyfall_cli._resolve_client(args).token, "")
            adb.assert_not_called()

    def test_websocket_url_quotes_ipv6_and_round_trips_explicit_token(self):
        client = SkyfallClient(host="::1", token="needs escaping +/?")
        self.assertEqual(client.base_http_url, "http://[::1]:8080")
        parsed = urlsplit(client.base_ws_url)
        self.assertEqual(parsed.hostname, "::1")
        self.assertEqual(parse_qs(parsed.query), {"token": ["needs escaping +/?"]})


class ProtocolReliabilityTests(unittest.IsolatedAsyncioTestCase):
    async def test_ping_between_fragments_keeps_message_intact(self):
        reader = asyncio.StreamReader()
        writer = Mock()
        writer.drain = AsyncMock()
        connection = AsyncWsConnection(reader, writer, is_client=True)
        first = bytearray(encode_ws_frame(b"hello", OP_TEXT))
        first[0] &= 0x7f
        reader.feed_data(bytes(first) + encode_ws_frame(b"ping", OP_PING) +
                         encode_ws_frame(b" world", OP_CONT))
        frame = await connection.recv()
        self.assertEqual((frame.opcode, frame.text), (OP_TEXT, "hello world"))
        writer.write.assert_called_once()
        reader.feed_eof()
        self.assertIsNone(await connection.recv())
        writer.close.assert_called_once()

    async def test_failed_studio_send_does_not_leave_pending_request(self):
        hub = ReverseHubState()
        conn = SimpleNamespace(send_text=AsyncMock(side_effect=ConnectionError("disconnected")))
        hub.devices["test"] = device = ConnectedDevice("test", "test phone", "", 0.0, conn)
        with self.assertRaises(ConnectionError):
            await hub.rpc_call("test", "state")
        self.assertEqual(device.pending, {})

class RpcDeadlineTests(unittest.IsolatedAsyncioTestCase):
    async def test_unsolicited_events_do_not_extend_rpc_deadline(self):
        async def next_event():
            await asyncio.sleep(0.012)
            return SimpleNamespace(opcode=OP_TEXT, text='{"method":"events/device"}')

        ws = SimpleNamespace(recv=next_event, send_text=AsyncMock(), close=AsyncMock())
        with patch("companion.skyfall_sdk.client.connect_websocket", new=AsyncMock(return_value=ws)):
            task = asyncio.create_task(SkyfallClient(timeout=0.05).ws_rpc("state"))
            try:
                done, _ = await asyncio.wait({task}, timeout=0.3)
                self.assertIn(task, done, "unrelated events kept the RPC open past its deadline")
                with self.assertRaises(TimeoutError):
                    task.result()
            finally:
                if not task.done():
                    task.cancel()
                    with contextlib.suppress(asyncio.CancelledError):
                        await task
        ws.close.assert_awaited_once()

    async def test_non_object_rpc_frames_do_not_break_active_request(self):
        ws = SimpleNamespace(close=AsyncMock())
        request_id = ""
        frames = iter(("[]", None))

        async def capture(message):
            nonlocal request_id
            import json
            request_id = json.loads(message)["id"]

        async def next_frame():
            import json
            payload = next(frames)
            return SimpleNamespace(opcode=OP_TEXT, text=payload if payload else json.dumps(
                {"id": request_id, "status": "success", "result": 42}
            ))

        ws.send_text = capture
        ws.recv = next_frame
        with patch("companion.skyfall_sdk.client.connect_websocket", new=AsyncMock(return_value=ws)):
            self.assertEqual(await SkyfallClient().ws_rpc("state"), 42)
