#!/usr/bin/env python3
"""Generate the streams the mock serves, with ffmpeg, into the gitignored media/ folder.

    python3 gen_media.py           # test patterns
    python3 gen_media.py --demo    # slow abstract motion made from the demo artwork (media-demo/)
"""

import argparse
import os
import subprocess

HERE = os.path.dirname(os.path.abspath(__file__))
FPS = 30


def run(args):
    subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-y"] + args, check=True)


def video_input(demo, index, size, seconds):
    if not demo:
        source = ["testsrc2", "smptehdbars", "testsrc"][index % 3]
        return ["-f", "lavfi", "-i", "%s=size=%s:rate=%d:duration=%d" % (source, size, FPS, seconds)]
    art = os.path.join(HERE, "art", "out", "m%02db.jpg" % (index * 4 % 24))
    return ["-loop", "1", "-framerate", str(FPS), "-t", str(seconds), "-i", art]


def video_filter(demo, size, seconds):
    if not demo:
        return []
    # A slow push-in; upscaled first so zoompan does not jitter
    return ["-vf", "scale=3840:2160,zoompan=z='1+0.12*on/%d':x='(iw-iw/zoom)*0.7':y='(ih-ih/zoom)/2':d=1:s=%s:fps=%d"
            % (seconds * FPS, size, FPS)]


def encode(bitrate):
    return ["-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-b:v", bitrate, "-maxrate", bitrate,
            "-bufsize", bitrate, "-g", str(FPS), "-keyint_min", str(FPS), "-sc_threshold", "0"]


def tone(frequency, seconds):
    return ["-f", "lavfi", "-i", "sine=frequency=%d:sample_rate=48000:duration=%d" % (frequency, seconds)]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--demo", action="store_true")
    demo = parser.parse_args().demo
    root = os.path.join(HERE, "media-demo" if demo else "media")
    for sub in ("live", "vod", "hls"):
        os.makedirs(os.path.join(root, sub), exist_ok=True)

    live_s = 30
    for i, size in enumerate(["1280x720", "1920x1080", "1280x720"]):
        out = os.path.join(root, "live", "ch%d.ts" % i)
        run(video_input(demo, i, size, live_s) + tone(220 + i * 110, live_s) + tone(440, live_s)
            + video_filter(demo, size, live_s)
            + ["-map", "0:v", "-map", "1:a", "-map", "2:a"] + encode("3M" if "1920" in size else "2M")
            + ["-c:a:0", "aac", "-b:a:0", "128k", "-ac:a:0", "2", "-c:a:1", "ac3", "-b:a:1", "192k", "-ac:a:1", "2",
               "-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=spa",
               "-t", str(live_s), "-muxrate", "4M" if "1920" in size else "2800k", "-f", "mpegts", out])
        with open(out + ".duration", "w") as handle:
            handle.write(str(live_s))

    run(["-i", os.path.join(root, "live", "ch0.ts"), "-map", "0:v", "-map", "0:a:0", "-c", "copy", "-f", "segment",
         "-segment_time", "2", "-segment_format", "mpegts", os.path.join(root, "hls", "seg%03d.ts")])

    subtitles = []
    for lang, word in (("eng", "Subtitle"), ("fre", "Sous-titre"), ("spa", "Subtitulo")):
        path = os.path.join(root, "vod", "%s.srt" % lang)
        with open(path, "w") as handle:
            for n in range(60):
                stamp = lambda s: "%02d:%02d:%02d,000" % (s // 3600, s % 3600 // 60, s % 60)
                handle.write("%d\n%s --> %s\n%s %d\n\n" % (n + 1, stamp(n * 5), stamp(n * 5 + 4), word, n + 1))
        subtitles.append((lang, path))

    vod_s = 300
    for ext, sub_codec in (("mp4", "mov_text"), ("mkv", "srt")):
        inputs = video_input(demo, 1, "1280x720", vod_s) + tone(300, vod_s) + tone(500, vod_s) + tone(700, vod_s)
        for _, path in subtitles:
            inputs += ["-i", path]
        maps = ["-map", "0:v", "-map", "1:a", "-map", "2:a", "-map", "3:a", "-map", "4", "-map", "5", "-map", "6"]
        meta = []
        for i, lang in enumerate(("eng", "spa", "fre")):
            meta += ["-metadata:s:a:%d" % i, "language=%s" % lang]
        for i, (lang, _) in enumerate(subtitles):
            meta += ["-metadata:s:s:%d" % i, "language=%s" % lang]
        flags = ["-movflags", "+faststart"] if ext == "mp4" else []
        run(inputs + video_filter(demo, "1280x720", vod_s) + maps + encode("1500k")
            + ["-c:a:0", "aac", "-ac:a:0", "2", "-c:a:1", "aac", "-ac:a:1", "2", "-c:a:2", "ac3", "-ac:a:2", "6",
               "-c:s", sub_codec, "-t", str(vod_s)] + meta + flags + [os.path.join(root, "vod", "feature.%s" % ext)])
    print("media written to", root)


if __name__ == "__main__":
    main()
