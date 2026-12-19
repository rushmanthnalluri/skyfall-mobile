import asyncio
import json
import socket
import threading
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from http.server import BaseHTTPRequestHandler, HTTPServer

from companion.skyfall_sdk import SkyfallAdbBridge, SkyfallClient, SkyfallRpcError
from companion.skyfall_sdk.ws_proto import connect_websocket
from companion.skyfall_studio.server import ReverseHubState, make_http_handler, start_reverse_ws_server


def _free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


class SkyfallCompanionTests(unittest.TestCase):
    def test_adb_content_query_parser(self) -> None:
        raw = 'Row: 0 result={"status":"success","result":"skf_1234"}'
        parsed = SkyfallAdbBridge.parse_content_query_output(raw)
        self.assertEqual(parsed["status"], "success")
        self.assertEqual(parsed["result"], "skf_1234")

    def test_http_client_success_and_error_envelopes(self) -> None:
        port = _free_port()

        class FakeHandler(BaseHTTPRequestHandler):
            def log_message(self, format, *args):
                return

            def do_GET(self):
                if self.path == "/ping":
                    payload = json.dumps({"status": "success", "result": {"app": "Skyfall"}}).encode()
                    self.send_response(200)
                elif self.headers.get("Authorization") != "Bearer skf_secret":
                    payload = json.dumps({"status": "error", "error": "Unauthorized"}).encode()
                    self.send_response(401)
                else:
                    payload = json.dumps({"status": "success", "result": "1.0.0"}).encode()
                    self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

        srv = HTTPServer(("127.0.0.1", port), FakeHandler)
        t = threading.Thread(target=srv.serve_forever, daemon=True)
        t.start()
        try:
            unauth = SkyfallClient(host="127.0.0.1", http_port=port, token="wrong")
            self.assertEqual(unauth.ping()["app"], "Skyfall")
            with self.assertRaises(SkyfallRpcError):
                unauth.version()

            auth = SkyfallClient(host="127.0.0.1", http_port=port, token="skf_secret")
            self.assertEqual(auth.version(), "1.0.0")
        finally:
            srv.shutdown()
            srv.server_close()

    def test_studio_reports_invalid_rpc_input_and_stays_available(self) -> None:
        hub = ReverseHubState()
        with HTTPServer(("127.0.0.1", 0), make_http_handler(hub)) as server:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            base = f"http://127.0.0.1:{server.server_port}"
            try:
                for data in (b"{", b"[]", b'{"deviceId":"phone","method":"state","params":[]}'):
                    with self.subTest(data=data), self.assertRaises(HTTPError) as err:
                        urlopen(Request(base + "/api/rpc", data=data, method="POST"), timeout=2)
                    with err.exception as response:
                        self.assertEqual(response.code, 400)
                        self.assertEqual(json.load(response)["status"], "error")
                with urlopen(base + "/api/devices", timeout=2) as response:
                    self.assertEqual(json.load(response), {"devices": []})
            finally:
                server.shutdown()
                thread.join(timeout=2)

    def test_reverse_uplink_hub_rpc_and_event_forwarding(self) -> None:
        ws_port = _free_port()
        http_port = _free_port()

        async def scenario():
            hub = ReverseHubState()
            server = await start_reverse_ws_server(hub, "127.0.0.1", ws_port)

            ws_client = await connect_websocket(
                f"ws://127.0.0.1:{ws_port}/ws/pixel-9",
                headers={
                    "X-Device-ID": "pixel-9",
                    "X-Device-Name": "Google Pixel 9",
                    "X-Device-Country": "US",
                },
            )

            # Give hub a moment to register device
            await asyncio.sleep(0.05)
            self.assertEqual(len(hub.list_devices()), 1)
            self.assertEqual(hub.list_devices()[0]["id"], "pixel-9")

            # Device sends unsolicited event
            await ws_client.send_text(
                json.dumps(
                    {
                        "method": "events/device",
                        "params": {
                            "type": "NOTIFICATION_POSTED",
                            "timestamp": 1700000000000,
                            "payload": {"package": "dev.example", "title": "Alert"},
                        },
                    }
                )
            )
            await asyncio.sleep(0.05)
            self.assertTrue(any(e["type"] == "NOTIFICATION_POSTED" for e in hub.events))

            # Keep media negotiation out of the notification log and isolate viewers.
            for session in ("one", "two"):
                await ws_client.send_text(json.dumps({
                    "method": "webrtc/offer",
                    "params": {"sessionId": session, "sdp": "test description"},
                }))
            await asyncio.sleep(0.05)
            self.assertFalse(any(e["type"] == "webrtc/offer" for e in hub.events))

            # Device answers an RPC dispatched by the hub
            async def device_responder():
                frame = await ws_client.recv()
                req = json.loads(frame.text)
                self.assertEqual(req["method"], "state")
                await ws_client.send_text(
                    json.dumps(
                        {
                            "id": req["id"],
                            "status": "success",
                            "result": {"phoneState": {"packageName": "dev.skyfall.portal"}},
                        }
                    )
                )

            responder_task = asyncio.create_task(device_responder())
            res = await hub.rpc_call("pixel-9", "state", {"filter": True})
            await responder_task
            self.assertEqual(res["phoneState"]["packageName"], "dev.skyfall.portal")

            # Verify Studio HTTP API returns devices
            from http.server import ThreadingHTTPServer

            httpd = ThreadingHTTPServer(("127.0.0.1", http_port), make_http_handler(hub))
            http_thread = threading.Thread(target=httpd.serve_forever, daemon=True)
            http_thread.start()
            try:
                import urllib.request

                with urllib.request.urlopen(f"http://127.0.0.1:{http_port}/api/devices") as resp:
                    devs = json.loads(resp.read().decode())
                    self.assertEqual(devs["devices"][0]["name"], "Google Pixel 9")
                endpoint = f"http://127.0.0.1:{http_port}/api/signals?deviceId=pixel-9&sessionId="
                with urllib.request.urlopen(endpoint + "two") as resp:
                    signals = json.loads(resp.read())["signals"]
                    self.assertEqual([s["payload"]["sessionId"] for s in signals], ["two"])
                with urllib.request.urlopen(endpoint + "unknown") as resp:
                    self.assertEqual(json.loads(resp.read())["signals"], [])
            finally:
                httpd.shutdown()
                httpd.server_close()

            await ws_client.close()
            server.close()
            await server.wait_closed()

        asyncio.run(scenario())


if __name__ == "__main__":
    unittest.main()
