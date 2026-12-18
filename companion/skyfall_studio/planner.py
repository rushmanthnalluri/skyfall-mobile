"""Opt-in, fixed-destination relay for the on-device task planner."""
import hmac
import json
import os
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def relay(handler):
    token = os.getenv("SKYFALL_STUDIO_TOKEN", "")
    endpoint = os.getenv("SKYFALL_PLANNER_URL", "")
    if not token or not endpoint:
        return handler._send_json(404, {"error": "Planner disabled"})
    auth = handler.headers.get("Authorization", "")
    if not hmac.compare_digest(auth.encode(), ("Bearer " + token).encode()):
        return handler._send_json(401, {"error": "Studio token required"})
    try:
        url = urlsplit(endpoint)
        local = url.hostname in ("localhost", "127.0.0.1", "::1")
        if not url.hostname or url.username or url.query or url.fragment or not (
            url.scheme == "https" or (local and url.scheme == "http")
        ):
            raise ValueError()
        size = int(handler.headers.get("Content-Length", "0"))
        if not 0 < size <= 12 * 1024 * 1024:
            return handler._send_json(413, {"error": "Invalid request size"})
        body = json.loads(handler.rfile.read(size))
        if not isinstance(body, dict) or not isinstance(body.get("model"), str) or not isinstance(body.get("messages"), list):
            raise ValueError()
    except ValueError:
        return handler._send_json(400, {"error": "Invalid planner configuration or request"})

    # Never forward the phone's credential or let a caller select the destination.
    data = json.dumps({"model": body["model"], "messages": body["messages"]}).encode()
    headers = {"Content-Type": "application/json"}
    if key := os.getenv("SKYFALL_PLANNER_KEY"):
        headers["Authorization"] = "Bearer " + key
    try:
        req = Request(endpoint, data=data, headers=headers)
        with build_opener(_NoRedirect).open(req, timeout=25) as response:
            result = json.loads(response.read(256 * 1024))
            content = result["choices"][0]["message"]["content"]
            if not isinstance(content, str):
                raise ValueError()
    except (OSError, ValueError, TypeError, IndexError, KeyError):
        return handler._send_json(502, {"error": "Planner unavailable"})
    handler._send_json(200, {"choices": [{"message": {"content": content}}]})
