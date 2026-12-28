import asyncio
import base64
import hashlib
import json
import logging
import os
import shutil
import socket
import ssl
import subprocess
import tempfile
import unittest
from pathlib import Path

from websockets.asyncio.client import connect
from websockets.exceptions import ConnectionClosed, InvalidMessage

import relay

BRAIN_TOKEN = "b" * 64
PHONE_TOKEN = "p" * 64
MARKER = b"SECRET-CONTENT-MARKER"

def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]

def pinned_ctx() -> ssl.SSLContext:
    """跟手机 / 大脑一样：不走系统证书库，连上后自己比指纹。"""
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    return ctx

def peer_fingerprint(ws) -> str:
    der = ws.transport.get_extra_info("ssl_object").getpeercert(binary_form=True)
    return hashlib.sha256(der).hexdigest()

class RelayTest(unittest.IsolatedAsyncioTestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = Path(tempfile.mkdtemp())
        openssl = shutil.which("openssl")
        if not openssl:
            raise unittest.SkipTest("没有 openssl，生成不了测试证书")
        subprocess.run(
            [openssl, "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes",
             "-keyout", str(cls.tmp / "key.pem"), "-out", str(cls.tmp / "cert.pem"), "-days", "1",
             "-subj", "/CN=partita-relay-test", "-addext", "subjectAltName=IP:127.0.0.1"],
            check=True, capture_output=True,
        )

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.tmp, ignore_errors=True)

    async def asyncSetUp(self):
        relay.DENY_DELAY_S = 0.05
        self.port = free_port()
        self.url = f"wss://127.0.0.1:{self.port}"
        cfg = {"host": "127.0.0.1", "port": self.port, "cert": self.tmp / "cert.pem", "key": self.tmp / "key.pem",
               "brain_token_sha256": relay.sha256_hex(BRAIN_TOKEN)}
        ready = asyncio.Event()
        self.server = asyncio.create_task(relay.run(cfg, ready))
        await asyncio.wait_for(ready.wait(), 5)

    async def asyncTearDown(self):
        self.server.cancel()
        try:
            await self.server
        except asyncio.CancelledError:
            pass

    async def brain(self, token=BRAIN_TOKEN, phones=((("p1", PHONE_TOKEN)),)):
        ws = await connect(self.url + "/brain", ssl=pinned_ctx())
        await ws.send(json.dumps({"t": "hello", "token": token}))
        r = json.loads(await ws.recv())
        if r["t"] == "ok" and phones:
            await ws.send(json.dumps({"t": "phones", "phones": [{"id": i, "sha256": relay.sha256_hex(t)} for i, t in phones]}))
            assert json.loads(await ws.recv())["t"] == "phones_ok"
        return ws, r

    async def phone(self, pid="p1", token=PHONE_TOKEN):
        ws = await connect(self.url + "/phone", ssl=pinned_ctx())
        await ws.send(json.dumps({"t": "hello", "id": pid, "token": token}))
        return ws, json.loads(await ws.recv())

    async def next_ctl(self, ws, t):
        while True:
            m = await asyncio.wait_for(ws.recv(), 3)
            if isinstance(m, str) and json.loads(m)["t"] == t:
                return json.loads(m)

    async def test_forward_both_ways(self):
        b, r = await self.brain()
        self.assertEqual(r["t"], "ok")
        p, r = await self.phone()
        self.assertEqual(r["t"], "ok")
        self.assertEqual((await self.next_ctl(b, "phone_up"))["id"], "p1")
        await p.send(b"\x01\x02cipher")
        got = await asyncio.wait_for(b.recv(), 3)
        self.assertEqual(relay.split_frame(got), ("p1", b"\x01\x02cipher"))
        await b.send(relay.frame_with_id("p1", b"reply"))
        self.assertEqual(await asyncio.wait_for(p.recv(), 3), b"reply")
        await p.close()
        self.assertEqual((await self.next_ctl(b, "phone_down"))["id"], "p1")
        await b.close()

    async def test_wrong_brain_token(self):
        b, r = await self.brain(token="x" * 64)
        self.assertEqual(r["t"], "denied")
        with self.assertRaises(ConnectionClosed) as e:
            await asyncio.wait_for(b.recv(), 3)
        self.assertEqual(e.exception.rcvd.code, relay.CLOSE_DENIED)

    async def test_wrong_phone_token(self):
        b, _ = await self.brain()
        p, r = await self.phone(token="x" * 64)
        self.assertEqual(r["t"], "denied")
        p2, r2 = await self.phone(pid="nobody")
        self.assertEqual(r2["t"], "denied")
        await b.close()

    async def test_phone_when_brain_offline(self):
        p, r = await self.phone()
        self.assertEqual(r["t"], "brain_offline")

    async def test_brain_leaves_phones_dropped(self):
        b, _ = await self.brain()
        p, _ = await self.phone()
        await b.close()
        self.assertEqual((await self.next_ctl(p, "brain_offline"))["t"], "brain_offline")

    async def test_revoke(self):
        b, _ = await self.brain()
        p, _ = await self.phone()
        await b.send(json.dumps({"t": "phones", "phones": []}))
        await self.next_ctl(p, "revoked")
        with self.assertRaises(ConnectionClosed) as e:
            await asyncio.wait_for(p.recv(), 3)
        self.assertEqual(e.exception.rcvd.code, relay.CLOSE_REVOKED)
        p2, r = await self.phone()
        self.assertEqual(r["t"], "denied")
        await b.close()

    async def test_new_brain_replaces_old(self):
        b1, _ = await self.brain()
        b2, _ = await self.brain()
        with self.assertRaises(ConnectionClosed) as e:
            await asyncio.wait_for(b1.recv(), 3)
        self.assertEqual(e.exception.rcvd.code, relay.CLOSE_REPLACED)
        p, r = await self.phone()
        self.assertEqual(r["t"], "ok")
        await b2.close()

    async def test_absent_phone(self):
        b, _ = await self.brain()
        await b.send(relay.frame_with_id("p1", b"hi"))
        self.assertEqual((await self.next_ctl(b, "phone_absent"))["id"], "p1")
        await b.close()

    async def test_oversize_frame_closed(self):
        b, _ = await self.brain()
        p, _ = await self.phone()
        with self.assertRaises(ConnectionClosed):
            await p.send(b"x" * (relay.MAX_FRAME + 1024))
            await asyncio.wait_for(p.recv(), 3)
        await b.close()

    async def test_plain_ws_refused(self):
        with self.assertRaises((InvalidMessage, OSError, ConnectionClosed, asyncio.TimeoutError)):
            ws = await asyncio.wait_for(connect(f"ws://127.0.0.1:{self.port}/phone", open_timeout=3), 5)
            await ws.close()

    async def test_bad_path(self):
        ws = await connect(self.url + "/other", ssl=pinned_ctx())
        await ws.send(json.dumps({"t": "hello"}))
        with self.assertRaises(ConnectionClosed) as e:
            await asyncio.wait_for(ws.recv(), 3)
        self.assertEqual(e.exception.rcvd.code, relay.CLOSE_BAD_HELLO)

    async def test_pin_matches(self):
        b, _ = await self.brain()
        self.assertEqual(peer_fingerprint(b), relay.cert_fingerprint(self.tmp / "cert.pem"))
        await b.close()

    async def test_logs_never_contain_content(self):
        with self.assertLogs(level=logging.DEBUG) as logs:
            logging.getLogger("relay").info("测试开始")
            b, _ = await self.brain()
            p, _ = await self.phone()
            await p.send(MARKER)
            await asyncio.wait_for(b.recv(), 3)
            await b.send(relay.frame_with_id("p1", MARKER))
            await asyncio.wait_for(p.recv(), 3)
            await p.close()
            await b.close()
            await asyncio.sleep(0.1)
        for line in logs.output:
            self.assertNotIn(MARKER.decode(), line)
            self.assertNotIn(PHONE_TOKEN, line)
            self.assertNotIn(BRAIN_TOKEN, line)

    async def test_no_files_written(self):
        before = set(os.listdir(self.tmp))
        b, _ = await self.brain()
        p, _ = await self.phone()
        await p.send(MARKER * 1000)
        await asyncio.wait_for(b.recv(), 3)
        await p.close()
        await b.close()
        self.assertEqual(set(os.listdir(self.tmp)), before)

