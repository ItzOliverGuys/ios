#!/usr/bin/env python3
"""CI probe for the iOS simulator Terraria trial: acts as the first step of a Terraria client.

Waits until something listens on 127.0.0.1:<port> (the simulator shares the Mac's network), sends
Terraria's "Hello" message (type 1, protocol string "Terraria279" for 1.4.4.9) and prints the
reply's message type: 3 means the server assigned a player slot, 2 is a kick with a reason, 37 asks
for a password. Then it disconnects. Exit code 0 when a reply came, 1 otherwise.
Usage: terraria-probe.py [port] [seconds to wait]
"""
import socket
import struct
import sys
import time

port = int(sys.argv[1]) if len(sys.argv) > 1 else 7777
deadline = time.time() + (int(sys.argv[2]) if len(sys.argv) > 2 else 1800)
version = b"Terraria279"
body = bytes([1, len(version)]) + version
packet = struct.pack("<H", len(body) + 2) + body

while time.time() < deadline:
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=5) as s:
            print(f"[probe] connected to 127.0.0.1:{port}", flush=True)
            time.sleep(1)
            s.sendall(packet)
            s.settimeout(30)
            reply = b""
            while len(reply) < 3:
                chunk = s.recv(3 - len(reply))
                if not chunk:
                    break
                reply += chunk
            if len(reply) == 3:
                length, kind = struct.unpack("<HB", reply)
                meaning = {3: "player slot assigned", 2: "kicked", 37: "password requested"}.get(kind, "other")
                print(f"[probe] reply: message type {kind} ({meaning}), length {length}", flush=True)
                sys.exit(0)
            print("[probe] the server closed the connection without a reply", flush=True)
            sys.exit(1)
    except (ConnectionRefusedError, socket.timeout, OSError):
        time.sleep(1)
print("[probe] nothing listened in time", flush=True)
sys.exit(1)
