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


GRAMMAR = json.loads(re.search(r'WAKE_GRAMMAR = """(.*?)"""', SOURCE)[1])


def threshold(name):
    return float(re.search(name + r" = ([0-9.]+)", SOURCE)[1])


def accepted(result):
    words = result.get("result", [])
    text = result.get("text", "")
    if not 2 <= len(words) <= 3 or " ".join(w["word"] for w in words) != text:
        return False
    short = text in ("[unk] omni ai", "[unk] omni aïe") and 0.001 <= words[0]["end"] - words[0]["start"] <= threshold("PREFIX_LIMIT")
    if not short and normalize(text.replace(" aïe", " ai")) not in WAKE:
        return False
    return (threshold("NAME_CONFIDENCE") <= words[-2]["conf"] <= 1 and
            threshold("SHORT_CALL_CONFIDENCE" if short else "NAME_CONFIDENCE") <= words[-1]["conf"] <= 1)


def runtime_decode(model, pcm):
    from vosk import KaldiRecognizer
    rec = KaldiRecognizer(model, 16000, json.dumps(GRAMMAR, ensure_ascii=False))
    rec.SetWords(True)
    finals = []
    with wave.open(str(pcm), "rb") as audio:
        while data := audio.readframes(1600):
            if rec.AcceptWaveform(data):
                finals.append(json.loads(rec.Result()))
    return finals


def decode(model, pcm, grammar=None):
    from vosk import KaldiRecognizer
    recognizer = (KaldiRecognizer(model, 16000) if grammar is None else
                  KaldiRecognizer(model, 16000, json.dumps(grammar, ensure_ascii=False)))
    finals = []
    with wave.open(str(pcm), "rb") as audio:
        while data := audio.readframes(1600):
            if recognizer.AcceptWaveform(data):
                finals.append(json.loads(recognizer.Result()).get("text", ""))
    # Match Android: do not flush partial speech with FinalResult().
    return finals



def decode_confident(model, pcm, grammar):
    """Diagnostic only: report exact final transcripts and word confidences."""
    from vosk import KaldiRecognizer
    recognizer = KaldiRecognizer(model, 16000, json.dumps(grammar, ensure_ascii=False))
    recognizer.SetWords(True)
    finals = []
    with wave.open(str(pcm), "rb") as audio:
        while data := audio.readframes(1600):
            if recognizer.AcceptWaveform(data):
                result = json.loads(recognizer.Result())
                words = result.get("result", [])
                confidence = min((w.get("conf", 0.0) for w in words), default=0.0)
                finals.append((normalize(result.get("text", "")), confidence))
    return finals


def extra_diagnostics(model, folder, balanced_grammar, candidate_wake):
    # Separate stress corpus: avoid selecting a production threshold on the old
    # corpus. All results remain exploratory and are not phone validation.
    alternate = ["bonjour assistant", "assistant vocal"]
    competing = ["bonjour", "assistant", "vocal", "bonjour monsieur",
                 "bonjour a tous", "assistant virtuel", "message vocal",
                 "appel vocal", "bonjour mon ami", "merci assistant",
                 "bonjour les amis", "le message vocal", "sommelier"]
    supported = lambda phrase: all(model.vosk_model_find_word(w) > 0 for w in phrase.split())
    alternate = [p for p in alternate if supported(p)]
    alternate_grammar = [p for p in alternate + competing if supported(p)] + ["[unk]"]
    cases = [
        ("Omni A I", "name"), ("Hé Omni A I", "name"),
        ("Omni aï", "name"), ("Hey Omni AI", "name"),
        ("Bonjour assistant", "alternate"), ("Assistant vocal", "alternate"),
        ("Bonjour", "negative"), ("Assistant", "negative"),
        ("Message vocal", "negative"), ("Appel vocal", "negative"),
        ("Bonjour mon ami", "negative"), ("Merci assistant", "negative"),
        ("Sommelier", "negative"), ("Omni", "negative"),
        ("On y est", "negative"), ("Un ami a dit", "negative"),
        ("Hé Omni A I ouvre Chrome", "negative"),
        ("Je parle de Omni A I", "negative"),
        ("Bonjour assistant ouvre Chrome", "negative"),
        ("Assistant vocal ouvre Chrome", "negative"),
        ("Il utilise un assistant vocal", "negative"),
        ("Bonne soirée", "negative"),
    ]
    rows = []
    for voice in ("fr", "fr+f2"):
        for speed in (125, 165):
            for phrase, label in cases:
                source, pcm = folder / "extra-source.wav", folder / "extra-pcm.wav"
                subprocess.run(["espeak-ng", "-v", voice, "-s", str(speed), "-w", str(source), phrase], check=True)
                subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", str(source),
                                "-af", "apad=pad_dur=2", "-ar", "16000", "-ac", "1",
                                "-c:a", "pcm_s16le", str(pcm)], check=True)
                name = decode_confident(model, pcm, balanced_grammar) if balanced_grammar else []
                alt = decode_confident(model, pcm, alternate_grammar) if alternate else []
                rows.append({"phrase": phrase, "label": label, "voice": voice, "speed": speed,
                             "name": name, "alternate": alt})
    print("Exploratory confidence and alternate phrase corpus:", json.dumps(rows, ensure_ascii=False))
    for field, expected, accepted in (("name", "name", candidate_wake),
                                     ("alternate", "alternate", set(alternate))):
        if not accepted:
            print(field, "unavailable: vocabulary missing")
            continue
        for threshold in (0.0, 0.8, 0.9, 0.95):
            hits = lambda row: any(text in accepted and conf >= threshold for text, conf in row[field])
            positives = [row for row in rows if row["label"] == expected and
                         (field != "alternate" or normalize(row["phrase"]) in accepted)]
            negatives = [row for row in rows if row["label"] != expected]
            print("Diagnostic", field, "threshold", threshold,
                  "positive detections", sum(hits(row) for row in positives), "/", len(positives),
                  "false activations", sum(hits(row) for row in negatives), "/", len(negatives))
    # No threshold or alternative is automatically promoted into Android.

