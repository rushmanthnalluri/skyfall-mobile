import json
import os
import threading
import unittest
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest.mock import patch
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from companion.skyfall_studio.server import ReverseHubState, make_http_handler


@contextmanager
def serve(handler):
    with ThreadingHTTPServer(("127.0.0.1", 0), handler) as srv:
        worker = threading.Thread(target=srv.serve_forever, daemon=True)
        worker.start()
        try:
            yield f"http://127.0.0.1:{srv.server_port}/v1/chat/completions"
        finally:
            srv.shutdown()
            worker.join()


class VoicePlannerTest(unittest.TestCase):
    def test_relay_opt_in_and_distinct_credentials(self):
        seen = []

        class Model(BaseHTTPRequestHandler):
            def do_POST(self):
                seen.append((self.headers.get("Authorization"), json.loads(self.rfile.read(int(self.headers["Content-Length"])))))
                self.send_response(200)
                self.end_headers()
                self.wfile.write(json.dumps({"choices": [{"message": {"content": '{"action":"back"}'}}]}).encode())

        with serve(Model) as model, serve(make_http_handler(ReverseHubState())) as url:
            body = {"model": "small", "messages": []}
            request = Request(url, data=json.dumps(body).encode())
            with patch.dict(os.environ, {"SKYFALL_PLANNER_URL": model, "SKYFALL_STUDIO_TOKEN": ""}):
                with self.assertRaises(HTTPError) as error:
                    urlopen(request)
                self.assertEqual(404, error.exception.code)
                os.environ.update(SKYFALL_STUDIO_TOKEN="test-phone", SKYFALL_PLANNER_KEY="test-desktop")
                with self.assertRaises(HTTPError) as error:
                    urlopen(request)
                self.assertEqual(401, error.exception.code)
                request.add_header("Authorization", "Bearer test-phone")
                with urlopen(request) as response:
                    self.assertIn('back', json.load(response)["choices"][0]["message"]["content"])
                self.assertEqual([("Bearer test-desktop", body)], seen)
