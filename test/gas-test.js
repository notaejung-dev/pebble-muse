// Apps Script 코드(Code.gs)를 가짜 구글 환경에서 돌려 보는 점검 스크립트
// 실행: node test/gas-test.js
const fs = require('fs');
const vm = require('vm');
const path = require('path');
const assert = require('assert');

// ---------- 가짜 구글 서비스 ----------
let idSeq = 0;
const newId = (p) => p + (++idSeq);
const files = {};    // id → 파일
const folders = {};  // id → 폴더
const docs = {};     // id → 문서 줄 목록
const props = {};
const calendar = [];
const tasks = [];
const geminiCalls = [];
const driveCalls = [];
let geminiMode = 'ok'; // ok | thinking400 | fail

function makeFile(name, content, parent, mime) {
  const f = {
    id: newId('file'), name, content, parent, mime: mime || 'text/markdown', trashed: false, updated: Date.now(),
  };
  files[f.id] = f;
  return wrapFile(f);
}
function wrapFile(f) {
  return {
    getId: () => f.id,
    getName: () => f.name,
    getUrl: () => 'https://drive.google.com/file/d/' + f.id + '/view',
    getLastUpdated: () => new Date(f.updated),
    getBlob: () => { if (f.blobDenied) throw new Error('액세스가 거부됨: DriveApp.'); return { getDataAsString: () => f.content }; },
    isTrashed: () => f.trashed,
    setTrashed: (v) => { f.trashed = v; },
    setContent: (c) => { f.content = c; f.updated = Date.now(); },
    moveTo: (folder) => { f.parent = folder.getId(); },
  };
}
function iter(arr) { let i = 0; return { hasNext: () => i < arr.length, next: () => arr[i++] }; }
function makeFolder(name, parent) {
  const d = { id: newId('folder'), name, parent, trashed: false };
  folders[d.id] = d;
  return wrapFolder(d);
}
function wrapFolder(d) {
  return {
    getId: () => d.id,
    getName: () => d.name,
    isTrashed: () => d.trashed,
    getFiles: () => iter(Object.values(files).filter(f => f.parent === d.id && !f.trashed).map(wrapFile)),
    getFilesByName: (n) => iter(Object.values(files).filter(f => f.parent === d.id && f.name === n).map(wrapFile)),
    getFoldersByName: (n) => iter(Object.values(folders).filter(x => x.parent === d.id && x.name === n).map(wrapFolder)),
    createFolder: (n) => makeFolder(n, d.id),
    createFile: (n, c, m) => makeFile(n, c, d.id, m),
  };
}

const DriveApp = {
  getFolderById: (id) => { if (!folders[id]) throw new Error('no folder'); return wrapFolder(folders[id]); },
  getFoldersByName: (n) => iter(Object.values(folders).filter(x => x.name === n).map(wrapFolder)),
  getFileById: (id) => { if (!files[id]) throw new Error('no file'); return wrapFile(files[id]); },
};

function makeDocObj(id) {
  const els = docs[id];  // [{text, type}] — type: para | list | hr
  const LAST_PARA = '문서 섹션의 마지막 단락을 삭제할 수 없습니다.';
  const wrap = (e) => ({
    setHeading: (h) => { e.text = (h === 'NORMAL' ? '' : '[' + h + '] ') + e.raw; return wrap(e); },
    setGlyphType: () => wrap(e),
    asText: () => ({ getText: () => e.raw }),
    removeFromParent: () => {
      if (els.indexOf(e) === els.length - 1) throw new Error(LAST_PARA);
      els.splice(els.indexOf(e), 1);
    },
  });
  const add = (raw, type, text) => { const e = { raw, type, text: text == null ? raw : text }; els.push(e); return wrap(e); };
  const body = {
    clear: () => { if (els.length && els[els.length - 1].type === 'list') throw new Error(LAST_PARA); els.length = 0; els.push({ raw: '', type: 'para', text: '' }); },
    appendParagraph: (t) => add(t, 'para'),
    appendListItem: (t) => add(t, 'list', '• ' + t),
    appendHorizontalRule: () => { add('', 'hr', '────'); },
    getChild: (i) => wrap(els[i]),
    getNumChildren: () => els.length,
  };
  return { getId: () => id, getBody: () => body, setName: (n) => { files[id].name = n; }, saveAndClose: () => {} };
}
// 문서 내용을 줄 목록으로 (빈 단락 제외)
const docLines = (id) => docs[id].map(e => e.text).filter(x => x !== '');
const DocumentApp = {
  ParagraphHeading: { HEADING1: 'H1', HEADING2: 'H2', HEADING3: 'H3', HEADING4: 'H4', NORMAL: 'NORMAL' },
  GlyphType: { BULLET: 'BULLET' },
  create: (name) => {
    const f = makeFile(name, '', 'root', 'application/vnd.google-apps.document');
    docs[f.getId()] = [{ raw: '', type: 'para', text: '' }];
    return makeDocObj(f.getId());
  },
  openById: (id) => { if (!docs[id]) throw new Error('no doc'); return makeDocObj(id); },
};

