#!/usr/bin/env python3
"""Receive raw frames from the AmbiSync capture helper and save them as PNG files.

Expects the helper socket to be forwarded to the PC, e.g.:
    adb forward tcp:27183 localabstract:ambisync

Protocol: see docs/protocol.md.
"""
import argparse
import pathlib
import socket
import struct
import sys
import time

from PIL import Image

MAGIC = 0x414D4249  # "AMBI"
VERSION = 1
FORMAT_RGBA_8888 = 1
HANDSHAKE = struct.Struct(">iii")
FRAME_HEADER = struct.Struct(">iiqi")


def recv_exact(sock: socket.socket, n: int) -> bytes:
    buf = bytearray(n)
    view = memoryview(buf)
    pos = 0
    while pos < n:
        k = sock.recv_into(view[pos:], n - pos)
        if k == 0:
            raise EOFError("helper closed the connection")
        pos += k
    return bytes(buf)


def connect(host: str, port: int, timeout: float) -> socket.socket:
    """adb forward accepts the TCP connection even if the helper is not listening yet,
    so retry until a valid handshake arrives."""
    deadline = time.monotonic() + timeout
    while True:
        sock = None
        try:
            sock = socket.create_connection((host, port), timeout=5)
            magic, version, fmt = HANDSHAKE.unpack(recv_exact(sock, HANDSHAKE.size))
            if magic != MAGIC:
                raise SystemExit(f"bad magic 0x{magic:08x}")
            if version != VERSION or fmt != FORMAT_RGBA_8888:
                raise SystemExit(f"unsupported version {version} / format {fmt}")
            return sock
        except (OSError, EOFError):
            if sock:
                sock.close()
            if time.monotonic() > deadline:
                raise SystemExit(f"no helper handshake on {host}:{port} within {timeout:.0f} s")
            time.sleep(0.3)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=27183)
    ap.add_argument("--seconds", type=float, default=10, help="how long to receive")
    ap.add_argument("--save-every", type=int, default=30, help="save every n-th frame (0 = only first and last)")
    ap.add_argument("--scale", type=int, default=8, help="nearest-neighbour upscale factor for saved PNGs")
    ap.add_argument("--out", default="frames", help="output directory")
    ap.add_argument("--label", default="", help="prefix for file names, e.g. plex or hdmi")
    args = ap.parse_args()

    out = pathlib.Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    prefix = f"{args.label}_" if args.label else ""

    sock = connect(args.host, args.port, timeout=20)
    sock.settimeout(15)  # static content sends no frames; do not hang forever
    print(f"connected, receiving for {args.seconds:.0f} s ...")

    start = time.monotonic()
    count = 0
    nbytes = 0
    last = None
    first_ts = last_ts = None
    saved = []

    def save(img: Image.Image, idx: int) -> None:
        path = out / f"{prefix}frame_{idx:05d}.png"
        img.resize((img.width * args.scale, img.height * args.scale), Image.NEAREST).save(path)
        saved.append(path)

    try:
        while time.monotonic() - start < args.seconds:
            w, h, ts, length = FRAME_HEADER.unpack(recv_exact(sock, FRAME_HEADER.size))
            if length != w * h * 4:
                raise SystemExit(f"bad payload length {length} for {w}x{h}")
            data = recv_exact(sock, length)
            img = Image.frombytes("RGBA", (w, h), data).convert("RGB")
            if count == 0 or (args.save_every and count % args.save_every == 0):
                save(img, count)
            first_ts = ts if first_ts is None else first_ts
            last_ts = ts
            last = (img, count)
            count += 1
            nbytes += FRAME_HEADER.size + length
    except socket.timeout:
        print("no frame for 15 s (static picture?), stopping")
    except EOFError as e:
        print(f"stream ended: {e}")
    finally:
        sock.close()

    if last and (not saved or saved[-1].name != f"{prefix}frame_{last[1]:05d}.png"):
        save(*last)

    elapsed = time.monotonic() - start
    if count == 0:
        print("no frames received")
        return 1
    img = last[0]
    mean = [sum(c) / (img.width * img.height) for c in zip(*img.getdata())]
    span = (last_ts - first_ts) / 1e9 if count > 1 else 0
    print(f"frames: {count} ({img.width}x{img.height}) in {elapsed:.1f} s -> {count / elapsed:.1f} fps received")
    if span > 0:
        print(f"helper timestamps span {span:.1f} s -> {(count - 1) / span:.1f} fps captured")
    print(f"throughput: {nbytes / elapsed / 1024:.0f} KiB/s")
    print(f"mean colour of last frame (RGB): {mean[0]:.0f} {mean[1]:.0f} {mean[2]:.0f}")
    print(f"saved {len(saved)} PNGs to {out}/")
    return 0


if __name__ == "__main__":
    sys.exit(main())
