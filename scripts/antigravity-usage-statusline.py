#!/usr/bin/env python3
"""Antigravity CLI status line bridge for System Monitor Gauges."""

import json
import os
import sys
import tempfile
from datetime import datetime, timedelta, timezone
from pathlib import Path
from time import time


def normalize_quota(payload):
    quota = payload.get("quota") if isinstance(payload, dict) else None
    if not isinstance(quota, dict):
        return {}

    result = {}
    for bucket_id, value in quota.items():
        if not isinstance(value, dict) or value.get("disabled") is True:
            continue

        bucket = {}
        fraction = value.get("remaining_fraction")
        if isinstance(fraction, (int, float)) and not isinstance(fraction, bool):
            bucket["remaining_fraction"] = min(1.0, max(0.0, float(fraction)))

        amount = value.get("remaining_amount")
        if isinstance(amount, (int, float)) and not isinstance(amount, bool):
            bucket["remaining_amount"] = max(0.0, float(amount))

        reset_time = value.get("reset_time")
        if isinstance(reset_time, (str, int, float)) and not isinstance(reset_time, bool):
            bucket["reset_time"] = reset_time
        else:
            reset_in_seconds = value.get("reset_in_seconds")
            if isinstance(reset_in_seconds, (int, float)) and not isinstance(reset_in_seconds, bool):
                bucket["reset_time"] = (
                    datetime.now(timezone.utc) + timedelta(seconds=max(0, reset_in_seconds))
                ).isoformat()

        if "remaining_fraction" in bucket or "remaining_amount" in bucket:
            result[str(bucket_id)] = bucket
    return result


def status_text(quota):
    parts = []
    for bucket_id, value in sorted(quota.items()):
        if "remaining_fraction" in value:
            remaining = f"{round(value['remaining_fraction'] * 100)}%"
        else:
            remaining = f"{value['remaining_amount']:g}"
        parts.append(f"{bucket_id} {remaining}")
    return "Antigravity " + " | ".join(parts) if parts else ""


def save_usage(payload, home=None):
    quota = normalize_quota(payload)
    if not quota:
        return ""

    target = Path(home or Path.home()) / ".cache" / "system-monitor" / "antigravity-usage.json"
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, temporary = tempfile.mkstemp(dir=target.parent, prefix="antigravity-usage-")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as stream:
            json.dump({"quota": quota, "updated_at": int(time())}, stream)
        os.replace(temporary, target)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)
    return status_text(quota)


def main():
    try:
        print(save_usage(json.load(sys.stdin)))
    except (json.JSONDecodeError, OSError, TypeError, ValueError):
        return


if __name__ == "__main__":
    main()
