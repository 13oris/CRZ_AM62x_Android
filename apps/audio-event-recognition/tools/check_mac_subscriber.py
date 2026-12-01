#!/usr/bin/env python3
"""Exercise the supplied Mac client's actual MQTT session and JSON formatter."""
import argparse
import json
import runpy
import signal


class Complete(Exception):
    pass


class TimedOut(Exception):
    pass


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("client", help="path to the original client.txt or its .py copy")
    parser.add_argument("host")
    parser.add_argument("port", type=int)
    parser.add_argument("--expect", type=int, default=1)
    parser.add_argument("--timeout", type=int, default=12)
    args = parser.parse_args()
    session = runpy.run_path(args.client)["session"]
    scope = session.__globals__
    describe = scope["describe"]
    received = []

    def inspect(payload):
        event = json.loads(payload)
        assert set(event) == {"device", "event_id", "class", "score", "threshold", "time"}
        assert all(type(event[key]) is str for key in ("device", "class"))
        assert all(type(event[key]) is int for key in ("event_id", "time"))
        assert all(type(event[key]) in (float, int) and 0 <= event[key] <= 1
                   for key in ("score", "threshold"))
        assert event["event_id"] >= 1 and event["time"] > 0
        if received:
            assert event["event_id"] > received[-1]["event_id"]
        received.append(event)
        return describe(payload)

    class SpeechCapture:
        def put(self, text):
            print(f"TTS request: {text}", flush=True)
            if len(received) > args.expect:
                raise AssertionError("Unexpected publish")
            if args.expect == 1:
                raise Complete

    def on_timeout(_signum, _frame):
        raise TimedOut

    scope["describe"] = inspect
    scope["show_alert"] = lambda title, details: print(f"Popup request: {title} / {details}", flush=True)
    scope["speech"] = SpeechCapture()
    signal.signal(signal.SIGALRM, on_timeout)
    signal.alarm(args.timeout)
    try:
        session(args.host, args.port)
    except (Complete, TimedOut):
        print(f"Received {len(received)} message(s); expected {args.expect}", flush=True)
        if len(received) != args.expect:
            raise SystemExit(1)
    finally:
        signal.alarm(0)


if __name__ == "__main__":
    main()