const CalendarApp = {
  getDefaultCalendar: () => ({
    createEvent: (title, start, end, opt) => { const e = { id: 'ev' + calendar.length, title, start, end, opt }; calendar.push(e); return { getId: () => e.id }; },
    createAllDayEvent: (title, date, opt) => { const e = { id: 'ev' + calendar.length, title, date, opt, allDay: true }; calendar.push(e); return { getId: () => e.id }; },
  }),
};
const Tasks = { Tasks: { insert: (t, list) => { tasks.push(Object.assign({ list }, t)); return { id: 'task' + tasks.length }; } } };

// 가짜 제미나이: 프롬프트 내용을 보고 정해진 답을 줌
const UrlFetchApp = {
  fetch: (url, opt) => {
    // 드라이브 API 직접 내려받기
    const dm = /drive\/v3\/files\/([^?]+)\?alt=media/.exec(url);
    if (dm) {
      driveCalls.push(url);
      assert.strictEqual(opt.headers.Authorization, 'Bearer FAKE-TOKEN');
      const f = files[decodeURIComponent(dm[1])];
      if (!f || f.driveDenied) return resp(403, '{"error":{"message":"The user does not have sufficient permissions"}}');
      return Object.assign(resp(200, f.content), { getBlob: () => ({ getDataAsString: () => f.content }) });
    }
    const body = JSON.parse(opt.payload);
    geminiCalls.push({ url, key: opt.headers['x-goog-api-key'], body });
    if (geminiMode === 'fail') return resp(429, '{"error":{"message":"quota"}}');
    if (geminiMode === 'thinking400' && body.generationConfig.thinkingConfig) return resp(400, '{"error":"thinking not supported"}');
    const p = body.contents[0].parts[0].text;
    let out;
    if (p.includes('연결됨')) out = { reply: '연결됨' };
    else if (p.includes('6시 반')) out = { title: '내일 아침 기상', topics: ['생활'], people: [], places: [], items: [{ kind: 'event', title: '기상', date: '2026-12-10', time: '06:30', minutes: 15, location: '' }] };
    else out = { title: '이번 주 나들이 의논', topics: ['가족', '나들이'], people: ['아내'], places: ['구미'], items: [] };
    return resp(200, JSON.stringify({ candidates: [{ content: { parts: [{ text: JSON.stringify(out) }] } }] }));
  },
};
function resp(code, text) { return { getResponseCode: () => code, getContentText: () => text }; }

