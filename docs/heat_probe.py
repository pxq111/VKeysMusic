# -*- coding: utf-8 -*-
"""Standalone probe for the Bilibili heat-search algorithm used by BilibiliHeatSearch.java.

It is deliberately a mirror of the Java code (same keywords, filters and score), so the printed
choice is what the app will pick. Run: python heat_probe.py "歌名" "歌手"
"""
import hashlib
import json
import re
import sys
import time
import urllib.parse
import urllib.request

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/120.0 Safari/537.36")
HOME = "https://www.bilibili.com/"
API = "https://api.bilibili.com"
MIXIN = [46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
         27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
         37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
         22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52]
JUNK = ["教程", "教学", "吉他谱", "钢琴谱", "曲谱", "指弹谱", "简谱", "扒谱",
        "谱例", "如何弹", "怎么弹", "翻弹教学", "演奏教学", "乐理"]


def get(url, cookie=""):
    req = urllib.request.Request(url, headers={
        "User-Agent": UA, "Referer": HOME,
        **({"Cookie": cookie} if cookie else {})})
    with urllib.request.urlopen(req, timeout=8) as r:
        return json.loads(r.read().decode("utf-8"))


def wbi_keys():
    data = get(API + "/x/web-interface/nav")
    img = data["data"]["wbi_img"]
    img_key = img["img_url"].rsplit("/", 1)[-1].split(".")[0]
    sub_key = img["sub_url"].rsplit("/", 1)[-1].split(".")[0]
    raw = img_key + sub_key
    return "".join(raw[i] for i in MIXIN if i < len(raw))[:32]


def sign(params, mixin):
    params = dict(params)
    params["wts"] = str(int(time.time()))
    clean = {k: re.sub(r"[!'()*]", "", str(v)) for k, v in params.items()}
    query = urllib.parse.urlencode(sorted(clean.items()))
    params["w_rid"] = hashlib.md5((query + mixin).encode()).hexdigest()
    return query + "&w_rid=" + params["w_rid"]


def norm(text):
    return re.sub(r"[\s\-_·・,，.。!！?？'\"“”‘’()（）\[\]【】]", "", text or "").lower()


def duration_ms(value):
    parts = [p for p in str(value).split(":") if p != ""]
    try:
        nums = [int(p) for p in parts]
    except ValueError:
        return 0
    if len(nums) == 3:
        return (nums[0] * 3600 + nums[1] * 60 + nums[2]) * 1000
    if len(nums) == 2:
        return (nums[0] * 60 + nums[1]) * 1000
    return 0


def keywords(title, artist):
    out = []
    if artist:
        out.append(f"{title} {artist}")
    bare = re.sub(r"\s*[（(][^）)]*[）)]\s*", " ", title).strip()
    if bare and bare != title:
        if artist:
            out.append(f"{bare} {artist}")
        out.append(bare)
    out.append(title)
    seen, uniq = set(), []
    for k in out:
        if k and k not in seen:
            seen.add(k)
            uniq.append(k)
    return uniq


def search_page(kw, page, mixin):
    """WBI first; when it answers 200-with-no-items (which happens under rate limiting),
    fall back to the unsigned route the app also uses."""
    try:
        q = sign({"search_type": "video", "keyword": kw, "page": str(page)}, mixin)
        data = get(API + "/x/web-interface/wbi/search/type?" + q)
        one = ((data.get("data") or {}).get("result")) or []
        if one:
            return one
    except Exception as e:
        print(f"  [{kw}] wbi p{page} err: {e}")
    plain = (API + "/x/web-interface/search/type?search_type=video&page=" + str(page)
             + "&keyword=" + urllib.parse.quote(kw))
    data = get(plain)
    return ((data.get("data") or {}).get("result")) or []


def find(title, artist, mixin):
    best = None
    for kw in keywords(title, artist):
        results = []
        for page in (1, 2):
            one = search_page(kw, page, mixin)
            results.extend(one)
            if len(one) < 20:
                break
        kept = 0
        for item in results:
            if item.get("type") != "video":
                continue
            ms = duration_ms(item.get("duration", ""))
            if ms < 60_000 or ms > 900_000:
                continue
            t = re.sub(r"<[^>]+>", "", item.get("title", ""))
            if any(w in t for w in JUNK):
                continue
            nt, nh = norm(t), norm(title)
            if nh not in nt and norm(artist) not in nt:
                continue
            kept += 1
            play = int(item.get("play") or 0)
            danmaku = int(item.get("video_review") or 0)
            like = int(item.get("like") or 0)
            fav = int(item.get("favorites") or 0)
            score = play + danmaku * 5 + like * 10
            cand = dict(bvid=item.get("bvid"), title=t, play=play, danmaku=danmaku,
                        like=like, fav=fav, ms=ms, score=score)
            if best is None or score > best["score"]:
                best = cand
        print(f"  [{kw}] 原始 {len(results)} 条，过滤后 {kept} 条")
    return best


def main():
    title, artist = sys.argv[1], (sys.argv[2] if len(sys.argv) > 2 else "")
    mixin = wbi_keys()
    print(f"WBI mixin={mixin[:8]}… 搜索「{title} {artist}」")
    hit = find(title, artist, mixin)
    if not hit:
        print(f"✗ 用 B 站兜底搜《{title}》没有可用结果")
        return 1
    if hit["play"] < 3_000:
        print(f"✗ 播放量仅 {hit['play']}，判定无有效资源：{hit['bvid']}")
        return 1
    print(f"✓ 用 B 站兜底搜《{title}》，选中播放量最高的视频 {hit['bvid']}"
          f"（播放 {hit['play']}，弹幕 {hit['danmaku']}，点赞 {hit['like']}，"
          f"收藏 {hit['fav']}，时长 {hit['ms'] // 1000}s，score={hit['score']}）")
    print(f"  标题：{hit['title']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
