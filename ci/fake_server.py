# 가상 폰 자동 시험용 가짜 Apps Script 서버
# - 진짜처럼 POST /exec 를 받으면 302 로 다른 주소(/echo)로 넘기고, 거기서 결과를 줌
# - 받은 요청은 ci-result/server.log 에 기록
import json, sys, uuid
from http.server import BaseHTTPRequestHandler, HTTPServer

TOKEN = "testtoken12"
LOG = open(sys.argv[1] if len(sys.argv) > 1 else "server.log", "a", encoding="utf-8")
echo = {}

NOTES = [
    {"id": "n3", "name": "Memo_20261210_083000.md", "url": "https://drive.google.com/file/d/n3/view", "kind": "메모",
     "when": "2026-12-10 08:30", "title": "금오공대 방문 약속", "summary": "내일 오후 2시 금오공대 산학관 503호 방문과 보고서 제출을 메모함.",
     "topics": ["회사업무", "방문"], "people": ["김 교수"], "places": ["금오공대 산학관"], "needAi": False,
     "items": [
         {"id": "n3-1", "kind": "event", "title": "금오공대 산학관 503호 방문", "date": "2026-12-11", "time": "14:00", "minutes": 60, "location": "금오공대 산학관 503호", "status": "pending"},
         {"id": "n3-2", "kind": "task", "title": "보고서 제출", "date": "2026-12-12", "time": "", "minutes": 60, "location": "", "status": "pending"},
     ]},
    {"id": "n2", "name": "Meeting_20261210_000203.md", "url": "https://drive.google.com/file/d/n2/view", "kind": "회의",
     "when": "2026-12-10 00:02", "title": "이번 주 나들이 의논", "summary": "화자 1이 음성을 점검한 후, 이번 주에 어디로 가야 할지 질문했습니다.",
     "topics": ["가족", "나들이"], "people": [], "places": [], "needAi": False, "items": []},
    {"id": "n1", "name": "Memo_20261209_235752.md", "url": "https://drive.google.com/file/d/n1/view", "kind": "메모",
     "when": "2026-12-09 23:57", "title": "내일 아침 기상", "summary": "내일 아침 6시 30분에 기상하는 일정에 대한 음성 메모입니다.",
     "topics": ["생활"], "people": [], "places": [], "needAi": False,
     "items": [{"id": "n1-1", "kind": "task", "title": "6시 30분 기상", "date": "2026-12-10", "time": "06:30", "minutes": 60, "location": "", "status": "event"}]},
]
TEXT = "# 음성 메모 2026. 12. 10. 오전 8:30:00\n\n## 요약\n내일 오후 2시 금오공대 산학관 503호 방문과 보고서 제출을 메모함.\n\n## 할 일\n- [ ] 보고서 제출\n\n---\n\n## 원문 받아쓰기\n\n내일 오후 두 시에 금오공대 산학관 오백삼 호 방문. 보고서는 금요일까지 제출."


def status():
    pending = sum(1 for n in NOTES for i in n["items"] if i["status"] == "pending")
    return {"ok": True, "notes": len(NOTES), "pending": pending, "needAi": 0, "hasKey": True, "model": "gemini-3.5-flash",
            "lastRun": 1797000000000, "lastError": "", "indexUrl": "https://docs.google.com/document/d/x/edit", "folderUrl": ""}


def handle(req):
    if req.get("token") != TOKEN:
        return {"error": "비밀번호가 맞지 않습니다"}
    a = req.get("action")
    if a == "status":
        return status()
    if a == "list":
        s = status(); s["list"] = NOTES; return s
    if a == "note":
        return {"ok": True, "text": TEXT}
    if a == "run":
        s = status(); s["analyzed"] = 0; s["remaining"] = 0; return s
    if a == "decide":
        for n in NOTES:
            for i in n["items"]:
                if i["id"] == req.get("itemId"):
                    if i["status"] != "pending":
                        return {"ok": True, "already": True, "item": i}
                    if req["choice"] == "event" and not req.get("date"):
                        return {"error": "일정은 날짜가 있어야 합니다"}
                    i.update({k: req[k] for k in ("title", "date", "time", "location") if k in req})
                    i["status"] = {"event": "event", "task": "task", "ignore": "ignored"}[req["choice"]]
                    return {"ok": True, "item": i}
        return {"error": "항목을 찾을 수 없습니다"}
    return {"error": "알 수 없는 요청"}


class H(BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode("utf-8")
        req = json.loads(body or "{}")
        LOG.write("REQ " + json.dumps(req, ensure_ascii=False) + "\n"); LOG.flush()
        key = uuid.uuid4().hex
        echo[key] = json.dumps(handle(req), ensure_ascii=False)
        self.send_response(302)
        self.send_header("Location", "/echo?k=" + key)
        self.end_headers()

    def do_GET(self):
        k = self.path.split("k=")[-1]
        out = echo.pop(k, '{"error":"no echo"}').encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(out)))
        self.end_headers()
        self.wfile.write(out)

    def log_message(self, *a):
        pass


HTTPServer(("0.0.0.0", 8765), H).serve_forever()
