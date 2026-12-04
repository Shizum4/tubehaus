"""Optional Twitch browsing through Helix, with app credentials kept on the server."""

import json
import subprocess
import urllib.error
import os
import re
import threading
import time
import urllib.parse
import urllib.request

HELIX = "https://api.twitch.tv/helix"
OAUTH = "https://id.twitch.tv/oauth2/token"
_lock = threading.Lock()
_token = ""
_expires = 0


def login(value):
    value = str(value or "").strip().lower()
    return value if re.fullmatch(r"[a-z0-9_]{2,25}", value) else ""


def configured():
    return bool(os.environ.get("HIKARI_TWITCH_CLIENT_ID") and os.environ.get("HIKARI_TWITCH_CLIENT_SECRET"))


def _helix(path, **params):
    global _token, _expires
    client_id = os.environ["HIKARI_TWITCH_CLIENT_ID"]
    with _lock:
        if time.monotonic() >= _expires:
            data = urllib.parse.urlencode({
                "client_id": client_id, "client_secret": os.environ["HIKARI_TWITCH_CLIENT_SECRET"],
                "grant_type": "client_credentials",
            }).encode()
            with urllib.request.urlopen(OAUTH, data=data, timeout=8) as response:
                token = json.load(response)
            _token = token["access_token"]
            _expires = time.monotonic() + max(0, int(token["expires_in"]) - 60)
        access_token = _token
    query = urllib.parse.urlencode(params, doseq=True)
    req = urllib.request.Request(f"{HELIX}/{path}?{query}", headers={
        "Client-Id": client_id, "Authorization": f"Bearer {access_token}",
    })
    try:
        with urllib.request.urlopen(req, timeout=8) as response:
            return json.load(response)["data"]
    except urllib.error.HTTPError as error:
        if error.code == 401:
            with _lock:
                _expires = 0
        raise


def _safe_live(rows):
    eligible = [row for row in rows if row.get("is_mature") is False and login(row.get("user_login"))]
    if not eligible:
        return []
    info = _helix("channels", broadcaster_id=[row["user_id"] for row in eligible])
    allowed = {row["broadcaster_id"] for row in info if row.get("content_classification_labels") == []}
    return [row for row in eligible if row["user_id"] in allowed]


def browse(saved, query, game=""):
    result = {"configured": configured(), "saved": saved, "channels": [], "categories": []}
    if not result["configured"]:
        return result
    try:
        if query:
            matches = _helix("search/channels", query=query, first=50, live_only="true")
            names = [row["broadcaster_login"] for row in matches if login(row.get("broadcaster_login"))]
            rows = _helix("streams", user_login=names, first=50) if names else []
            categories = _helix("search/categories", query=query, first=12)
        elif game:
            rows = _helix("streams", game_id=game, first=60)
            categories = []
        else:
            saved_live = _helix("streams", user_login=saved, first=100) if saved else []
            rows = saved_live + _helix("streams", first=60)
            categories = _helix("games/top", first=12)
        streams = {row["user_login"]: row for row in rows}
        # Helix allows 100 broadcaster IDs per request.
        rows = list(streams.values())
        safe = _safe_live(rows[:100]) + _safe_live(rows[100:])
        result["channels"] = [
            {"login": row["user_login"], "name": row["user_name"], "title": row["title"],
             "live": True, "game": row["game_name"], "viewers": row["viewer_count"],
             "thumbnail": row["thumbnail_url"].replace("{width}", "320").replace("{height}", "180")}
            for row in safe
        ]
        result["categories"] = [{"id": row["id"], "name": row["name"]} for row in categories]
    except (OSError, ValueError, KeyError):
        result["error"] = "Unable to load the Twitch catalog."
    return result


_play_slots = threading.BoundedSemaphore(2)


def playback(channel, executable):
    channel = login(channel)
    if not channel:
        return 400, {"error": "Invalid Twitch channel"}
    if not configured():
        return 503, {"error": "Configure Twitch discovery on the Hikari PC first."}
    if not _play_slots.acquire(blocking=False):
        return 503, {"error": "Twitch playback is busy. Try again shortly."}
    try:
        rows = _safe_live(_helix("streams", user_login=channel, first=1))
        if not rows or rows[0]["user_login"] != channel:
            return 404, {"error": "This stream is offline or unavailable in Hikari."}
        result = subprocess.run(
            [executable, "--ignore-config", "--no-playlist", "--no-warnings", "--retries", "0",
             "--socket-timeout", "7", "--get-url", "-f", "b", "--", f"https://www.twitch.tv/{channel}"],
            capture_output=True, text=True, timeout=16, check=True,
        )
        url = result.stdout.strip()
        host = urllib.parse.urlsplit(url)
        if (not any(c.isspace() for c in url) and host.scheme == "https" and host.hostname
                and host.hostname.endswith(".ttvnw.net") and host.username is None
                and host.password is None and host.port in (None, 443)):
            return 200, {"url": url}
    except (OSError, ValueError, KeyError, subprocess.SubprocessError):
        pass
    finally:
        _play_slots.release()
    return 502, {"error": "Twitch did not provide a playable stream."}
