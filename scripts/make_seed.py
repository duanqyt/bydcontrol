# -*- coding: utf-8 -*-
"""从真机拉下来的 guard.xml 里提取云端会话，生成模拟器 seed_session.json。"""
import html
import json
import os
import re

xml_path = os.path.join(os.environ["TEMP"], "guard_full.xml")
out_path = os.path.join(os.environ["TEMP"], "seed_session.json")

xml = open(xml_path, encoding="utf-8", errors="replace").read()
session = re.search(r'<string name="ble_watch_session">(.*?)</string>', xml, re.S)
vin = re.search(r'<string name="ble_watch_vin">(.*?)</string>', xml)

if not (session and vin):
    print("MISS", bool(session), bool(vin))
    raise SystemExit(1)

seed = {
    "ble_watch_session": html.unescape(session.group(1)),
    "ble_watch_vin": html.unescape(vin.group(1)),
}
json.dump(seed, open(out_path, "w", encoding="utf-8"), ensure_ascii=False)
print("seeded", out_path, "session len =", len(seed["ble_watch_session"]), "vin =", seed["ble_watch_vin"])
