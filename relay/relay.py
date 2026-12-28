from __future__ import annotations

import argparse
import asyncio
import base64
import binascii
import hashlib
import hmac
import json
import logging
import logging.handlers
import os
import re
import ssl
import sys
import time
from pathlib import Path

from websockets.asyncio.server import ServerConnection, serve
from websockets.exceptions import ConnectionClosed

MAX_FRAME = 1 << 20
HELLO_TIMEOUT_S = 10
MAX_PENDING = 32
MAX_PENDING_PER_IP = 4
DENY_DELAY_S = 1.0
ID_RE = re.compile(r"^[A-Za-z0-9_-]{1,32}$")
HEX64_RE = re.compile(r"^[0-9a-f]{64}$")
TIMED_ID_RE = re.compile(r"^[A-Za-z0-9_:.-]{1,64}$")
TIMED_MAX_PER_PHONE = 200
TIMED_MAX_BLOB = 8 * 1024
TIMED_TICK_S = 5.0
TIMED_MAX_AHEAD_MS = 14 * 86_400_000

CLOSE_REPLACED = 4000
CLOSE_DENIED = 4003
CLOSE_BAD_HELLO = 4004
CLOSE_BRAIN_OFFLINE = 4010
CLOSE_REVOKED = 4011

log = logging.getLogger("relay")

def sha256_hex(s: str) -> str:
    return hashlib.sha256(s.encode("utf-8")).hexdigest()

def same_hash(given_token: str, expected_hex: str) -> bool:
    """口令对不对。★ 定长比较，别让「对了几位」从耗时里漏出去。"""
    return hmac.compare_digest(sha256_hex(given_token), expected_hex)

def frame_with_id(phone_id: str, payload: bytes) -> bytes:
    raw = phone_id.encode("ascii")
    return bytes([len(raw)]) + raw + payload

def split_frame(frame: bytes) -> tuple[str, bytes] | None:
    """大脑发来的二进制帧 → (手机编号, 密文)。格式不对返回 None。"""
    if len(frame) < 2:
        return None
    n = frame[0]
    if n < 1 or len(frame) < 1 + n:
        return None
    try:
        pid = frame[1 : 1 + n].decode("ascii")
    except UnicodeDecodeError:
        return None
    if not ID_RE.match(pid):
        return None
    return pid, frame[1 + n :]

