"""Skyfall CLI for inspecting, controlling, and automating connected Android devices."""

from __future__ import annotations

import argparse
import asyncio
import json
import math
import sys
from pathlib import Path
from typing import Optional

from .skyfall_sdk import SkyfallAdbBridge, SkyfallClient

KEY_ALIASES = {
    "home": 3,
    "back": 4,
    "up": 19,
    "down": 20,
    "left": 21,
    "right": 22,
    "tab": 61,
    "enter": 66,
    "backspace": 67,
    "esc": 111,
}


def _resolve_client(args: argparse.Namespace) -> SkyfallClient:
    token = args.token
    if not token and not args.no_adb and args.host in ("localhost", "127.0.0.1", "::1", "[::1]"):
        adb = SkyfallAdbBridge(serial=args.serial)
        adb.forward_ports(args.http_port, args.ws_port)
        token = adb.fetch_token()
    return SkyfallClient(
        host=args.host,
        http_port=args.http_port,
        ws_port=args.ws_port,
        token=token or "",
    )


def _print_json(data: object) -> None:
    print(json.dumps(data, indent=2))


async def _run_events(client: SkyfallClient, rpc_format: bool) -> None:
    print(f"Listening on {client.base_ws_url.split('?', 1)[0]} (Ctrl+C to stop)...")
    async for evt in client.stream_events(rpc_envelope=rpc_format):
        print(json.dumps(evt))


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="skyfall", description="Skyfall Mobile Portal CLI")
    p.add_argument("--host", default="127.0.0.1")
    p.add_argument("--http-port", type=int, default=8080)
    p.add_argument("--ws-port", type=int, default=8081)
    p.add_argument("--token", default="")
    p.add_argument("--serial", default=None)
    p.add_argument("--no-adb", action="store_true", help="Skip ADB port forwarding & token lookup")

    sub = p.add_subparsers(dest="command", required=True)
    sub.add_parser("ping")
    sub.add_parser("apps")

    st = sub.add_parser("state")
    st.add_argument("--full", action="store_true")

    tr = sub.add_parser("tree")
    tr.add_argument("--full", action="store_true")

    sc = sub.add_parser("screenshot")
    sc.add_argument("-o", "--out", default="skyfall_screenshot.png")
    sc.add_argument("--keep-overlay", action="store_true")

    tp = sub.add_parser("tap")
    tp.add_argument("x", nargs="?", type=float)
    tp.add_argument("y", nargs="?", type=float)
    tp.add_argument("--index", type=int, default=None)

    sw = sub.add_parser("swipe")
    sw.add_argument("x1", type=float)
    sw.add_argument("y1", type=float)
    sw.add_argument("x2", type=float)
    sw.add_argument("y2", type=float)
    sw.add_argument("--duration", type=int, default=300)

    ty = sub.add_parser("type")
    ty.add_argument("text")
    ty.add_argument("--append", action="store_true")

    ky = sub.add_parser("key")
    ky.add_argument("key")

    dl = sub.add_parser("deep-links")
    dl.add_argument("package")

    rl = sub.add_parser("resolve-link")
    rl.add_argument("package")
    rl.add_argument("uri")

    ev = sub.add_parser("events")
    ev.add_argument("--rpc", action="store_true")

    tg = sub.add_parser("triggers")
    tg.add_argument("action", choices=["catalog", "status", "list", "runs"])

    stu = sub.add_parser("studio")
    stu.add_argument("--studio-port", type=int, default=8899)
    stu.add_argument("--reverse-port", type=int, default=8765)

    return p


def main(argv: Optional[list[str]] = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    if args.command == "studio":
        from .skyfall_studio.server import run_studio

        run_studio(http_port=args.studio_port, reverse_ws_port=args.reverse_port)
        return 0

    cmd = args.command
    if cmd == "tap":
        has_coords = args.x is not None or args.y is not None
        if args.index is not None:
            if has_coords or args.index < 0:
                parser.error("Provide either x y or --index N (non-negative)")
        elif not has_coords or args.x is None or args.y is None or not all(map(math.isfinite, (args.x, args.y))):
            parser.error("Provide two finite coordinates or --index N")
    if cmd == "key":
        code = KEY_ALIASES.get(args.key.lower())
        if code is None:
            try:
                code = int(args.key)
            except ValueError:
                parser.error("Provide an Android key code or a known name, such as back or enter")
        if code < 0:
            parser.error("Android key codes cannot be negative")
    client = _resolve_client(args)

    if cmd == "ping":
        _print_json(client.ping())
    elif cmd == "apps":
        _print_json(client.packages())
    elif cmd == "state":
        _print_json(client.state(full=args.full))
    elif cmd == "tree":
        _print_json(client.tree(full=args.full))
    elif cmd == "screenshot":
        png = client.screenshot(hide_overlay=not args.keep_overlay)
        out_path = Path(args.out)
        out_path.write_bytes(png)
        print(f"Saved {len(png)} bytes -> {out_path}")
    elif cmd == "tap":
        if args.index is not None:
            _print_json(client.tap_index(args.index))
        else:
            _print_json(client.tap(args.x, args.y))
    elif cmd == "swipe":
        _print_json(client.swipe(args.x1, args.y1, args.x2, args.y2, args.duration))
    elif cmd == "type":
        _print_json(client.type_text(args.text, clear=not args.append))
    elif cmd == "key":
        _print_json(client.send_key(code))
    elif cmd == "deep-links":
        _print_json(client.deep_links(args.package))
    elif cmd == "resolve-link":
        _print_json(client.resolve_deep_link(args.package, args.uri))
    elif cmd == "events":
        try:
            asyncio.run(_run_events(client, args.rpc))
        except KeyboardInterrupt:
            pass
    elif cmd == "triggers":
        method_map = {
            "catalog": "triggers/catalog",
            "status": "triggers/status",
            "list": "triggers/rules/list",
            "runs": "triggers/runs/list",
        }
        _print_json(asyncio.run(client.ws_rpc(method_map[args.action])))
    return 0


if __name__ == "__main__":
    sys.exit(main())