def main():
    from vosk import Model, SetLogLevel
    SetLogLevel(-1)
    with tempfile.TemporaryDirectory() as tmp:
        folder = pathlib.Path(tmp)
        model = Model(str(fetch_model(folder)))
        # Read-only experiment: no candidate changes Android activation behavior.
        # Check the actual vocabulary; Vosk silently drops unknown grammar words.
        proposals = ["omniai", "omni ai", "omni a i", "omni aï", "omni ail",
                     "homme ni a i", "homme ni aï", "homme ni ail"]
        vocab = {word: model.vosk_model_find_word(word)
                 for word in sorted({w for p in proposals for w in p.split()} |
                                    {"hé", "hey", "[unk]"})}
        print("Candidate vocabulary:", json.dumps(vocab, ensure_ascii=False))
        aliases = [p for p in proposals if all(vocab[w] > 0 for w in p.split())]
        candidates = aliases + [prefix + " " + p for prefix in ("hé", "hey")
                               if vocab[prefix] > 0 for p in aliases]
        grammar = candidates + ["[unk]"] if candidates and vocab["[unk]"] > 0 else None
        candidate_wake = {normalize(p) for p in candidates}
        # A restricted grammar can hallucinate missing syllables. Include short
        # incomplete calls and ordinary speech as competing paths, never as
        # activation phrases. Keep this experiment separate from Android.
        distractors = ["omni", "hé omni", "hey omni", "a omni", "homme", "homme ni",
                       "oh mais", "oh mais aïe", "comme et", "bonjour", "merci",
                       "on y est", "ouvre chrome", "je parle de omni ai",
                       "hé omni ai ouvre chrome", "salut", "allume la lumière"]
        competing = [p for p in distractors
                     if all(model.vosk_model_find_word(w) > 0 for w in p.split())]
        balanced_grammar = list(dict.fromkeys(candidates + competing + ["[unk]"])) if grammar else None
        print("Experimental balanced grammar:", json.dumps(balanced_grammar, ensure_ascii=False))
        print("Experimental grammar (not in Android):", json.dumps(grammar, ensure_ascii=False))
        positives = ["Omni A I", "Hé Omni A I", "Omni aï", "Hé Omni aï"]
        negatives = ["Bonjour", "Ouvre Chrome", "Je parle de Omni A I",
                     "Hé Omni A I ouvre Chrome", "Comme les et", "Comme et",
                     "Un homme nie", "On y est", "Oh mais aïe",
                     "Salut comment ça va", "Allume la lumière", "Merci beaucoup",
                     "Je ne sais pas", "Omni", "Hé Omni", "Omni ouvre Chrome",
                     "Comme il est", "Un ami a dit", "Oh mais non", "Aïe",
                     "Je dis omni", "Bonne nuit", "On est là", "Sommelier"]
        cases = [(True, p) for p in positives] + [(False, p) for p in negatives]
        results = []
        for speed in (115, 145, 175):
            for index, (expected, phrase) in enumerate(cases):
                source, pcm = folder / "source.wav", folder / "pcm.wav"
                subprocess.run(["espeak-ng", "-v", "fr", "-s", str(speed), "-w", str(source), phrase], check=True)
                subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", str(source),
                                "-af", "apad=pad_dur=2", "-ar", "16000", "-ac", "1",
                                "-c:a", "pcm_s16le", str(pcm)], check=True)
                baseline = runtime_decode(model, pcm)
                candidate = decode(model, pcm, grammar) if grammar else []
                balanced = decode(model, pcm, balanced_grammar) if balanced_grammar else []
                results.append({"phrase": phrase, "speed": speed, "expected": expected,
                                "detected": any(accepted(t) for t in baseline),
                                "candidate_detected": any(normalize(t) in candidate_wake for t in candidate),
                                "balanced_detected": any(normalize(t) in candidate_wake for t in balanced),
                                "final_transcripts": baseline, "candidate_transcripts": candidate,
                                "balanced_transcripts": balanced})
        pathlib.Path("wake-results.json").write_text(json.dumps(results, ensure_ascii=False))
        print(json.dumps(results, ensure_ascii=False, indent=2))
        for label, field in (("Android baseline", "detected"), ("Experimental grammar", "candidate_detected"),
                             ("Experimental balanced grammar", "balanced_detected")):
            if field != "detected" and grammar is None:
                print(label, "unavailable: no valid vocabulary or unknown token")
                continue
            pos = [r for r in results if r["expected"]]
            neg = [r for r in results if not r["expected"]]
            print(label, "positive detections:", sum(r[field] for r in pos), "/", len(pos))
            print(label, "false activations:", sum(r[field] for r in neg), "/", len(neg))
        extra_diagnostics(model, folder, balanced_grammar, candidate_wake)
        # Only the shipped Android behavior controls the CI result. A candidate
        # passing this synthetic corpus is not a validated runtime wake word.
        if any(r["detected"] != r["expected"] for r in results):
            raise SystemExit("Android baseline failed synthetic wake test; candidate results are diagnostic only")


if __name__ == "__main__":
    main()