function pad(n) { return String(n).padStart(2, '0'); }
const Utilities = {
  // KST 고정(+9)으로 해석
  parseDate: (s, tz, fmt) => {
    assert.strictEqual(tz, 'Asia/Seoul');
    const m = /^(\d{4})-(\d{2})-(\d{2})(?: (\d{2}):(\d{2}))?$/.exec(s);
    return new Date(Date.UTC(+m[1], +m[2] - 1, +m[3], +(m[4] || 0) - 9, +(m[5] || 0)));
  },
  formatDate: (d, tz) => { const k = new Date(d.getTime() + 9 * 3600e3); return `${k.getUTCFullYear()}-${pad(k.getUTCMonth() + 1)}-${pad(k.getUTCDate())} ${pad(k.getUTCHours())}:${pad(k.getUTCMinutes())}`; },
  getUuid: () => require('crypto').randomUUID(),
};
const PropertiesService = {
  getScriptProperties: () => ({
    getProperty: (k) => (k in props ? props[k] : null),
    setProperty: (k, v) => { props[k] = String(v); },
    deleteProperty: (k) => { delete props[k]; },
  }),
};
let locked = false;
const LockService = { getScriptLock: () => ({ tryLock: () => { if (locked) return false; locked = true; return true; }, releaseLock: () => { locked = false; } }) };
const ContentService = { MimeType: { JSON: 'json' }, createTextOutput: (t) => ({ text: t, setMimeType() { return this; } }) };
const triggers = [];
const ScriptApp = {
  getOAuthToken: () => 'FAKE-TOKEN',
  getProjectTriggers: () => triggers.slice(),
  deleteTrigger: (t) => triggers.splice(triggers.indexOf(t), 1),
  newTrigger: (fn) => ({ timeBased: () => ({ everyHours: (h) => ({ create: () => triggers.push({ getHandlerFunction: () => fn, h }) }) }) }),
};
const logs = [];
const Logger = { log: (s) => logs.push(s) };

// ---------- Code.gs 불러오기 ----------
const ctx = vm.createContext({ DriveApp, DocumentApp, CalendarApp, Tasks, UrlFetchApp, Utilities, PropertiesService, LockService, ContentService, ScriptApp, Logger, console });
vm.runInContext(fs.readFileSync(path.join(__dirname, '../apps-script/Code.gs'), 'utf8'), ctx);
const post = (req) => JSON.parse(ctx.doPost({ postData: { contents: JSON.stringify(req) } }).text);

// ---------- 시험 데이터: 실제 드라이브 메모 2개와 같은 내용 ----------
const root = makeFolder('Pebble_Voice_Notes', 'root');
const memo = makeFile('Memo_20261209_235752.md', '\\# 음성 메모 2026. 12. 9. 오후 11:57:52\n\n\\#\\# 요약\n내일 아침 6시 30분에 기상하는 일정에 대한 음성 메모입니다.\n\n\\#\\# 핵심 내용\n\\- 기상 예정 시간: 내일 아침 6시 30분\n\n\\#\\# 할 일\n\\- \\[ \\] 내일 아침 6시 30분에 기상하기\n\n\\---\n\n\\#\\# 원문 받아쓰기\n\n내일 아침 6시 반 기상.\n', root.getId());
const meeting = makeFile('Meeting_20261210_000203.md', '# 회의 기록 2026. 12. 10. 오전 12:02:03\n\n## 요약\n화자 1이 음성을 점검한 후, 이번 주에 어디로 가야 할지 질문했습니다.\n\n## 화자별 주요 발언\n- **화자 1**: 음성 상태를 확인한 뒤 이번 주에 어디로 가야 할지 물음.\n\n## 결정 사항\n없음\n\n## 할 일\n없음\n\n---\n\n## 원문 받아쓰기\n\n화자 1: 넷, 됐어. 하나, 둘, 셋. 우리 이번 주에 어디 가야겠지?\n', root.getId());
makeFile('다른파일.txt', '무시해야 함', root.getId(), 'text/plain');

let pass = 0;
function ok(name, fn) { fn(); pass++; console.log('통과:', name); }

