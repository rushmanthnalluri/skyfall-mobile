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
