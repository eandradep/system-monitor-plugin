#!/usr/bin/env python3
"""Claude Code status line bridge for System Monitor Gauges."""

import json
import os
import sys
import tempfile
from pathlib import Path


def main():
    try:
        payload = json.load(sys.stdin)
        limits = payload.get("rate_limits") or {}
        usage = {
            name: limits[name]
            for name in ("five_hour", "seven_day")
            if isinstance(limits.get(name), dict)
            and isinstance(limits[name].get("used_percentage"), (int, float))
        }
        if usage:
            target = Path.home() / ".cache" / "system-monitor" / "claude-usage.json"
            target.parent.mkdir(parents=True, exist_ok=True)
            fd, temporary = tempfile.mkstemp(dir=target.parent, prefix="claude-usage-")
            try:
                with os.fdopen(fd, "w", encoding="utf-8") as stream:
                    json.dump({"rate_limits": usage}, stream)
                os.replace(temporary, target)
            finally:
                if os.path.exists(temporary):
                    os.unlink(temporary)
        parts = []
        for key, label in (("five_hour", "5h"), ("seven_day", "7d")):
            if key in usage:
                parts.append(f"{label} {round(usage[key]['used_percentage'])}%")
        if parts:
            print("Claude " + " | ".join(parts))
    except (json.JSONDecodeError, OSError, TypeError, ValueError):
        return


if __name__ == "__main__":
    main()