// 1) setup: 키 없이 기본 정리
ctx.setup();
const token = props.TOKEN;
ok('setup → 비밀번호·1시간 예약 생성', () => {
  assert.ok(/^[a-z2-9]{10}$/.test(token));
  assert.strictEqual(triggers.length, 1);
  assert.strictEqual(triggers[0].h, 1);
  assert.ok(logs.some(l => l.includes(token)));
});
ok('비밀번호 틀리면 거절', () => assert.strictEqual(post({ token: 'x', action: 'status' }).error, '비밀번호가 맞지 않습니다'));
let L = post({ token, action: 'list' });
ok('키 없이 기본 정리: 2건, 다른 파일 무시, 할 일 섹션에서 후보 1개', () => {
  assert.strictEqual(L.notes, 2);
  assert.strictEqual(L.list.length, 2);
  assert.strictEqual(L.list[0].name, 'Meeting_20261210_000203.md');  // 최신순
  const m = L.list[1];
  assert.strictEqual(m.kind, '메모');
  assert.strictEqual(m.when, '2026-12-09 23:57');
  assert.strictEqual(m.items.length, 1);
  assert.strictEqual(m.items[0].title, '내일 아침 6시 30분에 기상하기');
  assert.strictEqual(L.list[0].items.length, 0);  // "없음"은 후보 아님
  assert.strictEqual(L.pending, 1);
  assert.strictEqual(L.hasKey, false);
});
ok('목차 문서가 폴더 맨 위, 월별 문서·데이터는 _정리 폴더에', () => {
  const idx = Object.values(files).find(f => f.name === '00_목차 - Pebble 음성기록');
  assert.strictEqual(idx.parent, root.getId());
  const work = Object.values(folders).find(f => f.name === '_정리');
  assert.strictEqual(work.parent, root.getId());
  assert.strictEqual(Object.values(files).find(f => f.name === '월별 음성기록 2026-12').parent, work.id);
  assert.strictEqual(Object.values(files).find(f => f.name === '정리데이터.json').parent, work.id);
  const lines = docLines(idx.id);
  assert.strictEqual(docs[idx.id][0].text, '[H1] Pebble 음성 기록 목차');    // 빈 첫 줄 지워짐
  assert.strictEqual(docs[idx.id][docs[idx.id].length - 1].type, 'para');  // 끝은 일반 단락
  assert.ok(lines.some(l => l.includes('2026-12-09 (수) 23:57 · 메모')));
  assert.ok(lines.some(l => l.includes('• 내일 아침 6시 30분에 기상하기 — 2026-12-09 23:57 메모')));
  const mon = docLines(Object.values(files).find(f => f.name === '월별 음성기록 2026-12').id);
  assert.ok(mon.includes('• ☐ 내일 아침 6시 30분에 기상하기'), '체크박스·이스케이프 정리');
  assert.ok(mon.includes('[H3] 원문 받아쓰기'));
  assert.ok(mon.some(l => l.includes('화자 1: 음성 상태를')), '굵은 글씨 ** 제거');
});

// 2) 키 넣기 → 생각 단계 거부(400) 시 다시 보내기 → 재분석
geminiMode = 'thinking400';
const k = post({ token, action: 'setKey', key: ' TESTKEY ' });
ok('키 저장 + 연결 시험 (생각 설정 거부 시 설정 없이 재시도)', () => {
  assert.strictEqual(k.ok, true);
  assert.strictEqual(props.GEMINI_API_KEY, 'TESTKEY');
  const last2 = geminiCalls.slice(-2);
  assert.ok(last2[0].body.generationConfig.thinkingConfig && !last2[1].body.generationConfig.thinkingConfig);
  assert.ok(last2[1].url.includes('gemini-3.5-flash'));
  assert.strictEqual(last2[1].key, 'TESTKEY');
});
geminiMode = 'ok';
const r = post({ token, action: 'run' });
L = post({ token, action: 'list' });
ok('키가 생기면 기본 정리했던 메모를 제미나이로 다시 분석', () => {
  assert.strictEqual(r.analyzed, 2);
  const m = L.list[1];
  assert.strictEqual(m.title, '내일 아침 기상');
  assert.deepStrictEqual(m.topics, ['생활']);
  assert.strictEqual(m.items.length, 1);
  assert.strictEqual(m.items[0].kind, 'event');
  assert.strictEqual(m.items[0].time, '06:30');
  assert.strictEqual(L.list[0].people[0], '아내');
  assert.strictEqual(L.needAi, 0);
  const p = geminiCalls[geminiCalls.length - 1].body.contents[0].parts[0].text;
  assert.ok(p.includes('2026-12-10 00:02(한국 시간, 목요일)'));
});
ok('다시 정리해도 새 메모 없으면 제미나이 안 부름', () => {
  const n = geminiCalls.length;
  const r2 = post({ token, action: 'run' });
  assert.strictEqual(r2.analyzed, 0);
  assert.strictEqual(geminiCalls.length, n);
});

