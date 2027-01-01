import asyncio
from pathlib import Path
from typing import List


def _format_srt_time(seconds: float) -> str:
    ms = int(round(seconds * 1000))
    hrs = ms // 3_600_000
    mins = (ms // 60_000) % 60
    secs = (ms // 1000) % 60
    rem = ms % 1000
    return f"{hrs:02d}:{mins:02d}:{secs:02d},{rem:03d}"


async def assemble_movie_mp4(
    clip_paths: List[Path],
    scenes: list,
    output_mp4: Path,
    work_dir: Path,
) -> Path:
    concat_file = work_dir / "concat.txt"
    concat_file.write_text("\n".join(f"file '{p.resolve()}'" for p in clip_paths), encoding="utf-8")

    srt_file = work_dir / "subtitles.srt"
    cursor = 0.0
    srt_lines = []
    for idx, scene in enumerate(scenes):
        dur = max(3, int(scene.duration_seconds))
        text = (scene.subtitle_text or scene.narration_en or scene.narration_bn).strip()
        if text:
            srt_lines.append(f"{idx + 1}\n{_format_srt_time(cursor)} --> {_format_srt_time(cursor + dur - 0.2)}\n{text}\n")
        cursor += dur
    srt_file.write_text("\n".join(srt_lines), encoding="utf-8")

    cmd = [
        "ffmpeg", "-y",
        "-f", "concat", "-safe", "0", "-i", str(concat_file),
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-movflags", "+faststart",
        str(output_mp4),
    ]
    proc = await asyncio.create_subprocess_exec(*cmd, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
    _, err = await proc.communicate()
    if proc.returncode != 0:
        raise RuntimeError(f"FFmpeg assembly failed: {err.decode()[:400]}")
    return output_mp4
