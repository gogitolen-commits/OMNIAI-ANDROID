"""Private, single-GPU inference worker. No model downloads or paid API fallback."""
import base64
import hmac
import io
import os
import secrets
import subprocess
import tempfile
import threading
from pathlib import Path
from fastapi import FastAPI, Header, HTTPException
from PIL import Image, ImageOps

app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
lock = threading.Lock()
jobs = {}
models = {"text_video": "wan-t2v", "image_video": "wan-i2v", "video_edit": "wan-t2v",
          "photo": "sdxl", "image_edit": "instruct-pix2pix"}


def ready(path):
    if not (path / "model_index.json").is_file():
        return False
    import torch
    return torch.cuda.is_available() and torch.cuda.is_bf16_supported()


def frames(raw, directory):
    # Local file, no playlists, network, or external resources.
    src = directory / "input.mp4"
    src.write_bytes(raw)
    if raw[4:8] != b"ftyp":
        raise ValueError("MP4 required")
    subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-protocol_whitelist", "file",
                    "-f", "mov", "-i", str(src), "-an", "-vf", "fps=16,scale=832:480",
                    "-frames:v", "49", str(directory / "%03d.png")],
                   check=True, timeout=30, stderr=subprocess.DEVNULL)
    images = [Image.open(p).convert("RGB") for p in sorted(directory.glob("*.png"))]
    if len(images) < 5:
        raise ValueError("short video")
    return images[:1 + 4 * ((len(images)-1)//4)]


def generate(mode, path, prompt, raw, stop, directory):
    import torch
    from diffusers import (WanPipeline, WanVideoToVideoPipeline, WanImageToVideoPipeline,
                           AutoencoderKLWan, StableDiffusionXLPipeline, StableDiffusionInstructPix2PixPipeline)
    from diffusers.utils import export_to_video

    def check(pipe, step, timestep, kwargs):
        if stop.is_set():
            raise InterruptedError()
        return kwargs

    args = dict(prompt=prompt, num_inference_steps=25, callback_on_step_end=check,
                negative_prompt="nudity, sexual content, violence, gore, watermark")
    image = None
    if mode in ("image_edit", "image_video"):
        with Image.open(io.BytesIO(raw), formats=["PNG", "JPEG", "WEBP"]) as src:
            if src.width * src.height > 12000000:
                raise ValueError("oversize")
            image = ImageOps.exif_transpose(src).convert("RGB")
    if stop.is_set():
        raise InterruptedError()
    options = dict(local_files_only=True, use_safetensors=True, torch_dtype=torch.bfloat16)
    if mode in ("image_edit", "photo"):
        cls = StableDiffusionXLPipeline if mode == "photo" else StableDiffusionInstructPix2PixPipeline
        pipe = cls.from_pretrained(path, **options)
        pipe.enable_model_cpu_offload()
        if image is not None:
            image.thumbnail((768, 768))
            args.update(image=image, image_guidance_scale=1.5)
        else:
            args.update(width=768, height=768)
            args["prompt"] = "Realistic photograph, natural light, " + prompt
        result = pipe(**args)
        if any(getattr(result, "nsfw_content_detected", None) or []):
            raise ValueError("blocked")
        target = directory / "output.png"
        result.images[0].save(target)
        return target, "image/png"
    cls = {"text_video": WanPipeline, "video_edit": WanVideoToVideoPipeline,
           "image_video": WanImageToVideoPipeline}[mode]
    vae = AutoencoderKLWan.from_pretrained(path, subfolder="vae", local_files_only=True,
                                           torch_dtype=torch.float32, use_safetensors=True)
    if image is not None:
        from transformers import CLIPVisionModel
        options["image_encoder"] = CLIPVisionModel.from_pretrained(
            path, subfolder="image_encoder", local_files_only=True, torch_dtype=torch.float32)
        args["image"] = ImageOps.fit(image, (832, 480))
    if mode == "video_edit":
        args.update(video=frames(raw, directory), strength=0.55)
    else:
        args["num_frames"] = 49
    pipe = cls.from_pretrained(path, vae=vae, **options)
    pipe.enable_model_cpu_offload()
    video = pipe(**args, width=832, height=480).frames[0]
    target = directory / "output.mp4"
    export_to_video(video, str(target), fps=16)
    return target, "video/mp4"


def run(key, job, path, prompt, raw):
    answer = {"state": "failed"}
    try:
        with tempfile.TemporaryDirectory() as folder:
            file, mime = generate(key[1], path, prompt, raw, job["stop"], Path(folder))
            if 0 < file.stat().st_size <= 5000000:
                answer = {"state": "ready", "mime": mime, "data": base64.b64encode(file.read_bytes()).decode()}
    except Exception:
        pass  # Do not log the prompt, media or provider exception.
    finally:
        with lock:
            if job["stop"].is_set():
                jobs.pop(key, None)
            else:
                job["answer"] = answer
                timer = threading.Timer(300, expire, args=(key,))
                timer.daemon = True
                timer.start()


def expire(key):
    with lock:
        jobs.pop(key, None)


@app.post("/media")
def media(body: dict, authorization: str = Header(default="")):
    token = os.getenv("MEDIA_TOKEN", "")
    if len(token) < 32 or not hmac.compare_digest(authorization, "Bearer " + token):
        raise HTTPException(401)
    mode, owner, action = (body.get(k) for k in ("mode", "owner", "action"))
    if mode not in models or not owner:
        raise HTTPException(400)
    path = Path(os.getenv("MODEL_ROOT", "/models")) / models[mode]
    if action == "status":
        return {"available": ready(path)}
    key = (owner, mode, body.get("id"))
    with lock:
        if action == "poll":
            return jobs[key]["answer"] if key in jobs else {"state": "expired"}
        if action == "cancel":
            if key in jobs:
                jobs[key]["stop"].set()
                if jobs[key]["answer"]["state"] != "running":
                    jobs.pop(key)
            return {"canceled": True}
        if action != "start" or not ready(path):
            raise HTTPException(503)
        if len(jobs) >= 4 or any(j["answer"]["state"] == "running" for j in jobs.values()):
            raise HTTPException(429)
        raw = base64.b64decode(body.get("source", ""), validate=True)
        if len(raw) > 3000000 or not 1 <= len(body.get("prompt", "")) <= 600:
            raise HTTPException(400)
        key = (owner, mode, secrets.token_hex(16))
        job = {"answer": {"state": "running"}, "stop": threading.Event()}
        jobs[key] = job
        threading.Thread(target=run, args=(key, job, path, body["prompt"], raw), daemon=True).start()
        return {"id": key[2]}