// 3) 일정 등록 (시간 수정) → 캘린더 KST 시각 확인
const item = L.list[1].items[0];
const d1 = post({ token, action: 'decide', noteId: L.list[1].id, itemId: item.id, choice: 'event', title: '기상 알람', date: '2026-12-10', time: '06:40', minutes: 15 });
ok('일정 등록: 한국 시간 06:40 → UTC 21:40(전날), 15분', () => {
  assert.strictEqual(d1.ok, true);
  assert.strictEqual(d1.item.status, 'event');
  const ev = calendar[0];
  assert.strictEqual(ev.title, '기상 알람');
  assert.strictEqual(ev.start.toISOString(), '2026-12-09T21:40:00.000Z');
  assert.strictEqual(ev.end.getTime() - ev.start.getTime(), 15 * 60000);
  assert.ok(ev.opt.description.includes('Memo') || ev.opt.description.includes('drive.google.com'));
});
ok('같은 항목 다시 등록하면 중복 안 됨', () => {
  const again = post({ token, action: 'decide', noteId: L.list[1].id, itemId: item.id, choice: 'event' });
  assert.strictEqual(again.already, true);
  assert.strictEqual(calendar.length, 1);
});
ok('목차에 "등록함"으로 반영, 확인 대기 없음', () => {
  const lines = docLines(Object.values(files).find(f => f.name === '00_목차 - Pebble 음성기록').id);
  const i = lines.indexOf('[H3] 구글 캘린더 일정으로 등록함');
  assert.ok(lines[i + 1].includes('2026-12-10 06:40 · 기상 알람'));
  assert.strictEqual(lines[lines.indexOf('[H3] 확인 대기 (아직 캘린더에 안 넣음)') + 1], '없음');
  assert.strictEqual(post({ token, action: 'status' }).pending, 0);
});

// 4) 새 메모 추가 → 할 일 등록 / 종일 일정 / 무시 / 날짜 없는 일정 거절
geminiMode = 'fail';
makeFile('Memo_20261210_083000.md', '# 음성 메모\n\n## 요약\n보고서 제출과 우유 사기.\n\n## 할 일\n- [ ] 보고서 제출\n- [ ] 우유 사기\n- [ ] 공구 반납\n', root.getId());
const r3 = post({ token, action: 'run' });
L = post({ token, action: 'list' });
const n3 = L.list[0];
ok('제미나이 실패해도 기본 정리 + 나중에 재시도 표시', () => {
  assert.strictEqual(r3.analyzed, 1);
  assert.strictEqual(n3.needAi, true);
  assert.strictEqual(n3.items.length, 3);
});
ok('날짜 없는 일정은 거절', () => {
  assert.strictEqual(post({ token, action: 'decide', noteId: n3.id, itemId: n3.items[0].id, choice: 'event' }).error, '일정은 날짜가 있어야 합니다');
});
ok('할 일 등록 (날짜·시간 → due, 메모에 시간)', () => {
  const d = post({ token, action: 'decide', noteId: n3.id, itemId: n3.items[0].id, choice: 'task', date: '2026-12-11', time: '17:00' });
  assert.strictEqual(d.item.status, 'task');
  assert.strictEqual(tasks[0].list, '@default');
  assert.strictEqual(tasks[0].due, '2026-12-11T00:00:00.000Z');
  assert.ok(tasks[0].notes.startsWith('시간: 17:00'));
});
ok('종일 일정 등록', () => {
  const d = post({ token, action: 'decide', noteId: n3.id, itemId: n3.items[1].id, choice: 'event', date: '2026-12-12', time: '' });
  assert.strictEqual(d.item.status, 'event');
  assert.strictEqual(calendar[1].allDay, true);
  assert.strictEqual(calendar[1].date.toISOString(), '2026-12-11T15:00:00.000Z');
});
ok('무시', () => assert.strictEqual(post({ token, action: 'decide', noteId: n3.id, itemId: n3.items[2].id, choice: 'ignore' }).item.status, 'ignored'));
ok('잘못된 시간 형식 거절', () => {
  makeFile('Memo_20261210_090000.md', '## 할 일\n- 전화하기\n', root.getId());
  post({ token, action: 'run' });
  const l = post({ token, action: 'list' }).list[0];
  assert.ok(post({ token, action: 'decide', noteId: l.id, itemId: l.items[0].id, choice: 'event', date: '2026-12-12', time: '9시' }).error.includes('시간 형식'));
});
geminiMode = 'ok';
ok('제미나이가 되살아나면 재분석, 이미 결정한 항목은 유지', () => {
  post({ token, action: 'run' });
  const l = post({ token, action: 'list' }).list.find(x => x.id === n3.id);
  assert.strictEqual(l.needAi, false);
  assert.deepStrictEqual(l.items.map(x => x.status), ['task', 'event', 'ignored']);
});

