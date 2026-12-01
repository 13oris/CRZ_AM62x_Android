#!/usr/bin/env python3
"""Compare Android CSV with original Linux DSP and a host LiteRT interpreter."""
import argparse
import csv
from pathlib import Path
import platform
import subprocess
import tempfile
import wave

from ai_edge_litert.interpreter import Interpreter, OpResolverType
import numpy as np

FRAME = 15600
HOP = 7680
CLASSES = 521
HEADER = ["frame", "end_sample", "dbfs"] + list(range(CLASSES))


def reference(args, work):
    source = args.linux_checkout / "overlay" / "audio-event-recognition" / "src"
    binary = work / "linux-pcm"
    link = "-Wl,-dead_strip" if platform.system() == "Darwin" else "-Wl,--gc-sections"
    subprocess.run(
        ["cc", "-D_GNU_SOURCE", "-O2", "-ffp-contract=off", "-ffunction-sections",
         "-fdata-sections", link, "-I", str(source), str(Path(__file__).with_name("linux_pcm_ref.c")),
         "-lm", "-o", str(binary)], check=True
    )
    model = Interpreter(model_path=str(args.model), num_threads=args.threads,
                        experimental_op_resolver_type=OpResolverType.BUILTIN_WITHOUT_DEFAULT_DELEGATES)
    input_tensor, = model.get_input_details()
    if list(input_tensor["shape_signature"]) == [-1]:
        model.resize_tensor_input(input_tensor["index"], [FRAME], strict=True)
    elif list(input_tensor["shape"]) != [FRAME]:
        raise ValueError(f"Unexpected waveform shape {input_tensor['shape']}")
    if input_tensor["dtype"] != np.float32:
        raise ValueError("Expected FLOAT32 waveform")
    model.allocate_tensors()
    score_tensor, = [item for item in model.get_output_details()
                     if item["dtype"] == np.float32 and item["shape"][-1] == CLASSES]

    with wave.open(str(args.wav), "rb") as wav, tempfile.TemporaryFile() as pcm:
        channels, rate = wav.getnchannels(), wav.getframerate()
        if wav.getsampwidth() != 2 or channels not in (1, 2) or not 8000 <= rate <= 192000:
            raise ValueError("Expected PCM16 mono/stereo WAV at 8–192 kHz")
        # Read input in bounded blocks and use the unmodified Linux conversion and framing.
        while True:
            chunk = wav.readframes(4096)
            if not chunk:
                break
            pcm.write(chunk)
        pcm.seek(0)
        with subprocess.Popen([binary, str(rate), str(channels)], stdin=pcm, stdout=subprocess.PIPE) as process:
            with args.reference_csv.open("w", newline="") as output:
                writer = csv.writer(output)
                writer.writerow(HEADER)
                seq = 0
                while True:
                    frame = process.stdout.read((FRAME + 1) * 4)
                    if not frame:
                        break
                    values = np.frombuffer(frame, np.float32)
                    if values.size != FRAME + 1:
                        raise ValueError("Incomplete reference DSP frame")
                    model.set_tensor(input_tensor["index"], values[1:])
                    model.invoke()
                    scores = model.get_tensor(score_tensor["index"]).reshape(-1, CLASSES).mean(axis=0)
                    writer.writerow([seq, FRAME + seq * HOP, format(values[0], ".9g"), *scores])
                    seq += 1
                if process.wait() != 0 or not seq:
                    raise ValueError("Linux DSP failed or no complete frame")
    print(f"Reference frames: {seq}")


def compare(args):
    ref = np.loadtxt(args.reference_csv, skiprows=1, delimiter=",", ndmin=2)
    android = np.loadtxt(args.android_csv, skiprows=1, delimiter=",", ndmin=2)
    if ref.shape != android.shape or not np.array_equal(ref[:, :2], android[:, :2]):
        raise ValueError(f"Frame count or alignment differs: {ref.shape} vs {android.shape}")
    delta = abs(ref[:, 3:] - android[:, 3:])
    db_delta = abs(ref[:, 2] - android[:, 2]).max()
    top_matches = np.count_nonzero(ref[:, 3:].argmax(axis=1) == android[:, 3:].argmax(axis=1))
    print(f"Frames={len(ref)}, scores/frame={CLASSES}, max_abs={delta.max():.8g}, "
          f"mean_abs={delta.mean():.8g}, max_dbfs_delta={db_delta:.8g}, "
          f"top1_match={top_matches}/{len(ref)}")
    if delta.max() > args.score_atol or db_delta > 0.01 or top_matches != len(ref):
        raise SystemExit("Comparison exceeded tolerances")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("linux_checkout", type=Path)
    parser.add_argument("model", type=Path)
    parser.add_argument("wav", type=Path)
    parser.add_argument("reference_csv", type=Path)
    parser.add_argument("--android-csv", type=Path)
    parser.add_argument("--threads", type=int, default=3)
    parser.add_argument("--score-atol", type=float, default=0.001)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as work:
        reference(args, Path(work))
    if args.android_csv:
        compare(args)


if __name__ == "__main__":
    main()
