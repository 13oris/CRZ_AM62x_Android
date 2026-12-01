#!/usr/bin/env python3
"""Install the CRZ audio demo using ADB or a connected GNU Screen UART session."""
import argparse
import hashlib
import ipaddress
from pathlib import Path
import shlex
import socket
import subprocess
import tempfile
import time
import uuid

PROJECT = Path(__file__).resolve().parents[1]
PACKAGE = "kr.crz.audio"
ACTIVITY = f"{PACKAGE}/.MainActivity"
MODELS = {
    "YAMNet.tflite": "141fba1cdaae842c816f28edc4937e8b4f0af4c8df21862ccc6b52dc567993c3",
    "yamnet_class_map.csv": "cdf24d193e196d9e95912a2667051ae203e92a2ba09449218ccb40ef787c6df2",
}


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def write_private(name, digest):
    dest = shlex.quote(f"files/{name}")
    return (
        'umask 077; mkdir -p files && tmp=$(mktemp files/crz-aer.XXXXXX) || exit 1; '
        f'if cat >"$tmp" && [ "$(sha256sum "$tmp" | cut -d " " -f1)" = {digest} ]; '
        f'then mv "$tmp" {dest}; rc=$?; else rc=1; fi; rm -f "$tmp"; exit "$rc"'
    )


class Uart:
    def __init__(self, session, host, board):
        self.screen = ["screen", "-S", session, "-p", "0", "-X"]
        self.host = host
        self.board = board

    def send(self, command):
        subprocess.run([*self.screen, "stuff", command + "\r"], check=True)

    def wait(self, marker):
        with tempfile.TemporaryDirectory(prefix="crz-screen-") as work:
            path = Path(work, "console.txt")
            end = time.monotonic() + 90
            while time.monotonic() < end:
                subprocess.run([*self.screen, "hardcopy", str(path)], check=True)
                lines = path.read_text(errors="replace").splitlines()
                for line in reversed(lines):
                    # Match only the shell's result line, not the echoed command.
                    if line.strip() in (marker + ":0", marker + ":1"):
                        if line.strip().endswith(":1"):
                            raise RuntimeError("\n".join(lines[-14:]))
                        return
                time.sleep(1)
            raise TimeoutError(f"UART command did not finish: {marker}")

    def transfer(self, data, make_command):
        marker = "CRZ_" + uuid.uuid4().hex[:10]
        with socket.socket() as server:
            server.bind((self.host, 0))
            server.listen(3)
            server.settimeout(20)
            port = server.getsockname()[1]
            command = make_command(f"nc -w 15 {self.host} {port} </dev/null")
            self.send(f"if {command}; then echo {marker}:0; else echo {marker}:1; fi")
            conn, peer = server.accept()
            with conn:
                if peer[0] != self.board:
                    raise RuntimeError(f"Unexpected Ethernet peer: {peer[0]}")
                conn.settimeout(20)
                conn.sendall(data)
                conn.shutdown(socket.SHUT_WR)
        self.wait(marker)

    def install(self, data):
        digest = sha256(data)
        def command(source):
            installer = (
                'tmp=$(mktemp /data/local/tmp/crz-aer.XXXXXX) || exit 1; '
                f'if {source} >"$tmp" && [ "$(sha256sum "$tmp" | cut -d " " -f1)" = {digest} ]; '
                'then chmod 644 "$tmp" && pm install -r "$tmp"; rc=$?; '
                'else rc=1; fi; rm -f "$tmp"; exit "$rc"'
            )
            return "su 0 sh -c " + shlex.quote(installer)
        self.transfer(data, command)

    def private_file(self, name, data):
        script = shlex.quote(write_private(name, sha256(data)))
        # The run-as context cannot use /dev/console for stdio. The child
        # sends its exit status through a pipe which the console shell reads.
        self.transfer(data, lambda source: (
            "sh -c " + shlex.quote(
                f'rc=$({source} | {{ run-as {PACKAGE} sh -c {script} >/dev/null 2>&1; '
                'echo $?; }); [ "$rc" = 0 ]'
            )
        ))

    def launch(self):
        marker = "CRZ_" + uuid.uuid4().hex[:10]
        self.send(f"am force-stop {PACKAGE}; if am start -n {ACTIVITY}; "
                  f"then echo {marker}:0; else echo {marker}:1; fi")
        self.wait(marker)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    transport = parser.add_mutually_exclusive_group(required=True)
    transport.add_argument("--adb", action="store_true", help="use a connected ADB transport")
    transport.add_argument("--screen-session", help="exact GNU Screen session from screen -ls")
    parser.add_argument("--serial", help="ADB serial when multiple devices are connected")
    parser.add_argument("--host-ip", type=ipaddress.IPv4Address)
    parser.add_argument("--board-ip", type=ipaddress.IPv4Address)
    parser.add_argument("--apk", type=Path, default=PROJECT / "dist/crz-audio-event-debug.apk")
    parser.add_argument("--model-dir", type=Path, help="original Linux model directory; omit for simulation")
    parser.add_argument("--config", type=Path, help="optional config.ini override")
    args = parser.parse_args()
    if args.screen_session and (not args.host_ip or not args.board_ip or args.serial):
        parser.error("UART needs --host-ip and --board-ip")
    if args.adb and (args.host_ip or args.board_ip):
        parser.error("IP options belong to UART mode")

    data = args.apk.read_bytes()
    inputs = {}
    if args.model_dir:
        for name, digest in MODELS.items():
            payload = (args.model_dir / name).read_bytes()
            if sha256(payload) != digest:
                parser.error(f"SHA-256 mismatch: {name}")
            inputs[name] = payload
    if args.config:
        inputs["config.ini"] = args.config.read_bytes()

    print(f"APK SHA-256 {sha256(data)}", flush=True)
    if args.adb:
        adb = ["adb", "-s", args.serial] if args.serial else ["adb"]
        subprocess.run([*adb, "install", "-r", str(args.apk)], check=True)
        for name, payload in inputs.items():
            command = f"run-as {PACKAGE} sh -c {shlex.quote(write_private(name, sha256(payload)))}"
            subprocess.run([*adb, "shell", "-T", command], input=payload, check=True)
        subprocess.run([*adb, "shell", "am", "force-stop", PACKAGE], check=True)
        subprocess.run([*adb, "shell", "am", "start", "-n", ACTIVITY], check=True)
    else:
        uart = Uart(args.screen_session, str(args.host_ip), str(args.board_ip))
        uart.install(data)
        for name, payload in inputs.items():
            uart.private_file(name, payload)
        uart.launch()
    print("Installed and requested launch. Check the board LCD for CRZ Audio Events.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, subprocess.CalledProcessError) as error:
        raise SystemExit(str(error))
