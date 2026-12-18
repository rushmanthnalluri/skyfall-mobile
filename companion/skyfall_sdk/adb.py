"""ADB bridge helpers for Skyfall ContentProvider queries, port forwarding, and token discovery."""

from __future__ import annotations

import json
import re
import subprocess
from dataclasses import dataclass
from typing import Any, Dict, List, Optional


@dataclass
class AdbDevice:
    serial: str
    state: str
    model: str = ""


class SkyfallAdbBridge:
    AUTHORITY = "dev.skyfall.portal"

    def __init__(self, adb_bin: str = "adb", serial: Optional[str] = None):
        self.adb_bin = adb_bin
        self.serial = serial

    def _base_cmd(self) -> List[str]:
        cmd = [self.adb_bin]
        if self.serial:
            cmd.extend(["-s", self.serial])
        return cmd

    def run(self, args: List[str], timeout: float = 15.0) -> str:
        proc = subprocess.run(
            self._base_cmd() + args,
            capture_output=True,
            text=True,
            timeout=timeout,
            check=False,
        )
        if proc.returncode != 0:
            raise RuntimeError(proc.stderr.strip() or proc.stdout.strip() or f"adb exited {proc.returncode}")
        return proc.stdout.strip()

    def devices(self) -> List[AdbDevice]:
        proc = subprocess.run(
            [self.adb_bin, "devices", "-l"],
            capture_output=True,
            text=True,
            timeout=10.0,
            check=False,
        )
        if proc.returncode != 0:
            return []
        found: List[AdbDevice] = []
        for line in proc.stdout.splitlines()[1:]:
            line = line.strip()
            if not line:
                continue
            parts = line.split()
            if len(parts) < 2:
                continue
            model = ""
            for token in parts[2:]:
                if token.startswith("model:"):
                    model = token.split(":", 1)[1]
            found.append(AdbDevice(serial=parts[0], state=parts[1], model=model))
        return found

    def forward_ports(self, http_port: int = 8080, ws_port: int = 8081) -> None:
        self.run(["forward", f"tcp:{http_port}", f"tcp:{http_port}"])
        self.run(["forward", f"tcp:{ws_port}", f"tcp:{ws_port}"])

    def content_query(self, path: str) -> Any:
        uri = f"content://{self.AUTHORITY}/{path.lstrip('/')}"
        raw = self.run(["shell", "content", "query", "--uri", uri])
        return self.parse_content_query_output(raw)

    def content_insert(self, path: str, bindings: Dict[str, Any]) -> str:
        uri = f"content://{self.AUTHORITY}/{path.lstrip('/')}"
        cmd = ["shell", "content", "insert", "--uri", uri]
        for k, v in bindings.items():
            if isinstance(v, bool):
                cmd.extend(["--bind", f"{k}:b:{str(v).lower()}"])
            elif isinstance(v, int):
                cmd.extend(["--bind", f"{k}:i:{v}"])
            else:
                cmd.extend(["--bind", f"{k}:s:{v}"])
        return self.run(cmd)

    def fetch_token(self) -> str:
        res = self.content_query("auth_token")
        if isinstance(res, dict):
            if res.get("status") == "success":
                return str(res.get("result", ""))
            raise RuntimeError(res.get("error", "Failed fetching auth_token"))
        raise RuntimeError(f"Unexpected auth_token response: {res}")

    @staticmethod
    def parse_content_query_output(raw: str) -> Any:
        match = re.search(r"result=(\{.*\})", raw, flags=re.DOTALL)
        if not match:
            raise ValueError(f"Could not parse ContentProvider JSON from output: {raw}")
        return json.loads(match.group(1))
