#!/usr/bin/env python3
"""Edits a video the way an AI client does: JSON-RPC over `cipcit --mcp headless`.

    python3 scripts/ci/cipcit_ai_e2e.py APP OUTDIR

A new project from media ffmpeg makes here, split in two, given a title and a
colour effect, exported, and the file checked with ffprobe and by its pixels.
The traffic is kept in OUTDIR/mcp-transcript.jsonl and the server's log in
OUTDIR/mcp-server.log. Needs ffmpeg and ffprobe on PATH, and Pillow.
"""
import json
import os
import queue
import shutil
import subprocess
import sys
import tempfile
import threading
import time

from cipcit_common import Report, changed, colourfulness, colours, run

PROTOCOL = "2025-11-25"
NEEDED = ["project_create", "media_import", "timeline_read", "clips_add_sequence", "clips_split",
          "title_add", "effects_list", "clip_update", "project_save", "export_start", "export_wait",
          "preview_frame"]


class Server:
    def __init__(self, app, home, out):
        env = dict(os.environ, HOME=home)
        env.pop("CONCAT_MCP_ROOTS", None)
        env.pop("CIPCIT_MCP_ROOTS", None)
        self.log = open(os.path.join(out, "mcp-server.log"), "wb")
        self.transcript = open(os.path.join(out, "mcp-transcript.jsonl"), "w", encoding="utf-8")
        self.proc = subprocess.Popen([app, "--mcp", "headless"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=self.log, env=env)
        self.lines = queue.Queue()
        threading.Thread(target=self._read, daemon=True).start()
        self.next_id = 0

    def _read(self):
        for line in self.proc.stdout:
            self.lines.put(line.decode("utf-8", errors="replace"))
        self.lines.put(None)

    def _send(self, message):
        text = json.dumps(message)
        self.transcript.write(f'{{"sent": {text[:4000]}}}\n' if len(text) <= 4000 else
                              json.dumps({"sent": text[:4000]}) + "\n")
        self.proc.stdin.write((text + "\n").encode())
        self.proc.stdin.flush()

    def notify(self, method):
        self._send({"jsonrpc": "2.0", "method": method})

    def request(self, method, params, timeout=120):
        self.next_id += 1
        self._send({"jsonrpc": "2.0", "id": self.next_id, "method": method, "params": params})
        deadline = time.time() + timeout
        while True:
            try:
                line = self.lines.get(timeout=max(deadline - time.time(), 0.1))
            except queue.Empty:
                raise RuntimeError(f"{method}: no answer in {timeout} s") from None
            if line is None:
                raise RuntimeError(f"{method}: the server closed its output (exit {self.proc.poll()})")
            self.transcript.write(json.dumps({"received": line[:4000]}) + "\n")
            # Every line on stdout must be a JSON-RPC message: a stray print
            # would break a real client, so it fails here too.
            message = json.loads(line)
            if message.get("id") != self.next_id:
                continue
            if "error" in message:
                raise RuntimeError(f"{method}: {message['error']}")
            return message["result"]

    def tool(self, name, arguments, timeout=120):
        result = self.request("tools/call", {"name": name, "arguments": arguments}, timeout=timeout)
        texts = [block.get("text", "") for block in result.get("content", []) if block.get("type") == "text"]
        if result.get("isError"):
            raise RuntimeError(f"{name}: {' '.join(texts)[:400]}")
        if result.get("structuredContent") is not None:
            return result["structuredContent"]
        return json.loads(texts[0]) if texts else {}

    def close(self):
        self.proc.stdin.close()
        try:
            return self.proc.wait(timeout=60)
        finally:
            if self.proc.poll() is None:
                self.proc.kill()
            self.transcript.close()
            self.log.close()


def probe(path):
    text = run(["ffprobe", "-v", "error", "-show_entries",
                "stream=codec_type,codec_name,width,height:format=duration,size", "-of", "json", path],
               capture_output=True, text=True).stdout
    return json.loads(text)


def frame(video, at, path):
    run(["ffmpeg", "-v", "error", "-y", "-ss", str(at), "-i", video, "-frames:v", "1", path])


def videos(timeline):
    return [clip for clip in timeline["timeline"]["clips"] if clip["kind"] == "video"]


def scenario(report, app, out, home):
    work = os.path.join(home, "cipcit-ai")
    os.makedirs(work)
    source = os.path.join(work, "source.mp4")
    run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=30:d=6",
         "-f", "lavfi", "-i", "sine=frequency=440:duration=6",
         "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", source])

    server = Server(app, home, out)
    try:
        hello = server.request("initialize", {"protocolVersion": PROTOCOL, "capabilities": {},
                                              "clientInfo": {"name": "cipcit-ci", "version": "1"}})
        server.notify("notifications/initialized")
        name = hello.get("serverInfo", {}).get("name")
        report.check("the server names itself cipcit", name == "cipcit", f"serverInfo.name is {name!r}")

        tools = [tool["name"] for tool in server.request("tools/list", {})["tools"]]
        missing = [tool for tool in NEEDED if tool not in tools]
        report.check("the tools an edit needs are listed", not missing,
                     f"missing {missing}" if missing else f"{len(tools)} tools")
        version = next((tool for tool in tools if tool.endswith("_version")), None)
        if version:
            report.note(f"{version}: {json.dumps(server.tool(version, {}))[:200]}")

        project = os.path.join(work, "ai-edit")
        server.tool("project_create", {"location": work, "name": "ai-edit", "video": {
            "width": 640, "height": 360, "rateNum": 30, "rateDen": 1}})
        report.check("project created", os.path.isdir(project), project)

        media = server.tool("media_import", {"path": project, "file": source})["createdId"]
        report.ok("media imported", f"id {media}")
        server.tool("clips_add_sequence", {"path": project, "mediaIds": [media], "start": 0})
        clips = videos(server.tool("timeline_read", {"path": project}))
        if not report.check("clip on the timeline", len(clips) == 1 and abs(clips[0]["duration"] - 6) < 0.3,
                            json.dumps(clips)):
            raise RuntimeError("nothing to edit")

        server.tool("clips_split", {"path": project, "clipIds": [clips[0]["id"]], "time": 3.0})
        clips = videos(server.tool("timeline_read", {"path": project}))
        report.check("clip split at 3 s", len(clips) == 2 and all(abs(c["duration"] - 3) < 0.3 for c in clips),
                     json.dumps([(c["start"], c["duration"]) for c in clips]))

        title = server.tool("title_add", {"path": project, "start": 0.0, "duration": 3.0, "above": True,
                                          "style": {"content": "CipCit AI", "fontSize": 0.2}})["createdId"]
        report.ok("title added", f"id {title}")

        listed = server.tool("effects_list", {})
        effects = listed if isinstance(listed, list) else next(v for v in listed.values() if isinstance(v, list))
        # Black and white, because the pixels then say without doubt whether it ran.
        chosen = next((e for e in effects if e["id"].endswith(".mono")), None)
        if chosen is None:
            raise RuntimeError("effects_list has no .mono package: " + ", ".join(e["id"] for e in effects)[:300])
        server.tool("clip_update", {"path": project, "clipId": clips[-1]["id"],
                                    "patch": {"videoEffects": [{"id": chosen["id"], "params": {}}]}})
        timeline = server.tool("timeline_read", {"path": project})
        applied = [c for c in videos(timeline) if chosen["id"] in (c.get("effects") or [])]
        report.check("effect applied to the second half", len(applied) == 1,
                     f"{chosen['id']} on {[c['id'] for c in applied]}")
        with open(os.path.join(out, "timeline.json"), "w", encoding="utf-8") as handle:
            json.dump(timeline, handle, indent=2)

        server.tool("project_save", {"path": project})
        preview = os.path.join(project, "preview.png")
        server.tool("preview_frame", {"path": project, "time": 1.0, "output": preview}, timeout=300)
        report.check("preview frame written", os.path.isfile(preview) and colours(preview) > 8, preview)
        if os.path.isfile(preview):
            shutil.copy(preview, os.path.join(out, "preview-1s.png"))

        output = os.path.join(work, "cipcit-ai.mp4")
        job = server.tool("export_start", {"path": project, "output": output})["job"]
        deadline = time.time() + 1200
        while True:
            status = server.tool("export_wait", {"job": job, "timeoutSeconds": 120}, timeout=200)
            if status.get("state") != "running" or time.time() > deadline:
                break
        if not report.check("export finished", status.get("state") == "done", json.dumps(status)[:400]):
            raise RuntimeError("no export to check")
    finally:
        code = server.close()
    report.check("the server exits cleanly when its input closes", code == 0, f"exit {code}")

    shutil.copy(output, os.path.join(out, "cipcit-ai.mp4"))
    facts = probe(output)
    streams = {s["codec_type"]: s for s in facts["streams"]}
    picture = streams.get("video", {})
    duration = float(facts["format"]["duration"])
    report.check("ffprobe: H.264 at 640x360", picture.get("codec_name") == "h264"
                 and (picture.get("width"), picture.get("height")) == (640, 360), json.dumps(picture))
    report.check("ffprobe: an audio stream", "audio" in streams, streams.get("audio", {}).get("codec_name", "none"))
    report.check("ffprobe: 6 s long", abs(duration - 6) < 0.5, f"{duration:.3f} s, {facts['format']['size']} bytes")

    # The picture, not only the container: each edit must show in the pixels.
    frames = {}
    for at in (1.0, 4.5):
        for kind, video in (("export", output), ("source", source)):
            frames[kind, at] = os.path.join(out, f"{kind}-{at}s.png")
            frame(video, at, frames[kind, at])
    # The title sits in the middle; the top band has none, and so measures
    # what encoding alone changes.
    middle = changed(frames["source", 1.0], frames["export", 1.0], (64, 137, 576, 223))
    top = changed(frames["source", 1.0], frames["export", 1.0], (0, 0, 640, 72))
    report.check("the title shows in the exported frame at 1 s", middle - top > 0.05,
                 f"{middle:.1%} of the middle differs from the source, {top:.1%} of the top band")
    before, after = colourfulness(frames["source", 4.5]), colourfulness(frames["export", 4.5])
    report.check("the black-and-white effect shows in the exported frame at 4.5 s", after < before * 0.25,
                 f"colourfulness {before:.0f} in the source, {after:.0f} in the export")


def main():
    app, out = os.path.abspath(sys.argv[1]), sys.argv[2]
    os.makedirs(out, exist_ok=True)
    report = Report("CipCit driven by an AI client over MCP (headless, software GPU)")
    # A home of its own: what the server may write is decided by HOME.
    with tempfile.TemporaryDirectory(prefix="cipcit-home-") as home:
        with report.step("the whole edit"):
            scenario(report, app, out, home)
    return report.finish()


if __name__ == "__main__":
    sys.exit(main())
