"""Show what the nodes on this computer are doing, one readable line at a time.

usage: python watch.py [--since 10m] [--all]

It reads the logs of all the nodes running here, also those that start later. It changes nothing: close it with Ctrl+C.
--since shows also what happened before, --all also the checks of `/v1/health`, which Docker repeats every 30 seconds.
"""

import argparse
import json
import os
import subprocess
import sys
import threading
import time
from datetime import UTC, datetime
from typing import Any

GREEN, YELLOW, RED, GREY, BOLD, PLAIN = "\033[32m", "\033[33m", "\033[31m", "\033[90m", "\033[1m", "\033[0m"
CONTAINERS = ["docker", "ps", "-q", "--filter", "label=com.docker.compose.service=edge", "--filter", "name=artlens-"]

Event = dict[str, Any]


def seconds(event: Event, *names: str) -> str:
    return f"{sum(event.get(name) or 0 for name in names) / 1000:.2f} s"


def photo(event: Event) -> tuple[str, str]:
    """The outcome of the recognition on the edge."""
    found = [
        f"{match.get('name', match['artwork_id'])} (score {match['score']}, points {match['points']})"
        for match in event["best"]
    ]
    times = f"{event['candidates']} works compared in {seconds(event, 'wait_ms', 'model_ms', 'details_ms')}"
    if event["recognized"]:
        text = f"{BOLD}RECOGNIZED by the edge: {found[0]}{PLAIN}{GREEN}; needed {event['min_score']}"
        return GREEN, text + (f"; second {found[1]}" if len(found) > 1 else "") + f"; {times}"
    closest = f"closest {found[0]}, needed {event['min_score']}" if found else "no artwork nearby"
    return YELLOW, f"{BOLD}NOT RECOGNIZED by the edge{PLAIN}{YELLOW}: {closest}; {times}; asking the cloud"


def request(event: Event) -> tuple[str, str]:
    status = event["status"]
    color = GREY if status is None or status < 400 else RED
    # Without a route the address does not exist.
    call = f"{event['method']} {event['route'] or 'unknown address'}"
    delay = f", {seconds(event, 'simulated_delay_ms')} of simulated delay" if "simulated_delay_ms" in event else ""
    return color, f"{call} -> {status or 'no answer'} in {seconds(event, 'duration_ms')}{delay}"


def describe(event: Event) -> tuple[str, str]:
    """Colour and text of one line of the logs."""
    match event["event"]:
        case "recognition":
            return photo(event)
        case "request":
            return request(event)
        case "cloud_answer":
            return YELLOW, f"answer of the cloud: {event['result']}, in {seconds(event, 'duration_ms')}"
        case "client_disconnected":
            return YELLOW, "the phone has closed the connection, the photo does not go to the cloud"
        case "token_refused":
            return RED, f"user token refused: {event['reason']}"
        case "catalog_applied":
            changes = f"{event['added']} new, {event['removed']} removed"
            return PLAIN, f"new catalogue: {event['artworks']} artworks ({changes})"
        case "models_loaded":
            return PLAIN, f"models ready on {event['device']}: {event['edge_model']}, {event['details']}"
        case name:
            hidden = ("time", "level", "event", "node_id", "request_id")
            rest = ", ".join(f"{key} {value}" for key, value in event.items() if key not in hidden)
            return RED if event["level"] == "ERROR" else PLAIN, f"{name.replace('_', ' ')} {rest}"


def show(line: str, everything: bool) -> None:
    try:
        event = json.loads(line)
        if event["event"] == "request" and event["route"] == "/v1/health" and event["status"] == 200 and not everything:
            return
        color, text = describe(event)
        hour = datetime.fromisoformat(event["time"]).astimezone().strftime("%H:%M:%S")
        line = f"{GREY}{hour}{PLAIN} {event['node_id']:<8} {color}{text}{PLAIN}"
    except (ValueError, KeyError, TypeError):
        pass  # Not one of our lines, or a version of the node with other fields: shown as it is.
    print(line, flush=True)


def follow(container: str, since: str, everything: bool) -> None:
    """Until the container stops."""
    command = ["docker", "logs", "--follow", "--since", since, container]
    output = {"stdout": subprocess.PIPE, "stderr": subprocess.STDOUT, "encoding": "utf-8", "errors": "replace"}
    logs = subprocess.Popen(command, **output)
    for line in logs.stdout:
        show(line.rstrip(), everything)


def main() -> None:
    parser = argparse.ArgumentParser(description="What the nodes on this computer are doing.")
    parser.add_argument("--since", default="0s", help="for example 10m")
    parser.add_argument("--all", action="store_true", help="also the checks of /v1/health")
    options = parser.parse_args()

    sys.stdout.reconfigure(encoding="utf-8")
    os.system("")  # Colours in the old terminals of Windows.
    print("Waiting for the calls to the nodes on this computer. Ctrl+C to stop.")
    following: dict[str, threading.Thread] = {}
    since = options.since
    while True:
        started = datetime.now(UTC).isoformat()
        for container in subprocess.run(CONTAINERS, capture_output=True, text=True).stdout.split():
            if container not in following or not following[container].is_alive():
                thread = threading.Thread(target=follow, args=(container, since, options.all), daemon=True)
                following[container] = thread
                thread.start()
        since = started  # The nodes that start later are shown from their first line.
        time.sleep(1)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