// 5) 원문 보기, 메모를 휴지통으로 → 정리에서 빠짐
ok('원문 보기', () => assert.ok(post({ token, action: 'note', id: L.list[L.list.length - 1].id }).text.includes('## 원문 받아쓰기')));
ok('휴지통으로 간 메모는 목록·문서에서 빠짐', () => {
  files[meeting.getId()].trashed = true;
  post({ token, action: 'run' });
  const l = post({ token, action: 'list' });
  assert.ok(!l.list.some(x => x.id === meeting.getId()));
  const mon = docLines(Object.values(files).find(f => f.name === '월별 음성기록 2026-12').id);
  assert.ok(!mon.some(x => x.includes('Meeting_20261210_000203.md')));
});
ok('setup 을 다시 실행해도 예약은 하나', () => { ctx.setup(); assert.strictEqual(triggers.length, 1); assert.strictEqual(props.TOKEN, token); });
ok('DriveApp 이 거부해도 드라이브 API로 읽어서 정리', () => {
  const f = makeFile('Memo_20261210_100000.md', '## 요약\n거부 시험 메모.\n\n## 할 일\n- [ ] 거부 시험\n', root.getId());
  files[f.getId()].blobDenied = true;
  const r = post({ token, action: 'run' });
  assert.strictEqual(r.analyzed, 1);
  assert.deepStrictEqual(r.failed, []);
  assert.ok(driveCalls.some(u => u.includes(f.getId())));
  assert.ok(post({ token, action: 'note', id: f.getId() }).text.includes('거부 시험 메모'));
});
ok('둘 다 거부되면 그 메모만 건너뛰고 나머지는 정리, 이유를 기록', () => {
  const bad = makeFile('Memo_20261210_110000.md', '## 요약\n못 읽음\n', root.getId());
  files[bad.getId()].blobDenied = true; files[bad.getId()].driveDenied = true;
  makeFile('Memo_20261210_120000.md', '## 요약\n정상 메모\n', root.getId());
  const r = post({ token, action: 'run' });
  assert.strictEqual(r.failed.length, 1);
  assert.ok(r.failed[0].startsWith('Memo_20261210_110000.md'));
  assert.ok(props.LAST_ERROR.includes('403'));
  const l = post({ token, action: 'list' }).list;
  assert.ok(l.some(x => x.name === 'Memo_20261210_120000.md'));
  assert.ok(!l.some(x => x.name === 'Memo_20261210_110000.md'));
  files[bad.getId()].blobDenied = false;  // 나중에 풀리면 다시 정리됨
  assert.strictEqual(post({ token, action: 'run' }).analyzed, 1);
  assert.ok(!('LAST_ERROR' in props));
});
ok('글머리표로 끝나던 예전 문서도 다시 쓸 수 있음 (clear 오류 재현)', () => {
  const id = Object.values(files).find(f => f.name === '00_목차 - Pebble 음성기록').id;
  docs[id].push({ raw: 'x', type: 'list', text: '• x' });  // 예전 버전이 만든 문서처럼 글머리표로 끝남
  assert.throws(() => makeDocObj(id).getBody().clear(), /마지막 단락/);
  post({ token, action: 'run' });
  makeFile('Memo_20261210_130000.md', '## 요약\n새 메모\n', root.getId());
  const r = post({ token, action: 'run' });
  assert.strictEqual(r.analyzed, 1);
  assert.ok(!props.LAST_ERROR);
  assert.ok(docLines(id).some(l => l.includes('2026-12-10 (목) 13:00')));
  assert.ok(!docLines(id).includes('• x'));
});
ok('알 수 없는 요청', () => assert.ok(post({ token, action: 'xyz' }).error));

console.log(`\n모두 통과: ${pass}개`);
console.log('\n--- 목차 문서 미리보기 ---\n' + docLines(Object.values(files).find(f => f.name === '00_목차 - Pebble 음성기록').id).join('\n'));
