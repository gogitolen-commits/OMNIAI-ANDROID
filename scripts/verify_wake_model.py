"""Independent synthetic smoke test; not an Android microphone test."""
import hashlib
import json
import pathlib
import re
import subprocess
import tempfile
import unicodedata
import urllib.request
import wave
import zipfile

SOURCE = pathlib.Path("app/src/main/java/com/omniai/app/WakeModel.kt").read_text()
URL = re.search(r'URL_FR = "([^"]+)"', SOURCE).group(1)
HASH = re.search(r'HASH = "([a-f0-9]{64})"', SOURCE).group(1)
ROOT = re.search(r'ROOT = "([^"]+)"', SOURCE).group(1)
WAKE = {"omniai", "omni ai", "omni a i", "hey omniai", "hey omni ai",
        "hey omni a i", "he omniai", "he omni ai", "he omni a i"}


def normalize(text):
    return " ".join(re.sub(r"[^a-z0-9]+", " ", "".join(
        c for c in unicodedata.normalize("NFD", text.lower())
        if unicodedata.category(c) != "Mn")).split())


def fetch_model(folder):
    archive = folder / "model.zip"
    digest = hashlib.sha256()
    count = 0
    with urllib.request.urlopen(URL, timeout=30) as response, archive.open("wb") as out:
        while True:
            data = response.read(65536)
            if not data:
                break
            count += len(data)
            if count > 50_000_000:
                raise RuntimeError("Archive exceeds Android installer limit")
            digest.update(data)
            out.write(data)
    if digest.hexdigest() != HASH:
        raise RuntimeError("Official download does not match Android pinned hash")
    with zipfile.ZipFile(archive) as z:
        entries = z.infolist()
        if len(entries) > 128 or sum(e.file_size for e in entries) > 160_000_000:
            raise RuntimeError("Archive exceeds Android extraction limits")
        seen = set()
        for entry in entries:
            if entry.filename == ROOT + "/" and entry.is_dir():
                continue
            if not entry.filename.startswith(ROOT + "/"):
                raise RuntimeError("Unexpected archive root")
            parts = entry.filename[len(ROOT)+1:].rstrip("/").split("/")
            if any(not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,127}", p) for p in parts):
                raise RuntimeError("Archive entry is incompatible with Android installer")
            if entry.filename in seen:
                raise RuntimeError("Duplicate archive entry")
            seen.add(entry.filename)
        z.extractall(folder)
    model = folder / ROOT
    for required in ("am/final.mdl", "conf/model.conf"):
        if not (model / required).is_file():
            raise RuntimeError("Missing required model file")
    print(f"Model archive verified: {count} bytes; SHA-256 {HASH}")
    return model


def main():
    from vosk import Model, KaldiRecognizer, SetLogLevel
    SetLogLevel(-1)
    with tempfile.TemporaryDirectory() as tmp:
        folder = pathlib.Path(tmp)
        model = Model(str(fetch_model(folder)))
        cases = [
            (True, "Omni A I"), (True, "Hé Omni A I"),
            (False, "Bonjour"), (False, "Ouvre Chrome"),
            (False, "Je parle de Omni A I"), (False, "Hé Omni A I ouvre Chrome"),
        ]
        results = []
        for index, (expected, phrase) in enumerate(cases):
            source, pcm = folder / f"{index}-source.wav", folder / f"{index}.wav"
            subprocess.run(["espeak-ng", "-v", "fr", "-s", "145", "-w", str(source), phrase], check=True)
            subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", str(source),
                            "-af", "apad=pad_dur=2", "-ar", "16000", "-ac", "1",
                            "-c:a", "pcm_s16le", str(pcm)], check=True)
            recognizer = KaldiRecognizer(model, 16000)
            finals = []
            with wave.open(str(pcm), "rb") as audio:
                while data := audio.readframes(1600):
                    if recognizer.AcceptWaveform(data):
                        finals.append(json.loads(recognizer.Result()).get("text", ""))
            # Do not include FinalResult(): Android triggers only at accepted endpoints.
            triggered = any(normalize(t) in WAKE for t in finals)
            results.append({"phrase": phrase, "expected": expected, "detected": triggered,
                            "final_transcripts": finals})
        print(json.dumps(results, ensure_ascii=False, indent=2))
        print("Synthetic positive detections:", sum(r["detected"] for r in results if r["expected"]), "/ 2")
        print("Synthetic false activations:", sum(r["detected"] for r in results if not r["expected"]), "/ 4")
        if any(r["detected"] != r["expected"] for r in results):
            raise SystemExit("Synthetic wake smoke test did not meet all expectations; do not declare wake validated")


if __name__ == "__main__":
    main()