class TimedTest(RelayTest):
    """开着落盘（定时提醒 / 名单指纹）再把上面的规矩全跑一遍，另加定时提醒那几条。"""

    async def asyncSetUp(self):
        relay.TIMED_TICK_S = 0.05
        self.state = Path(tempfile.mkdtemp())
        await self.start_relay()

    async def start_relay(self):
        relay.DENY_DELAY_S = 0.05
        self.port = free_port()
        self.url = f"wss://127.0.0.1:{self.port}"
        cfg = {"host": "127.0.0.1", "port": self.port, "cert": self.tmp / "cert.pem", "key": self.tmp / "key.pem",
               "brain_token_sha256": relay.sha256_hex(BRAIN_TOKEN), "state_dir": self.state}
        ready = asyncio.Event()
        self.server = asyncio.create_task(relay.run(cfg, ready))
        await asyncio.wait_for(ready.wait(), 5)

    async def asyncTearDown(self):
        await super().asyncTearDown()
        shutil.rmtree(self.state, ignore_errors=True)

    async def tphone(self, pid="p1", token=PHONE_TOKEN):
        ws = await connect(self.url + "/phone", ssl=pinned_ctx())
        await ws.send(json.dumps({"t": "hello", "id": pid, "token": token, "timed": True}))
        return ws, json.loads(await ws.recv())

    @staticmethod
    def item(tid, delay_ms=0, ttl_ms=120_000, blob=MARKER):
        return {"id": tid, "delay_ms": delay_ms, "ttl_ms": ttl_ms, "blob": base64.b64encode(blob).decode()}

    async def test_timed_phone_waits_for_brain(self):
        b, _ = await self.brain()
        await b.close()
        await asyncio.sleep(0.1)
        p, r = await self.tphone()
        self.assertEqual(r["t"], "brain_offline", "大脑不在：告诉它，但不断开")
        b, _ = await self.brain(phones=())
        self.assertEqual((await self.next_ctl(p, "ok"))["role"], "phone", "大脑来了：告诉手机，手机好去打招呼")
        self.assertEqual((await self.next_ctl(b, "phone_up"))["id"], "p1")
        await p.send(b"hello-cipher")
        got = await asyncio.wait_for(b.recv(), 3)
        self.assertEqual(relay.split_frame(got), ("p1", b"hello-cipher"))
        await b.close()
        self.assertEqual((await self.next_ctl(p, "brain_offline"))["t"], "brain_offline")
        await p.send(b"dropped")
        await asyncio.sleep(0.1)
        self.assertEqual(p.state.name, "OPEN")
        await p.close()

    async def test_timed_delivered_now_and_reported(self):
        b, _ = await self.brain()
        p, _ = await self.tphone()
        await self.next_ctl(b, "phone_up")
        await b.send(json.dumps({"t": "timed_set", "phone": "p1", "items": [self.item("todo:7:remind")]}))
        self.assertEqual((await self.next_ctl(b, "timed_ok"))["n"], 1)
        self.assertEqual(await asyncio.wait_for(p.recv(), 3), MARKER, "原样转那段密文")
        self.assertEqual((await self.next_ctl(b, "timed_sent"))["ids"], ["todo:7:remind"])
        self.assertEqual(json.loads((self.state / "timed.json").read_text()), {}, "转完就删")
        await p.close()
        await b.close()

    async def test_timed_while_computer_off(self):
        b, _ = await self.brain()
        await b.send(json.dumps({"t": "timed_set", "phone": "p1", "items": [self.item("a", delay_ms=300), self.item("b", delay_ms=60_000)]}))
        await self.next_ctl(b, "timed_ok")
        await b.close()
        await asyncio.sleep(0.1)
        p, r = await self.tphone()
        self.assertEqual(r["t"], "brain_offline")
        self.assertEqual(await asyncio.wait_for(p.recv(), 3), MARKER, "到点了照样转到手机")
        b = await connect(self.url + "/brain", ssl=pinned_ctx())
        await b.send(json.dumps({"t": "hello", "token": BRAIN_TOKEN}))
        first = json.loads(await asyncio.wait_for(b.recv(), 3))
        self.assertEqual((first["t"], first["ids"]), ("timed_sent", ["a"]), "电脑开了再告诉它转过哪条，★ 而且在 ok 之前（不然大脑会把转过的又交回来）")
        self.assertEqual(json.loads(await asyncio.wait_for(b.recv(), 3))["t"], "ok")
        left = json.loads((self.state / "timed.json").read_text())["p1"]
        self.assertEqual([x["id"] for x in left], ["b"], "没到点的留着")
        await p.close()
        await b.close()

    async def test_timed_survives_restart_and_expires(self):
        b, _ = await self.brain()
        await b.send(json.dumps({"t": "timed_set", "phone": "p1", "items": [self.item("keep", delay_ms=200), self.item("old", delay_ms=0, ttl_ms=100)]}))
        await self.next_ctl(b, "timed_ok")
        await b.close()
        await asyncio.sleep(0.3)
        await super().asyncTearDown()
        await self.start_relay()
        p, _ = await self.tphone()
        self.assertEqual(await asyncio.wait_for(p.recv(), 3), MARKER)
        with self.assertRaises(asyncio.TimeoutError):
            await asyncio.wait_for(p.recv(), 0.5)
        self.assertEqual(json.loads((self.state / "timed.json").read_text()), {})
        await p.close()

    async def test_timed_rejects_bad(self):
        b, _ = await self.brain()
        for bad in (
            {"t": "timed_set", "phone": "nobody", "items": []},
            {"t": "timed_set", "phone": "p1", "items": [{"id": "x", "delay_ms": 0, "ttl_ms": 10, "blob": "不是base64"}]},
            {"t": "timed_set", "phone": "p1", "items": [self.item("x", delay_ms=100, ttl_ms=50)]},
            {"t": "timed_set", "phone": "p1", "items": [self.item(f"x{i}") for i in range(relay.TIMED_MAX_PER_PHONE + 1)]},
        ):
            await b.send(json.dumps(bad))
            await self.next_ctl(b, "timed_bad")
        await b.close()

    async def test_revoked_phone_loses_timed(self):
        b, _ = await self.brain()
        await b.send(json.dumps({"t": "timed_set", "phone": "p1", "items": [self.item("a", delay_ms=60_000)]}))
        await self.next_ctl(b, "timed_ok")
        await b.send(json.dumps({"t": "phones", "phones": []}))
        await self.next_ctl(b, "phones_ok")
        self.assertEqual(json.loads((self.state / "timed.json").read_text()), {})
        await b.close()

    async def test_state_files_hold_no_plaintext(self):
        b, _ = await self.brain()
        await b.send(json.dumps({"t": "timed_set", "phone": "p1", "items": [self.item("a", delay_ms=60_000)]}))
        await self.next_ctl(b, "timed_ok")
        await b.close()
        for f in self.state.iterdir():
            text = f.read_text()
            self.assertNotIn(MARKER.decode(), text)
            self.assertNotIn(PHONE_TOKEN, text)
            self.assertNotIn(BRAIN_TOKEN, text)

class FrameTest(unittest.TestCase):
    def test_split_rejects_garbage(self):
        self.assertIsNone(relay.split_frame(b""))
        self.assertIsNone(relay.split_frame(b"\x05ab"))
        self.assertIsNone(relay.split_frame(b"\x02a/x"))
        self.assertEqual(relay.split_frame(relay.frame_with_id("abc", b"")), ("abc", b""))

if __name__ == "__main__":
    unittest.main()
