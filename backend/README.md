# AI Movie Maker — Self-Hosted Python FastAPI GPU Worker

This backend scaffold matches the Android app's Retrofit contract (`FastApiWorkerClient.kt`) and lets you run real long-form AI video rendering on your own GPU machine (or cloud VM with NVIDIA A100/L40S/RTX 4090).

## Features
- **FastAPI REST API** with Bearer token auth & honest GPU/queue capacity reporting (`/api/v1/health`)
- **Persistent SQLite/Async Queue Worker** so long 5–10 minute jobs never block HTTP requests
- **Replaceable AI Video Provider Adapters** (`providers.py`):
  - `self_hosted_wan21` (Wan2.1 / Diffusers / ComfyUI hook)
  - `self_hosted_cogvideox` (CogVideoX hook)
  - `replicate_gateway` (Replicate API adapter)
  - `storyboard_ffmpeg` (Zero-GPU FFmpeg Ken Burns fallback for smoke testing)
- **FFmpeg Assembly Pipeline** (`ffmpeg_pipeline.py`): concatenates clips, burns `.srt` subtitles, mixes voiceover + music, and exports H.264 720p / 1080p / 4K MP4.

## Quick Start
```bash
cd backend
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
export WORKER_API_TOKEN="change-me-strong-secret"
export VIDEO_PROVIDER="storyboard_ffmpeg" # or self_hosted_wan21 / replicate_gateway
uvicorn main:app --host 0.0.0.0 --port 8000
```
In the **AI Movie Maker** Android app → **Settings** → **FastAPI GPU Worker**, set:
- Android Emulator URL: `http://10.0.2.2:8000`
- Physical Device URL: `http://<YOUR_LAN_IP>:8000`
- Tap **Test Connection** to verify live GPU telemetry and queue depth.

> **Honest Capacity Notice:** True 5–10 minute 4K video generation requires dedicated GPU memory and significant render time. Never expect unlimited zero-cost 4K throughput on free-tier hardware or APIs.
