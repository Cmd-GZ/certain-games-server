"""只在临时目录和内存里验证冒烟台，不需要运行 Paper。"""
import fcntl
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
from types import SimpleNamespace
import unittest
from unittest.mock import Mock

import fakeclient as fc


class RespawnTest(unittest.TestCase):
    def test_respawn_is_separate_from_loaded(self):
        bot = Mock()
        args = SimpleNamespace(stay=0)
        with unittest.mock.patch.object(fc, "log"):
            fc.run_schedule(args, bot, time.monotonic(), [(0, "@respawn"), (0, "@loaded")])
        # Java 26.2 的 CLIENT_COMMAND(PERFORM_RESPAWN) 后才是 PLAYER_LOADED。
        self.assertEqual(bot.conn.send.call_args_list, [
            unittest.mock.call(0x0C, b"\x00"), unittest.mock.call(0x2C),
        ])
        bot.send_command.assert_not_called()


class StopTest(unittest.TestCase):
    def test_disconnect_packet(self):
        # 来自交付服关服时的无名 TAG_String。
        payload = b"\x08\x00\rServer closed"
        self.assertEqual(fc.reason_text(payload), "Server closed")
        self.assertTrue(fc.is_shutdown(payload))
        self.assertTrue(fc.is_shutdown(b"multiplayer.disconnect.server_shutdown"))
        self.assertFalse(fc.is_shutdown(b"\x08\x00\x06Kicked"))

    def test_stop_after_actions_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            marker = Path(tmp) / "stopping"
            args = SimpleNamespace(delay=0, stay=10, stop_marker=marker, retry_gap=0, login_stall=1)
            bot = Mock(name="test")
            bot.service.side_effect = fc.ServerStopped("Server closed")
            with self.assertRaises(fc.Fatal):
                fc.run_schedule(args, bot, time.monotonic(), [])
            marker.touch()
            with self.assertRaises(fc.Fatal):
                fc.run_schedule(args, bot, time.monotonic(), [(60, "hub")])
            bot.login.side_effect = fc.ServerStopped("Server closed")
            with self.assertRaises(fc.Fatal), unittest.mock.patch.object(fc, "log"):
                fc.run_schedule(args, bot, time.monotonic(), [(0, "@reconnect")])
            with self.assertRaises(fc.ServerStopped):
                fc.run_schedule(args, bot, time.monotonic(), [(0, "hub")])
            bot.send_command.assert_called_once_with("hub")


class DeployTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        self.server = root / "copy"
        self.tools = root / "tools"
        self.tools.mkdir()
        for name in ("server-guard.py", "smoke.sh", "serve.sh"):
            shutil.copy2(Path(__file__).with_name(name), self.tools)
        source = root / ".server/deploy/plugins"
        source.mkdir(parents=True)
        (source / "Example.jar").write_bytes(b"new")
        self.jar = self.server / "plugins/Example.jar"
        self.jar.parent.mkdir(parents=True)
        self.jar.write_bytes(b"old")
        (self.server / "server.jar").touch()
        (self.server / "server.properties").write_text("level-name=custom\n")
        self.lock = self.server / "custom/session.lock"
        self.lock.parent.mkdir()
        self.guard = [sys.executable, self.tools / "server-guard.py", self.server]

    def test_busy_world_and_stopped_copy(self):
        with self.lock.open("wb") as handle:
            fcntl.lockf(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
            for script in ("smoke.sh", "serve.sh"):
                cmd = ["bash", self.tools / script, "--deploy", "--server", self.server]
                result = subprocess.run(cmd, env={**os.environ, "JAVA": "/usr/bin/false"},
                                        capture_output=True, text=True, timeout=5)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("session.lock", result.stderr)
                self.assertEqual(self.jar.read_bytes(), b"old")
        sibling = self.server / "original.jar"
        os.link(self.jar, sibling)
        subprocess.run([*self.guard, "--deploy"], check=True, capture_output=True)
        self.assertEqual(self.jar.read_bytes(), b"new")
        self.assertEqual(sibling.read_bytes(), b"old")

    def test_launcher_lock_before_paper_starts(self):
        fd = os.open(self.server, os.O_RDONLY | os.O_DIRECTORY)
        try:
            subprocess.run([*self.guard, "--hold-fd", str(fd)], pass_fds=(fd,), check=True)
            self.assertFalse(self.lock.exists())
            result = subprocess.run([*self.guard, "--deploy"], capture_output=True)
            self.assertNotEqual(result.returncode, 0)
            self.assertEqual(self.jar.read_bytes(), b"old")
        finally:
            os.close(fd)
        subprocess.run(self.guard, check=True)


if __name__ == "__main__":
    unittest.main()
