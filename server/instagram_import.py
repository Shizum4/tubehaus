"""Import post references from Instagram's JSON account export."""

import json
import os
import urllib.parse
import urllib.request
import re

_POST = re.compile(r"https://(?:www\.)?instagram\.com/(p|reels?)/([A-Za-z0-9_-]{5,40})/?(?:\?[^\s]*)?\Z")
_GROUPS = {"likes_media_likes": "Likes", "saved_saved_media": "Saved", "saved_media": "Saved",
           "saved_collections": "Collections"}


def read_export(name, text):
    export = json.loads(text)
    groups = dict(_GROUPS)
    if isinstance(export, list) and re.fullmatch(r"liked_posts(?:_\d+)?\.json", name):
        export = {"likes_media_likes": export}
    if not isinstance(export, dict) or not (groups.keys() & export.keys()):
        raise ValueError("Choose liked posts, saved posts, or collections JSON from your Instagram export")

    found = {}
    for key in groups.keys() & export.keys():
        # Instagram exports timestamps and titles in either string_list_data or string_map_data.
        nodes = [(export[key], "", groups[key])]
        while nodes:
            node, title, group = nodes.pop()
            if isinstance(node, list):
                nodes.extend((child, title, group) for child in reversed(node))
            elif isinstance(node, dict):
                label = node.get("title")
                label = label.strip()[:200] if isinstance(label, str) else ""
                if key == "saved_collections" and label and "href" not in node and not title:
                    group = label
                link = node.get("href")
                match = _POST.fullmatch(link) if isinstance(link, str) else None
                if match:
                    kind, code = match.groups()
                    kind = "p" if kind == "p" else "reel"
                    item = found.setdefault(code, {"id": code, "title": title or code,
                                                   "url": f"https://www.instagram.com/{kind}/{code}/", "groups": []})
                    if group not in item["groups"]:
                        item["groups"].append(group)
                nodes.extend((child, label or title, group) for child in node.values() if isinstance(child, (dict, list)))
    return found


def reel_id(link):
    match = _POST.fullmatch(link.strip()) if isinstance(link, str) else None
    return match[2] if match and match[1] in ("reel", "reels") else None


def discover(query):
    """Find public videos by topic through Meta's hashtag search."""
    account = os.environ.get("HIKARI_INSTAGRAM_ACCOUNT_ID", "")
    token = os.environ.get("HIKARI_INSTAGRAM_ACCESS_TOKEN", "")
    result = {"configured": bool(account.isdecimal() and token), "items": []}
    if not result["configured"]:
        return result
    tag = query.strip().removeprefix("#").lower() or "nature"
    if not re.fullmatch(r"\w{1,60}", tag):
        return {**result, "error": "Enter one Instagram hashtag."}

    def graph(path, **params):
        request = urllib.request.Request(
            "https://graph.facebook.com/v24.0/" + path + "?" + urllib.parse.urlencode(params),
            headers={"Authorization": "Bearer " + token},
        )
        with urllib.request.urlopen(request, timeout=8) as response:
            return json.load(response).get("data", [])

    try:
        tags = graph("ig_hashtag_search", user_id=account, q=tag)
        if not tags:
            return result
        hashtag = str(tags[0].get("id", ""))
        if not hashtag.isdecimal():
            return result
        media = graph(hashtag + "/top_media", user_id=account,
                      fields="caption,media_type,media_url,permalink", limit=30)
        for item in media:
            match = _POST.fullmatch(item.get("permalink") or "")
            if item.get("media_type") != "VIDEO" or not match:
                continue
            url = item.get("media_url") or ""
            source = urllib.parse.urlsplit(url)
            if (source.scheme != "https" or not source.hostname or source.username is not None
                    or source.password is not None or source.port not in (None, 443)
                    or not source.hostname.endswith((".cdninstagram.com", ".fbcdn.net"))):
                continue
            kind, code = match.groups()
            kind = "p" if kind == "p" else "reel"
            result["items"].append({"id": code, "title": (item.get("caption") or "#" + tag)[:250],
                                    "url": f"https://www.instagram.com/{kind}/{code}/", "media": url})
    except (OSError, ValueError, KeyError):
        result["error"] = "Unable to load Instagram discovery. Check the PC’s Meta configuration."
    return result
