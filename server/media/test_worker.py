import os
import secrets
import subprocess
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import patch
from fastapi.testclient import TestClient
import worker


class WorkerTests(unittest.TestCase):
    def test_access_missing_weights_and_job_ownership(self):
        token = secrets.token_hex(32)
        with tempfile.TemporaryDirectory() as folder, patch.dict(os.environ, MEDIA_TOKEN=token, MODEL_ROOT=folder), patch.dict(worker.jobs, clear=True):
            client = TestClient(worker.app)
            data = dict(owner="one", mode="text_video", action="status")
            self.assertEqual(client.post("/media", json=data).status_code, 401)
            client.headers["authorization"] = "Bearer " + token
            self.assertEqual(client.post("/media", json=data).json(), {"available": False})
            self.assertEqual(client.post("/media", json=dict(data, action="start", prompt="forest")).status_code, 503)
            job = {"stop": threading.Event(), "answer": {"state": "running"}}
            worker.jobs[("one", "text_video", "id")] = job
            def request(action, owner):
                return client.post("/media", json=dict(data, owner=owner, action=action, id="id")).json()
            self.assertEqual(request("poll", "two")["state"], "expired")
            request("cancel", "two")
            self.assertFalse(job["stop"].is_set())
            self.assertEqual(request("poll", "one")["state"], "running")
            request("cancel", "one")
            self.assertTrue(job["stop"].is_set())

    def test_ffmpeg_extracts_valid_wan_frame_count(self):
        with tempfile.TemporaryDirectory() as folder:
            directory = Path(folder)
            clip = directory / "fixture.mp4"
            subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=16",
                            "-t", "1.6", "-c:v", "libx264", str(clip)], check=True)
            frames = worker.frames(clip.read_bytes(), directory)
            self.assertEqual(len(frames), 25)
            self.assertEqual(frames[0].size, (832, 480))
            with self.assertRaises(ValueError):
                worker.frames(b"not media", directory)