class Relay:
    def __init__(self, brain_token_sha256: str, state_dir: Path | None = None):
        if not HEX64_RE.match(brain_token_sha256):
            raise ValueError("brain_token_sha256 要是 64 位小写十六进制")
        self.brain_hash = brain_token_sha256
        self.brain: ServerConnection | None = None
        self.phones: dict[str, tuple[ServerConnection, str]] = {}
        self.timed_phones: set[str] = set()
        self.waiting: set[str] = set()
        self.state_dir = state_dir
        self.allowed: dict[str, str] = self._load("phones.json", {})
        self.timed: dict[str, list[dict]] = self._load("timed.json", {})
        self.unreported: list[str] = self._load("timed-sent.json", [])
        self.pending = 0
        self.pending_by_ip: dict[str, int] = {}
        self.bytes_up = 0
        self.bytes_down = 0

    def _load(self, name: str, default):
        if self.state_dir is None:
            return default
        try:
            v = json.loads((self.state_dir / name).read_text(encoding="utf-8"))
            return v if isinstance(v, type(default)) else default
        except (OSError, ValueError):
            return default

    def _save(self, name: str, value) -> None:
        if self.state_dir is None:
            return
        try:
            self.state_dir.mkdir(parents=True, exist_ok=True)
            tmp = self.state_dir / (name + ".tmp")
            tmp.write_text(json.dumps(value), encoding="utf-8")
            try:
                os.chmod(tmp, 0o600)
            except OSError:
                pass
            tmp.replace(self.state_dir / name)
        except OSError as e:
            log.warning("存 %s 没存成：%s", name, e)

    async def handler(self, ws: ServerConnection) -> None:
        path = ws.request.path if ws.request else ""
        peer = _peer(ws)
        peer_ip = peer.rsplit(":", 1)[0] if ":" in peer else peer
        if self.pending >= MAX_PENDING or self.pending_by_ip.get(peer_ip, 0) >= MAX_PENDING_PER_IP:
            await ws.close(1013, "busy")
            return
        self.pending += 1
        self.pending_by_ip[peer_ip] = self.pending_by_ip.get(peer_ip, 0) + 1
        try:
            hello = await asyncio.wait_for(ws.recv(), HELLO_TIMEOUT_S)
        except (asyncio.TimeoutError, ConnectionClosed):
            return
        finally:
            self.pending -= 1
            left = self.pending_by_ip.get(peer_ip, 1) - 1
            if left <= 0:
                self.pending_by_ip.pop(peer_ip, None)
            else:
                self.pending_by_ip[peer_ip] = left
        msg = _json(hello)
        if msg is None or msg.get("t") != "hello":
            await ws.close(CLOSE_BAD_HELLO, "bad hello")
            return
        if path == "/brain":
            await self.serve_brain(ws, msg, peer)
        elif path == "/phone":
            await self.serve_phone(ws, msg, peer)
        else:
            await ws.close(CLOSE_BAD_HELLO, "bad path")

    async def serve_brain(self, ws: ServerConnection, hello: dict, peer: str) -> None:
        token = hello.get("token")
        if not isinstance(token, str) or not same_hash(token, self.brain_hash):
            log.warning("大脑口令不对，拒绝（%s）", peer)
            await asyncio.sleep(DENY_DELAY_S)
            await _send_ctl(ws, {"t": "denied"})
            await ws.close(CLOSE_DENIED, "denied")
            return
        old = self.brain
        self.brain = ws
        if old is not None:
            log.info("大脑又连上来一条，旧的让位")
            await old.close(CLOSE_REPLACED, "replaced")
        if self.unreported:
            await _send_ctl(ws, {"t": "timed_sent", "ids": self.unreported})
            self.unreported = []
            self._save("timed-sent.json", self.unreported)
        await _send_ctl(ws, {"t": "ok", "role": "brain"})
        log.info("大脑连上了（%s）", peer)
        for pid in sorted(self.waiting):
            entry = self.phones.get(pid)
            if entry is not None:
                await _send_ctl(entry[0], {"t": "ok", "role": "phone"})
                await _send_ctl(ws, {"t": "phone_up", "id": pid})
        self.waiting.clear()
        try:
            async for data in ws:
                if isinstance(data, str):
                    await self.brain_control(ws, data)
                else:
                    await self.brain_to_phone(ws, data)
        except ConnectionClosed:
            pass
        finally:
            if self.brain is ws:
                self.brain = None
                keep = [pid for pid in self.phones if pid in self.timed_phones]
                log.info("大脑断开了；在线的 %d 台手机里 %d 台留着等定时提醒，其余断开", len(self.phones), len(keep))
                for pid, (pws, _) in list(self.phones.items()):
                    await _send_ctl(pws, {"t": "brain_offline"})
                    if pid in self.timed_phones:
                        self.waiting.add(pid)
                    else:
                        await pws.close(CLOSE_BRAIN_OFFLINE, "brain offline")

    async def brain_control(self, ws: ServerConnection, text: str) -> None:
        msg = _json(text)
        if msg is None:
            return
        if msg.get("t") == "phones":
            allowed: dict[str, str] = {}
            for p in msg.get("phones") or []:
                pid, h = (p or {}).get("id"), (p or {}).get("sha256")
                if isinstance(pid, str) and ID_RE.match(pid) and isinstance(h, str) and HEX64_RE.match(h):
                    allowed[pid] = h
            self.allowed = allowed
            self._save("phones.json", allowed)
            gone = [pid for pid in self.timed if pid not in allowed]
            for pid in gone:
                del self.timed[pid]
            if gone:
                self._save("timed.json", self.timed)
            for pid, (pws, h) in list(self.phones.items()):
                if allowed.get(pid) != h:
                    log.info("手机 %s 被作废，断开", pid)
                    await _send_ctl(pws, {"t": "revoked"})
                    await pws.close(CLOSE_REVOKED, "revoked")
            await _send_ctl(ws, {"t": "phones_ok", "n": len(allowed), "online": sorted(self.phones)})
        elif msg.get("t") == "timed_set":
            n = self.set_timed(msg)
            if n is None:
                await _send_ctl(ws, {"t": "timed_bad"})
            else:
                await _send_ctl(ws, {"t": "timed_ok", "phone": msg.get("phone"), "n": n})
                await self.deliver_due()

    def set_timed(self, msg: dict, now_ms: int | None = None) -> int | None:
        """大脑交来这台手机的【全部】定时提醒（整份换掉，大脑那头是真源）。格式不对整份不收，返回 None。"""
        pid = msg.get("phone")
        items = msg.get("items")
        if not (isinstance(pid, str) and ID_RE.match(pid) and pid in self.allowed and isinstance(items, list)):
            return None
        if len(items) > TIMED_MAX_PER_PHONE:
            return None
        now = int(time.time() * 1000) if now_ms is None else now_ms
        out: list[dict] = []
        for it in items:
            if not isinstance(it, dict):
                return None
            tid, delay, ttl, blob = it.get("id"), it.get("delay_ms"), it.get("ttl_ms"), it.get("blob")
            if not (isinstance(tid, str) and TIMED_ID_RE.match(tid) and isinstance(delay, int) and isinstance(ttl, int)
                    and isinstance(blob, str) and 0 <= delay <= TIMED_MAX_AHEAD_MS and delay < ttl <= TIMED_MAX_AHEAD_MS
                    and len(blob) <= TIMED_MAX_BLOB * 4 // 3 + 4):
                return None
            try:
                base64.b64decode(blob, validate=True)
            except (binascii.Error, ValueError):
                return None
            out.append({"id": tid, "at": now + delay, "until": now + ttl, "blob": blob})
        if out:
            self.timed[pid] = out
        else:
            self.timed.pop(pid, None)
        self._save("timed.json", self.timed)
        log.info("手机 %s 的定时提醒换成 %d 条", pid, len(out))
        return len(out)

    async def deliver_due(self, now_ms: int | None = None) -> None:
        """到点的转给手机（它连着、能收定时提醒才转），转完就删；过期的删掉。"""
        now = int(time.time() * 1000) if now_ms is None else now_ms
        changed = False
        sent: list[str] = []
        for pid in list(self.timed):
            keep: list[dict] = []
            for it in self.timed[pid]:
                if it["until"] <= now:
                    changed = True
                    continue
                entry = self.phones.get(pid)
                if it["at"] <= now and entry is not None and pid in self.timed_phones:
                    try:
                        payload = base64.b64decode(it["blob"])
                        await entry[0].send(payload)
                        self.bytes_down += len(payload)
                        sent.append(it["id"])
                        changed = True
                        continue
                    except ConnectionClosed:
                        pass
                keep.append(it)
            if keep:
                self.timed[pid] = keep
            else:
                del self.timed[pid]
        if not changed:
            return
        self._save("timed.json", self.timed)
        if sent:
            log.info("转出 %d 条定时提醒", len(sent))
            if self.brain is not None:
                await _send_ctl(self.brain, {"t": "timed_sent", "ids": sent})
            else:
                self.unreported = (self.unreported + sent)[-500:]
                self._save("timed-sent.json", self.unreported)

    async def timed_loop(self) -> None:
        while True:
            await asyncio.sleep(TIMED_TICK_S)
            try:
                await self.deliver_due()
            except Exception:
                log.exception("定时提醒这趟出错了")

    async def brain_to_phone(self, ws: ServerConnection, frame: bytes) -> None:
        parts = split_frame(frame)
        if parts is None:
            return
        pid, payload = parts
        entry = self.phones.get(pid)
        if entry is None:
            await _send_ctl(ws, {"t": "phone_absent", "id": pid})
            return
        try:
            await entry[0].send(payload)
            self.bytes_down += len(payload)
        except ConnectionClosed:
            await _send_ctl(ws, {"t": "phone_absent", "id": pid})

    async def serve_phone(self, ws: ServerConnection, hello: dict, peer: str) -> None:
        timed_ok = hello.get("timed") is True
        pid, token = hello.get("id"), hello.get("token")
        expected = self.allowed.get(pid) if isinstance(pid, str) else None
        if not (isinstance(pid, str) and ID_RE.match(pid) and isinstance(token, str) and expected and same_hash(token, expected)):
            log.warning("手机口令不对，拒绝（%s）", peer)
            await asyncio.sleep(DENY_DELAY_S)
            await _send_ctl(ws, {"t": "denied"})
            await ws.close(CLOSE_DENIED, "denied")
            return
        if self.brain is None and not timed_ok:
            await _send_ctl(ws, {"t": "brain_offline"})
            await ws.close(CLOSE_BRAIN_OFFLINE, "brain offline")
            return
        old = self.phones.get(pid)
        self.phones[pid] = (ws, expected)
        if timed_ok:
            self.timed_phones.add(pid)
        else:
            self.timed_phones.discard(pid)
        if old is not None:
            await old[0].close(CLOSE_REPLACED, "replaced")
        if self.brain is None:
            self.waiting.add(pid)
            await _send_ctl(ws, {"t": "brain_offline"})
            log.info("手机 %s 连上了，大脑不在，挂着等定时提醒（%s）", pid, peer)
        else:
            self.waiting.discard(pid)
            await _send_ctl(ws, {"t": "ok", "role": "phone"})
            await self.tell_brain({"t": "phone_up", "id": pid})
            log.info("手机 %s 连上了（%s）", pid, peer)
        await self.deliver_due()
        try:
            async for data in ws:
                if isinstance(data, str):
                    continue
                brain = self.brain
                if brain is None:
                    if pid in self.timed_phones:
                        continue
                    break
                try:
                    await brain.send(frame_with_id(pid, data))
                    self.bytes_up += len(data)
                except ConnectionClosed:
                    break
        except ConnectionClosed:
            pass
        finally:
            cur = self.phones.get(pid)
            if cur is not None and cur[0] is ws:
                del self.phones[pid]
                self.timed_phones.discard(pid)
                self.waiting.discard(pid)
                await self.tell_brain({"t": "phone_down", "id": pid})
                log.info("手机 %s 断开了", pid)
            if self.brain is None and ws.state.name == "OPEN" and pid not in self.timed_phones:
                await _send_ctl(ws, {"t": "brain_offline"})
                await ws.close(CLOSE_BRAIN_OFFLINE, "brain offline")

    async def tell_brain(self, msg: dict) -> None:
        if self.brain is not None:
            await _send_ctl(self.brain, msg)

    async def report_loop(self, every_s: float = 3600) -> None:
        while True:
            await asyncio.sleep(every_s)
            log.info(
                "一小时：手机→大脑 %.1f MB，大脑→手机 %.1f MB；大脑%s在线，手机 %d 台",
                self.bytes_up / 1e6, self.bytes_down / 1e6, "" if self.brain else "不", len(self.phones),
            )
            self.bytes_up = self.bytes_down = 0

def _json(data) -> dict | None:
    if not isinstance(data, str) or len(data) > 64 * 1024:
        return None
    try:
        v = json.loads(data)
    except ValueError:
        return None
    return v if isinstance(v, dict) else None

async def _send_ctl(ws: ServerConnection, msg: dict) -> None:
    try:
        await ws.send(json.dumps(msg, ensure_ascii=False))
    except ConnectionClosed:
        pass

def _peer(ws: ServerConnection) -> str:
    try:
        return str(ws.remote_address[0])
    except Exception:
        return "?"

def cert_fingerprint(cert_path: Path) -> str:
    """证书整张的 SHA-256 指纹（手机和大脑都按这个钉死）。"""
    der = ssl.PEM_cert_to_DER_cert(cert_path.read_text())
    return hashlib.sha256(der).hexdigest()

def tls_context(cert: Path, key: Path) -> ssl.SSLContext:
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(str(cert), str(key))
    return ctx

def load_config(path: Path) -> dict:
    cfg = json.loads(path.read_text(encoding="utf-8"))
    base = path.parent
    for k in ("cert", "key"):
        cfg[k] = (base / cfg[k]).resolve()
    cfg.setdefault("host", "0.0.0.0")
    if "log_file" in cfg:
        cfg["log_file"] = (base / cfg["log_file"]).resolve()
    cfg["state_dir"] = (base / cfg.get("state_dir", ".")).resolve()
    return cfg

async def run(cfg: dict, ready: asyncio.Event | None = None) -> None:
    relay = Relay(cfg["brain_token_sha256"], cfg.get("state_dir"))
    ctx = tls_context(cfg["cert"], cfg["key"])
    async with serve(
        relay.handler, cfg["host"], int(cfg["port"]), ssl=ctx,
        max_size=MAX_FRAME + 64,
        max_queue=4,
        ping_interval=25, ping_timeout=20,
        server_header=None,
    ) as server:
        log.info("中转起来了：%s:%s；证书指纹 %s", cfg["host"], cfg["port"], cert_fingerprint(cfg["cert"]))
        if ready is not None:
            ready.set()
        reporter = asyncio.create_task(relay.report_loop())
        timed = asyncio.create_task(relay.timed_loop())
        try:
            await server.serve_forever()
        finally:
            reporter.cancel()
            timed.cancel()

def setup_logging(log_file: Path | None) -> None:
    fmt = logging.Formatter("%(asctime)s %(levelname)s %(message)s")
    root = logging.getLogger()
    root.setLevel(logging.INFO)
    h: logging.Handler
    if log_file:
        h = logging.handlers.RotatingFileHandler(log_file, maxBytes=1_000_000, backupCount=3, encoding="utf-8")
    else:
        h = logging.StreamHandler(sys.stdout)
    h.setFormatter(fmt)
    root.addHandler(h)
    logging.getLogger("websockets").setLevel(logging.CRITICAL)

def main() -> None:
    ap = argparse.ArgumentParser(description="Partita 手机中转")
    ap.add_argument("config", nargs="?", default="config.json")
    ap.add_argument("--hash-token", action="store_true", help="从标准输入读一个口令，打印它的指纹（填进配置用）")
    ap.add_argument("--fingerprint", action="store_true", help="打印证书指纹（配对时要）")
    a = ap.parse_args()
    if a.hash_token:
        print(sha256_hex(sys.stdin.readline().strip()))
        return
    cfg = load_config(Path(a.config))
    if a.fingerprint:
        print(cert_fingerprint(cfg["cert"]))
        return
    setup_logging(cfg.get("log_file"))
    try:
        asyncio.run(run(cfg))
    except KeyboardInterrupt:
        pass

if __name__ == "__main__":
    main()
