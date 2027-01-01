import asyncio
import os
import shutil
import uuid
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Dict, List, Optional

from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

from ffmpeg_pipeline import assemble_movie_mp4
from providers import get_provider

API_TOKEN = os.getenv("WORKER_API_TOKEN", "")
ACTIVE_PROVIDER_NAME = os.getenv("VIDEO_PROVIDER", "storyboard_ffmpeg")
OUTPUT_DIR = Path(os.getenv("OUTPUT_DIR", "./storage/outputs"))
OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
MAX_CONCURRENT_JOBS = int(os.getenv("MAX_CONCURRENT_JOBS", "1"))


class ScenePayload(BaseModel):
    scene_index: int
    chapter_title: str
    duration_seconds: int = Field(ge=3, le=180)
    visual_prompt: str
    camera_movement: str = "Slow dolly in"
    transition_type: str = "Crossfade"
    narration_en: str = ""
    narration_bn: str = ""
    subtitle_text: str = ""


class CreateRenderJobRequest(BaseModel):
    project_id: str
    title: str
    style: str
    quality: str = "1080p"
    duration_minutes: int = Field(ge=5, le=10)
    language: str = "BILINGUAL"
    provider: str = ACTIVE_PROVIDER_NAME
    character_bible: str = ""
    music_style: str = ""
    scenes: List[ScenePayload]


class JobState(BaseModel):
    job_id: str
    status: str
    stage: str
    progress_percent: int = 0
    output_video_url: Optional[str] = None
    error_message: Optional[str] = None
    quota_message: Optional[str] = None


jobs: Dict[str, JobState] = {}
job_queue: asyncio.Queue = asyncio.Queue()
semaphore = asyncio.Semaphore(MAX_CONCURRENT_JOBS)


def verify_auth(authorization: Optional[str] = Header(default=None)):
    if not API_TOKEN:
        return
    if not authorization or authorization != f"Bearer {API_TOKEN}":
        raise HTTPException(status_code=401, detail="Invalid or missing Bearer token.")


async def worker_loop():
    while True:
        job_id, req = await job_queue.get()
        async with semaphore:
            state = jobs.get(job_id)
            if not state or state.status == "CANCELLED":
                job_queue.task_done()
                continue
            try:
                provider = get_provider(req.provider or ACTIVE_PROVIDER_NAME)
                state.status = "RUNNING"
                state.stage = f"Rendering {len(req.scenes)} scenes via {provider.name}"
                state.progress_percent = 5
                work_dir = OUTPUT_DIR / job_id
                work_dir.mkdir(parents=True, exist_ok=True)
                clip_paths: List[Path] = []
                for idx, scene in enumerate(req.scenes):
                    if state.status == "CANCELLED":
                        raise asyncio.CancelledError()
                    state.stage = f"Generating clip {idx + 1}/{len(req.scenes)}"
                    clip_path = await provider.render_scene_clip(
                        scene=scene,
                        style=req.style,
                        quality=req.quality,
                        character_bible=req.character_bible,
                        output_path=work_dir / f"scene_{idx:03d}.mp4",
                    )
                    clip_paths.append(clip_path)
                    state.progress_percent = 10 + int(((idx + 1) / len(req.scenes)) * 75)

                state.stage = "Assembling MP4 & subtitles with FFmpeg"
                final_mp4 = OUTPUT_DIR / f"{job_id}_final.mp4"
                await assemble_movie_mp4(clip_paths, req.scenes, final_mp4, work_dir)
                state.status = "COMPLETED"
                state.stage = "Ready for download"
                state.progress_percent = 100
                state.output_video_url = f"/api/v1/jobs/{job_id}/download"
            except asyncio.CancelledError:
                state.status = "CANCELLED"
                state.stage = "Cancelled by user"
            except Exception as exc:
                state.status = "FAILED"
                state.stage = "Failed"
                state.error_message = str(exc)
            finally:
                job_queue.task_done()


@asynccontextmanager
async def lifespan(_: FastAPI):
    task = asyncio.create_task(worker_loop())
    yield
    task.cancel()


app = FastAPI(title="AI Movie Maker GPU Worker", version="1.0.0", lifespan=lifespan)


@app.get("/api/v1/health")
async def health():
    gpu_available = shutil.which("nvidia-smi") is not None
    gpu_name = "NVIDIA CUDA GPU" if gpu_available else "CPU Only (FFmpeg mode)"
    return {
        "status": "ok",
        "gpu_available": gpu_available,
        "gpu_name": gpu_name,
        "active_provider": ACTIVE_PROVIDER_NAME,
        "supported_providers": [
            "storyboard_ffmpeg",
            "self_hosted_wan21",
            "self_hosted_cogvideox",
            "replicate_gateway",
        ],
        "queue_depth": job_queue.qsize(),
        "max_concurrent_jobs": MAX_CONCURRENT_JOBS,
        "quota_note": "Throughput depends strictly on local GPU VRAM, disk space, and configured API quotas.",
    }


@app.post("/api/v1/jobs", response_model=JobState, dependencies=[Depends(verify_auth)])
async def create_job(req: CreateRenderJobRequest):
    job_id = f"worker_{uuid.uuid4().hex[:10]}"
    state = JobState(
        job_id=job_id,
        status="QUEUED",
        stage="Waiting in GPU worker queue",
        progress_percent=0,
        quota_message=f"Active concurrency cap: {MAX_CONCURRENT_JOBS} job(s).",
    )
    jobs[job_id] = state
    await job_queue.put((job_id, req))
    return state


@app.get("/api/v1/jobs/{job_id}", response_model=JobState, dependencies=[Depends(verify_auth)])
async def get_job(job_id: str):
    state = jobs.get(job_id)
    if not state:
        raise HTTPException(status_code=404, detail="Job not found")
    return state


@app.post("/api/v1/jobs/{job_id}/cancel", response_model=JobState, dependencies=[Depends(verify_auth)])
async def cancel_job(job_id: str):
    state = jobs.get(job_id)
    if not state:
        raise HTTPException(status_code=404, detail="Job not found")
    state.status = "CANCELLED"
    state.stage = "Cancelled by user"
    return state


@app.get("/api/v1/jobs/{job_id}/download", dependencies=[Depends(verify_auth)])
async def download_job(job_id: str):
    final_mp4 = OUTPUT_DIR / f"{job_id}_final.mp4"
    if not final_mp4.exists():
        raise HTTPException(status_code=404, detail="Rendered video not available yet")
    return FileResponse(final_mp4, media_type="video/mp4", filename=f"{job_id}.mp4")
