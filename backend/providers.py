import asyncio
import os
from abc import ABC, abstractmethod
from pathlib import Path


def quality_to_resolution(quality: str) -> str:
    if quality == "4K":
        return "3840x2160"
    if quality == "1080p":
        return "1920x1080"
    return "1280x720"


class VideoProvider(ABC):
    name: str

    @abstractmethod
    async def render_scene_clip(
        self,
        scene,
        style: str,
        quality: str,
        character_bible: str,
        output_path: Path,
    ) -> Path:
        raise NotImplementedError


class StoryboardFfmpegProvider(VideoProvider):
    """Zero-GPU smoke-test provider using FFmpeg color slate + text overlay."""

    name = "storyboard_ffmpeg"

    async def render_scene_clip(self, scene, style: str, quality: str, character_bible: str, output_path: Path) -> Path:
        size = quality_to_resolution(quality)
        duration = max(3, min(scene.duration_seconds, 120))
        safe_title = scene.chapter_title.replace(":", " ").replace("'", "")
        cmd = [
            "ffmpeg", "-y",
            "-f", "lavfi", "-i", f"color=c=#0b0c10:s={size}:d={duration}:r=24",
            "-vf", f"drawtext=text='{safe_title}':fontcolor=#f5a623:fontsize=48:x=(w-text_w)/2:y=(h-text_h)/2",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "veryfast",
            str(output_path),
        ]
        proc = await asyncio.create_subprocess_exec(*cmd, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
        _, err = await proc.communicate()
        if proc.returncode != 0:
            raise RuntimeError(f"FFmpeg clip failed: {err.decode()[:400]}")
        return output_path


class Wan21SelfHostedProvider(VideoProvider):
    """Adapter hook for self-hosted Wan2.1 / ComfyUI / Diffusers GPU inference."""

    name = "self_hosted_wan21"

    async def render_scene_clip(self, scene, style: str, quality: str, character_bible: str, output_path: Path) -> Path:
        endpoint = os.getenv("WAN21_INFERENCE_URL")
        if not endpoint:
            raise RuntimeError(
                "WAN21_INFERENCE_URL is not configured. Point it to your self-hosted Wan2.1/ComfyUI GPU server."
            )
        raise NotImplementedError(f"Connect your Wan2.1 pipeline at {endpoint} and write MP4 to {output_path}.")


class ReplicateGatewayProvider(VideoProvider):
    """Replaceable Replicate API gateway adapter."""

    name = "replicate_gateway"

    async def render_scene_clip(self, scene, style: str, quality: str, character_bible: str, output_path: Path) -> Path:
        token = os.getenv("REPLICATE_API_TOKEN")
        if not token:
            raise RuntimeError("REPLICATE_API_TOKEN environment variable is missing.")
        raise NotImplementedError("Invoke your selected Replicate video model ID and download the clip to output_path.")


def get_provider(provider_name: str) -> VideoProvider:
    if provider_name == "self_hosted_wan21":
        return Wan21SelfHostedProvider()
    if provider_name == "replicate_gateway":
        return ReplicateGatewayProvider()
    return StoryboardFfmpegProvider()
