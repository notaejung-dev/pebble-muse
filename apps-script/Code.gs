/**
 * Pebble 음성 기록 정리 (구글 Apps Script)
 *
 * 하는 일
 *  - 구글 드라이브 "Pebble_Voice_Notes" 폴더의 Memo_*.md / Meeting_*.md 를 읽음 (원본은 건드리지 않음)
 *  - 제미나이로 제목·주제·사람·장소·일정/할 일 후보를 뽑음
 *  - 폴더 맨 위에 "00_목차" 문서, "_정리" 폴더에 월별 모음 문서를 만들어 갱신 (AI 앱이 읽기 좋게)
 *  - 폰 앱이 부르는 웹 주소(doPost): 목록·내용 보기, 지금 정리, 일정/할 일 등록 확인
 *
 * 처음 한 번: 위쪽 함수 목록에서 setup 을 골라 실행 → 권한 허용 → 실행 기록에 나온 비밀번호를 폰 앱에 입력
 */

// ===== 기본 설정 =====
const FOLDER_NAME = 'Pebble_Voice_Notes';          // 워치앱이 메모를 쌓는 폴더
const WORK_FOLDER_NAME = '_정리';                   // 월별 문서·정리 데이터를 두는 하위 폴더
const INDEX_DOC_NAME = '00_목차 - Pebble 음성기록';  // 폴더 맨 위에 두는 목차 문서
const DATA_FILE_NAME = '정리데이터.json';            // 정리 결과·등록 상태 저장 파일
const TZ = 'Asia/Seoul';
const MAX_PER_RUN = 15;                             // 한 번에 새로 분석할 메모 수 (실행 시간 6분 제한 때문)
const MAX_AI_TRIES = 3;                             // 제미나이 실패 시 다시 시도할 횟수
const DEFAULT_MODEL = 'gemini-3.5-flash';
const NOTE_RE = /^(Memo|Meeting)_(\d{8})_(\d{6})\.md$/i;
const WEEK = ['일', '월', '화', '수', '목', '금', '토'];

// ===== 처음 설정: 비밀번호 만들기 + 1시간마다 자동 정리 등록 + 첫 정리 =====
function setup() {
  const p = PropertiesService.getScriptProperties();
  if (!p.getProperty('TOKEN')) p.setProperty('TOKEN', makeToken_());
  // 자동 정리 예약을 하나만 남김
  ScriptApp.getProjectTriggers()
    .filter(t => t.getHandlerFunction() === 'organize')
    .forEach(t => ScriptApp.deleteTrigger(t));
  ScriptApp.newTrigger('organize').timeBased().everyHours(1).create();
  const r = organize();
  Logger.log('정리 결과: ' + JSON.stringify(r));
  Logger.log('★ 폰 앱에 넣을 비밀번호: ' + p.getProperty('TOKEN'));
  if (!p.getProperty('GEMINI_API_KEY')) {
    Logger.log('제미나이 키가 아직 없습니다. 폰 앱 설정에서 보내거나, 프로젝트 설정 > 스크립트 속성에 GEMINI_API_KEY 로 넣으세요.');
  }
}

// ===== 자동 정리 (1시간마다 + 앱의 "지금 정리") =====
function organize() {
  return withLock_(() => organize_());
}

// 새 메모 분석 → 데이터 저장 → 목차·월별 문서 갱신
function organize_() {
  const p = PropertiesService.getScriptProperties();
  try {
    const folder = getFolder_();
    const work = getChildFolder_(folder, WORK_FOLDER_NAME);
    const data = loadData_(work);
    const changedMonths = {};
    const seen = {};
    const todo = [];

    // 1) 폴더의 메모 파일 훑기
    const it = folder.getFiles();
    while (it.hasNext()) {
      const f = it.next();
      if (!NOTE_RE.test(f.getName())) continue;
      const id = f.getId();
      seen[id] = true;
      const old = data.notes[id];
      const updated = f.getLastUpdated().getTime();
      if (!old || old.updated < updated || (old.needAi && hasKey_() && (old.aiTries || 0) < MAX_AI_TRIES)) {
        todo.push(f);
      }
    }

    // 2) 지워진(휴지통) 메모는 정리에서 뺌
    Object.keys(data.notes).forEach(id => {
      if (!seen[id]) {
        changedMonths[data.notes[id].month] = true;
        delete data.notes[id];
      }
    });

    // 3) 오래된 것부터 한 번에 MAX_PER_RUN 개까지 분석
    todo.sort((a, b) => timeKey_(a.getName()).localeCompare(timeKey_(b.getName())));
    const batch = todo.slice(0, MAX_PER_RUN);
    const failed = [];
    batch.forEach(f => {
      try {
        const n = processNote_(f, data.notes[f.getId()]);
        data.notes[n.id] = n;
        changedMonths[n.month] = true;
      } catch (e) {
        failed.push(f.getName() + ': ' + (e && e.message || e));
      }
    });

    // 4) 문서 갱신 (바뀐 게 있거나 목차가 없을 때)
    const months = Object.keys(changedMonths);
    if (months.length || !data.indexDocId) {
      months.forEach(m => updateMonthDoc_(data, work, m));
      updateIndexDoc_(data, folder);
    }
    saveData_(work, data);
    p.setProperty('LAST_RUN', String(Date.now()));
    if (failed.length) {
      p.setProperty('LAST_ERROR', clip_('메모 ' + failed.length + '개를 읽지 못함 — ' + failed.join(' / '), 500));
      Logger.log('읽지 못한 메모: ' + failed.join('\n'));
    } else {
      p.deleteProperty('LAST_ERROR');
    }
    const st = status_(data);
    st.analyzed = batch.length;
    st.remaining = todo.length - batch.length;
    st.failed = failed;
    return st;
  } catch (e) {
    p.setProperty('LAST_ERROR', String(e && e.message || e));
    throw e;
  }
}

// ===== 메모 하나 분석 =====
function processNote_(file, old) {
  const name = file.getName();
  const m = NOTE_RE.exec(name);
  const d = m[2], t = m[3];
  const text = cleanMd_(readText_(file.getId()));
  const sec = parseSections_(text);
  const note = {
    id: file.getId(),
    name: name,
    url: file.getUrl(),
    kind: /^meeting/i.test(m[1]) ? '회의' : '메모',
    when: `${d.slice(0, 4)}-${d.slice(4, 6)}-${d.slice(6, 8)} ${t.slice(0, 2)}:${t.slice(2, 4)}`,
    updated: file.getLastUpdated().getTime(),
    summary: firstLines_(sec['요약'], 300),
  };
  note.month = note.when.slice(0, 7);

  // 제미나이 분석 (키가 없거나 실패하면 기본 정리)
  let ai = null;
  let aiError = '';
  if (hasKey_()) {
    try { ai = analyze_(text, note.when, note.kind); } catch (e) { aiError = String(e && e.message || e); }
  }
  const fb = fallback_(sec);
  const src = ai || fb;
  note.title = clip_(src.title || fb.title || name, 40);
  note.topics = uniq_(src.topics || []).slice(0, 5);
  note.people = uniq_(src.people || []).slice(0, 8);
  note.places = uniq_(src.places || []).slice(0, 8);
  note.needAi = !ai;
  note.aiTries = ai ? 0 : ((old && old.aiTries) || 0) + (hasKey_() ? 1 : 0);
  note.aiError = aiError;

  // 이미 결정한(등록·무시) 항목은 그대로 두고, 대기 항목만 새 분석 결과로 바꿈
  const kept = ((old && old.items) || []).filter(x => x.status !== 'pending');
  const keptTitles = kept.map(x => x.title);
  let seq = kept.reduce((mx, x) => Math.max(mx, Number(String(x.id).split('-').pop()) || 0), 0);
  const fresh = (src.items || [])
    .filter(x => x && x.title && keptTitles.indexOf(x.title) < 0)
    .slice(0, 10)
    .map(x => ({
      id: note.id + '-' + (++seq),
      kind: x.kind === 'event' ? 'event' : 'task',
      title: clip_(x.title, 80),
      date: /^\d{4}-\d{2}-\d{2}$/.test(x.date || '') ? x.date : '',
      time: /^\d{2}:\d{2}$/.test(x.time || '') ? x.time : '',
      minutes: Math.max(10, Math.min(24 * 60, Number(x.minutes) || 60)),
      location: clip_(x.location || '', 80),
      status: 'pending',
    }));
  note.items = kept.concat(fresh);
  return note;
}

// 제미나이에게 제목·주제·일정 후보를 JSON 으로 받음
function analyze_(text, when, kind) {
  const prompt = [
    `아래는 ${when}(한국 시간, ${weekday_(when.slice(0, 10))}요일)에 Pebble 시계로 녹음한 ${kind} 기록이다.`,
    '다음을 뽑아 JSON으로 답하라.',
    '- title: 내용을 알 수 있는 20자 이내 제목',
    '- topics: 주제 키워드 1~4개 (짧은 명사. 예: 가족여행, 회사업무, 건강)',
    '- people: 언급된 사람 이름이나 호칭 ("화자 1" 같은 표기는 제외)',
    '- places: 언급된 장소',
    '- items: 구글 캘린더 일정이나 할 일로 등록할 만한 것. "내일", "다음 주 월요일" 같은 말은 녹음 시각 기준 실제 날짜(YYYY-MM-DD)로 바꿔라.',
    '  kind: 정해진 날짜·시간에 하는 약속·방문·행사면 "event", 해야 할 일이면 "task"',
    '  date: 모르면 "", time: HH:MM 24시간제, 모르면 "", minutes: 일정 길이(모르면 60), location: 모르면 ""',
    '  마이크 시험("하나 둘 셋")이나 단순한 질문은 넣지 마라. 없으면 빈 배열.',
    '',
    '기록:',
    '"""',
    text.slice(0, 30000),
    '"""',
  ].join('\n');
  const schema = {
    type: 'OBJECT',
    properties: {
      title: { type: 'STRING' },
      topics: { type: 'ARRAY', items: { type: 'STRING' } },
      people: { type: 'ARRAY', items: { type: 'STRING' } },
      places: { type: 'ARRAY', items: { type: 'STRING' } },
      items: {
        type: 'ARRAY',
        items: {
          type: 'OBJECT',
          properties: {
            kind: { type: 'STRING', enum: ['event', 'task'] },
            title: { type: 'STRING' },
            date: { type: 'STRING' },
            time: { type: 'STRING' },
            minutes: { type: 'INTEGER' },
            location: { type: 'STRING' },
          },
          required: ['kind', 'title', 'date', 'time'],
        },
      },
    },
    required: ['title', 'topics', 'people', 'places', 'items'],
  };
  const out = gemini_(prompt, schema);
  return JSON.parse(out);
}

// 제미나이 호출 (생각 단계 "낮음" → 거부되면 설정 없이 다시)
function gemini_(prompt, schema) {
  const p = PropertiesService.getScriptProperties();
  const key = p.getProperty('GEMINI_API_KEY');
  const model = p.getProperty('GEMINI_MODEL') || DEFAULT_MODEL;
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;
  const body = {
    contents: [{ role: 'user', parts: [{ text: prompt }] }],
    generationConfig: { responseMimeType: 'application/json', responseSchema: schema, thinkingConfig: { thinkingLevel: 'low' } },
  };
  let res = fetchJson_(url, key, body);
  if (res.code === 400) {
    delete body.generationConfig.thinkingConfig;
    res = fetchJson_(url, key, body);
  }
  if (res.code >= 300) throw new Error(`제미나이 오류 ${res.code}: ${clip_(res.text, 200)}`);
  const j = JSON.parse(res.text);
  const parts = (((j.candidates || [])[0] || {}).content || {}).parts || [];
  const txt = parts.filter(x => !x.thought).map(x => x.text || '').join('');
  if (!txt) throw new Error('제미나이 답이 비어 있음');
  return txt;
}

function fetchJson_(url, key, body) {
  const r = UrlFetchApp.fetch(url, {
    method: 'post',
    contentType: 'application/json',
    headers: { 'x-goog-api-key': key },
    payload: JSON.stringify(body),
    muteHttpExceptions: true,
  });
  return { code: r.getResponseCode(), text: r.getContentText() };
}

// 제미나이 없이 하는 기본 정리: 요약 첫 문장을 제목으로, "할 일" 목록을 할 일 후보로
function fallback_(sec) {
  const sum = firstLines_(sec['요약'], 200);
  const title = clip_((sum.split(/[.。!?]\s/)[0] || '').trim(), 30);
  const items = [];
  (sec['할 일'] || '').split('\n').forEach(line => {
    const m = /^\s*[-*]\s+(\[[ xX]\]\s*)?(.+)$/.exec(line);
    if (m && !/^없음/.test(m[2].trim())) items.push({ kind: 'task', title: m[2].trim(), date: '', time: '', minutes: 60, location: '' });
  });
  return { title: title, topics: [], people: [], places: [], items: items };
}

// ===== 웹 주소 (폰 앱이 부름) =====
function doGet() {
  return ContentService.createTextOutput('Pebble 기록 정리 서버가 켜져 있습니다.');
}

function doPost(e) {
  let req = {};
  try { req = JSON.parse((e && e.postData && e.postData.contents) || '{}'); } catch (err) { req = {}; }
  let out;
  try { out = handle_(req); } catch (err) { out = { error: String(err && err.message || err) }; }
  return ContentService.createTextOutput(JSON.stringify(out)).setMimeType(ContentService.MimeType.JSON);
}

// 요청 종류별 처리
function handle_(req) {
  const p = PropertiesService.getScriptProperties();
  const token = p.getProperty('TOKEN');
  if (!token) return { error: '먼저 스크립트 편집기에서 setup 을 실행하세요' };
  if (req.token !== token) return { error: '비밀번호가 맞지 않습니다' };
  switch (req.action) {
    case 'status': return status_(readData_());
    case 'list': return list_(readData_());
    case 'note': return noteText_(req.id);
    case 'run': return organize();
    case 'decide': return withLock_(() => decide_(req));
    case 'setKey': return setKey_(req);
    case 'testAi': return testAi_();
    default: return { error: '알 수 없는 요청: ' + req.action };
  }
}

// 현재 상태 요약
function status_(data) {
  const p = PropertiesService.getScriptProperties();
  let notes = 0, pending = 0, needAi = 0;
  Object.keys(data.notes).forEach(id => {
    const n = data.notes[id];
    notes++;
    if (n.needAi) needAi++;
    (n.items || []).forEach(x => { if (x.status === 'pending') pending++; });
  });
  return {
    ok: true,
    notes: notes,
    pending: pending,
    needAi: needAi,
    hasKey: hasKey_(),
    model: p.getProperty('GEMINI_MODEL') || DEFAULT_MODEL,
    lastRun: Number(p.getProperty('LAST_RUN') || 0),
    lastError: p.getProperty('LAST_ERROR') || '',
    indexUrl: data.indexDocId ? 'https://docs.google.com/document/d/' + data.indexDocId + '/edit' : '',
    folderUrl: data.folderId ? 'https://drive.google.com/drive/folders/' + data.folderId : '',
  };
}

// 메모 목록 (최신순, 원문 제외)
function list_(data) {
  const notes = Object.keys(data.notes).map(id => data.notes[id])
      .sort((a, b) => timeKey_(b.name).localeCompare(timeKey_(a.name)))
    .map(n => ({
      id: n.id, name: n.name, url: n.url, kind: n.kind, when: n.when, title: n.title, summary: n.summary,
      topics: n.topics, people: n.people, places: n.places, needAi: n.needAi, items: n.items,
    }));
  const st = status_(data);
  st.list = notes;
  return st;
}

// 메모 원문
function noteText_(id) {
  const data = readData_();
  if (!data.notes[id]) return { error: '정리되지 않은 메모입니다' };
  return { ok: true, text: cleanMd_(readText_(id)) };
}

// 일정 / 할 일 등록, 무시
function decide_(req) {
  const folder = getFolder_();
  const work = getChildFolder_(folder, WORK_FOLDER_NAME);
  const data = loadData_(work);
  const note = data.notes[req.noteId];
  if (!note) return { error: '메모를 찾을 수 없습니다' };
  const item = (note.items || []).find(x => x.id === req.itemId);
  if (!item) return { error: '항목을 찾을 수 없습니다' };
  if (item.status !== 'pending') return { ok: true, already: true, item: item };

  const title = String(req.title || item.title).trim();
  const date = String(req.date != null ? req.date : item.date).trim();
  const time = String(req.time != null ? req.time : item.time).trim();
  const minutes = Math.max(10, Math.min(24 * 60, Number(req.minutes || item.minutes) || 60));
  const location = String(req.location != null ? req.location : item.location || '').trim();
  const desc = `Pebble 음성 ${note.kind}에서 등록\n${note.when} · ${note.title}\n${note.url}`;
  if (!title) return { error: '제목이 비어 있습니다' };
  if (date && !/^\d{4}-\d{2}-\d{2}$/.test(date)) return { error: '날짜 형식은 2026-12-31 처럼' };
  if (time && !/^\d{2}:\d{2}$/.test(time)) return { error: '시간 형식은 14:30 처럼' };

  if (req.choice === 'event') {
    if (!date) return { error: '일정은 날짜가 있어야 합니다' };
    const cal = CalendarApp.getDefaultCalendar();
    let ev;
    if (time) {
      const start = Utilities.parseDate(`${date} ${time}`, TZ, 'yyyy-MM-dd HH:mm');
      const end = new Date(start.getTime() + minutes * 60000);
      ev = cal.createEvent(title, start, end, { location: location, description: desc });
    } else {
      ev = cal.createAllDayEvent(title, Utilities.parseDate(date, TZ, 'yyyy-MM-dd'), { location: location, description: desc });
    }
    item.ref = ev.getId();
    item.status = 'event';
  } else if (req.choice === 'task') {
    const task = { title: title, notes: (time ? `시간: ${time}\n` : '') + (location ? `장소: ${location}\n` : '') + desc };
    if (date) task.due = date + 'T00:00:00.000Z';
    const made = Tasks.Tasks.insert(task, '@default');
    item.ref = made.id;
    item.status = 'task';
  } else if (req.choice === 'ignore') {
    item.status = 'ignored';
  } else {
    return { error: '선택이 잘못됐습니다' };
  }
  item.title = title; item.date = date; item.time = time; item.minutes = minutes; item.location = location;
  item.decidedAt = Date.now();
  updateIndexDoc_(data, folder);
  saveData_(work, data);
  return { ok: true, item: item };
}

// 제미나이 키·모델 저장 (폰 앱 설정에서 보냄)
function setKey_(req) {
  const p = PropertiesService.getScriptProperties();
  const key = String(req.key || '').trim();
  if (key) p.setProperty('GEMINI_API_KEY', key);
  if (req.model) p.setProperty('GEMINI_MODEL', String(req.model).trim());
  // 키가 바뀌면 실패했던 메모를 다시 시도할 수 있게 횟수를 지움
  withLock_(() => {
    const work = getChildFolder_(getFolder_(), WORK_FOLDER_NAME);
    const data = loadData_(work);
    Object.keys(data.notes).forEach(id => { data.notes[id].aiTries = 0; });
    saveData_(work, data);
  });
  return testAi_();
}

// 제미나이 연결 시험
function testAi_() {
  if (!hasKey_()) return { ok: false, error: '제미나이 키가 없습니다' };
  try {
    const out = JSON.parse(gemini_('"연결됨"이라는 말을 reply 에 넣어 JSON으로 답하라.', { type: 'OBJECT', properties: { reply: { type: 'STRING' } }, required: ['reply'] }));
    return { ok: true, reply: out.reply };
  } catch (e) {
    return { ok: false, error: String(e && e.message || e) };
  }
}

// ===== 문서 만들기 =====

// 목차 문서: AI 안내 + 최근 기록 + 일정·할 일 현황 + 주제·사람·장소별 + 월별 모음
function updateIndexDoc_(data, folder) {
  const notes = Object.keys(data.notes).map(id => data.notes[id]).sort((a, b) => timeKey_(b.name).localeCompare(timeKey_(a.name)));
  const L = [];
  L.push('# Pebble 음성 기록 목차');
  L.push(`마지막 갱신: ${fmtNow_()} (한국 시간) · 기록 ${notes.length}건`);
  L.push('## AI에게: 이 폴더 읽는 법');
  L.push('- 이 폴더(Pebble_Voice_Notes)는 태정님(노태정)이 Pebble Time 2 시계 마이크로 녹음한 음성 메모와 회의 기록입니다.');
  L.push('- 원본 파일 이름: Memo_YYYYMMDD_HHMMSS.md(메모), Meeting_YYYYMMDD_HHMMSS.md(회의). 시각은 한국 시간이고, 각 파일에 요약·핵심 내용(또는 화자별 발언)·결정 사항·할 일·원문 받아쓰기가 있습니다.');
  L.push(`- "${WORK_FOLDER_NAME}" 폴더의 "월별 음성기록 YYYY-MM" 문서에는 그 달의 모든 기록 전문이 시간순으로 모여 있습니다. 기간을 묻는 질문은 월별 문서를 먼저 읽으세요.`);
  L.push('- 질문에 답할 때는 아래 목록에서 날짜·주제·사람·장소로 해당 기록을 찾고, 근거가 된 날짜와 파일 이름을 함께 알려 주세요. 기록에 없는 내용은 없다고 말하세요.');
  L.push('- 원문 받아쓰기는 음성 인식 결과라 틀린 글자가 있을 수 있습니다.');

  // 일정·할 일 현황
  const pend = [], ev = [], tk = [];
  notes.forEach(n => (n.items || []).forEach(x => {
    const line = `${x.date ? x.date + (x.time ? ' ' + x.time : '') + ' · ' : ''}${x.title}${x.location ? ' (' + x.location + ')' : ''} — ${n.when} ${n.kind}`;
    if (x.status === 'pending') pend.push(line);
    else if (x.status === 'event') ev.push(line);
    else if (x.status === 'task') tk.push(line);
  }));
  L.push('## 일정·할 일 현황');
  L.push('### 확인 대기 (아직 캘린더에 안 넣음)');
  pushList_(L, pend);
  L.push('### 구글 캘린더 일정으로 등록함');
  pushList_(L, ev.slice(0, 50));
  L.push('### 할 일(Google Tasks)로 등록함');
  pushList_(L, tk.slice(0, 50));

  // 최근 기록
  L.push('## 전체 기록 (최신순)');
  if (!notes.length) L.push('아직 정리된 기록이 없습니다.');
  notes.forEach(n => {
    L.push(`### ${fmtWhen_(n.when)} · ${n.kind} · ${n.title}`);
    if (n.summary) L.push(n.summary);
    const tags = [];
    if (n.topics && n.topics.length) tags.push('주제: ' + n.topics.join(', '));
    if (n.people && n.people.length) tags.push('사람: ' + n.people.join(', '));
    if (n.places && n.places.length) tags.push('장소: ' + n.places.join(', '));
    tags.push('파일: ' + n.name);
    L.push(tags.join(' · '));
  });

  // 주제·사람·장소별 찾아보기
  [['topics', '주제별'], ['people', '사람별'], ['places', '장소별']].forEach(([field, label]) => {
    const map = {};
    notes.forEach(n => (n[field] || []).forEach(k => { (map[k] = map[k] || []).push(n); }));
    const keys = Object.keys(map).sort();
    if (!keys.length) return;
    L.push('## ' + label + ' 찾아보기');
    keys.forEach(k => L.push(`- ${k}: ` + map[k].map(n => `${n.when.slice(0, 10)} ${n.title}`).join(' / ')));
  });

  // 월별 모음
  const months = {};
  notes.forEach(n => { months[n.month] = (months[n.month] || 0) + 1; });
  L.push('## 월별 모음 문서');
  Object.keys(months).sort().reverse().forEach(m => L.push(`- 월별 음성기록 ${m}: ${months[m]}건`));

  data.indexDocId = writeDoc_(data.indexDocId, INDEX_DOC_NAME, L, folder);
  data.folderId = folder.getId();
}

// 월별 모음 문서: 그 달의 기록 전문을 시간순으로
function updateMonthDoc_(data, work, month) {
  data.monthDocs = data.monthDocs || {};
  const notes = Object.keys(data.notes).map(id => data.notes[id]).filter(n => n.month === month)
    .sort((a, b) => timeKey_(a.name).localeCompare(timeKey_(b.name)));
  const name = '월별 음성기록 ' + month;
  if (!notes.length) {
    // 그 달의 기록이 모두 지워지면 월별 문서도 휴지통으로
    if (data.monthDocs[month]) {
      try { DriveApp.getFileById(data.monthDocs[month]).setTrashed(true); } catch (e) { /* 이미 없음 */ }
      delete data.monthDocs[month];
    }
    return;
  }
  const L = [];
  L.push(`# ${month.slice(0, 4)}년 ${Number(month.slice(5, 7))}월 Pebble 음성 기록 모음`);
  L.push(`자동으로 만들어지는 문서입니다 (원본: ${FOLDER_NAME} 폴더). 기록 ${notes.length}건, 오래된 순.`);
  notes.forEach(n => {
    L.push(`## ${fmtWhen_(n.when)} · ${n.kind} · ${n.title}`);
    const tags = ['파일: ' + n.name];
    if (n.topics && n.topics.length) tags.push('주제: ' + n.topics.join(', '));
    if (n.people && n.people.length) tags.push('사람: ' + n.people.join(', '));
    if (n.places && n.places.length) tags.push('장소: ' + n.places.join(', '));
    L.push(tags.join(' · '));
    let text = '';
    try { text = cleanMd_(readText_(n.id)); } catch (e) { text = '(원본을 읽지 못함: ' + (e && e.message || e) + ')'; }
    text.split('\n').forEach(line => {
      if (/^#\s/.test(line)) return;                 // 원본 맨 위 제목은 위에서 이미 씀
      if (/^#{2,}\s/.test(line)) L.push('### ' + line.replace(/^#+\s*/, ''));
      else L.push(line);
    });
    L.push('---');
  });
  data.monthDocs[month] = writeDoc_(data.monthDocs[month], name, L, work);
}

// 구글 문서에 마크다운 비슷한 줄들을 씀 (없으면 새로 만들어 폴더로 옮김)
function writeDoc_(docId, name, lines, parent) {
  let doc = null;
  if (docId) {
    try {
      const f = DriveApp.getFileById(docId);
      if (!f.isTrashed()) doc = DocumentApp.openById(docId);
    } catch (e) { doc = null; }
  }
  if (!doc) {
    doc = DocumentApp.create(name);
    DriveApp.getFileById(doc.getId()).moveTo(parent);
  }
  const body = doc.getBody();
  body.clear();
  const H = DocumentApp.ParagraphHeading;
  let first = true;
  lines.forEach(raw => {
    const line = String(raw).replace(/\*\*/g, '').replace(/\s+$/, '');
    if (!line.trim()) return;
    let el;
    let m;
    if ((m = /^(#{1,4})\s+(.*)$/.exec(line))) {
      el = body.appendParagraph(m[2]);
      el.setHeading([H.HEADING1, H.HEADING2, H.HEADING3, H.HEADING4][m[1].length - 1]);
    } else if (/^-{3,}$/.test(line.trim())) {
      body.appendHorizontalRule();
      return;
    } else if ((m = /^\s*[-*]\s+(\[([ xX])\]\s*)?(.*)$/.exec(line))) {
      const box = m[1] ? (m[2].trim() ? '☑ ' : '☐ ') : '';
      el = body.appendListItem(box + m[3]);
      el.setGlyphType(DocumentApp.GlyphType.BULLET);
    } else {
      el = body.appendParagraph(line);
      el.setHeading(H.NORMAL);
    }
    if (first) {
      // body.clear() 뒤에 남는 빈 첫 줄 지우기
      const p0 = body.getChild(0);
      // 구글 문서가 지우기를 거부하는 경우(구역의 마지막 단락)는 빈 줄을 그대로 둠
      try {
        if (p0 && body.getNumChildren() > 1 && p0.asText && p0.asText().getText() === '') p0.removeFromParent();
      } catch (e) { /* 빈 첫 줄이 남아도 내용에는 영향 없음 */ }
      first = false;
    }
  });
  doc.setName(name);
  doc.saveAndClose();
  return doc.getId();
}

// ===== 저장·폴더 =====
function getFolder_() {
  const p = PropertiesService.getScriptProperties();
  const id = p.getProperty('FOLDER_ID');
  if (id) {
    try {
      const f = DriveApp.getFolderById(id);
      if (!f.isTrashed()) return f;
    } catch (e) { /* 다시 찾음 */ }
  }
  const it = DriveApp.getFoldersByName(FOLDER_NAME);
  while (it.hasNext()) {
    const f = it.next();
    if (!f.isTrashed()) { p.setProperty('FOLDER_ID', f.getId()); return f; }
  }
  throw new Error(`구글 드라이브에서 "${FOLDER_NAME}" 폴더를 찾지 못했습니다`);
}

function getChildFolder_(parent, name) {
  const it = parent.getFoldersByName(name);
  while (it.hasNext()) { const f = it.next(); if (!f.isTrashed()) return f; }
  return parent.createFolder(name);
}

function loadData_(work) {
  const it = work.getFilesByName(DATA_FILE_NAME);
  while (it.hasNext()) {
    const f = it.next();
    if (f.isTrashed()) continue;
    try {
      const d = JSON.parse(readText_(f.getId()));
      d.notes = d.notes || {};
      d._fileId = f.getId();
      return d;
    } catch (e) { /* 깨진 파일이면 새로 시작 */ }
  }
  return { version: 1, notes: {} };
}

// 읽기만 할 때 (잠금 없이)
function readData_() {
  return loadData_(getChildFolder_(getFolder_(), WORK_FOLDER_NAME));
}

function saveData_(work, data) {
  const copy = Object.assign({}, data);
  const fileId = copy._fileId;
  delete copy._fileId;
  const json = JSON.stringify(copy, null, 1);
  if (fileId) {
    try { DriveApp.getFileById(fileId).setContent(json); return; } catch (e) { /* 새로 만듦 */ }
  }
  data._fileId = work.createFile(DATA_FILE_NAME, json, 'application/json').getId();
}

// 동시에 두 번 정리하지 않도록 잠금
function withLock_(fn) {
  const lock = LockService.getScriptLock();
  if (!lock.tryLock(60000)) return { error: '다른 정리 작업이 진행 중입니다. 잠시 뒤 다시 해 주세요' };
  try { return fn(); } finally { lock.releaseLock(); }
}

// 드라이브 파일 내용을 글자로 읽음
// 먼저 DriveApp 으로, 거부되면 드라이브 API(alt=media)로 직접 내려받기 (다른 앱이 만든 파일에서 DriveApp 이 거부되는 경우 대비)
function readText_(id) {
  let first;
  try {
    return DriveApp.getFileById(id).getBlob().getDataAsString('UTF-8');
  } catch (e) {
    first = String(e && e.message || e);
  }
  const r = UrlFetchApp.fetch('https://www.googleapis.com/drive/v3/files/' + encodeURIComponent(id) + '?alt=media&supportsAllDrives=true', {
    headers: { Authorization: 'Bearer ' + ScriptApp.getOAuthToken() },
    muteHttpExceptions: true,
  });
  if (r.getResponseCode() === 200) return r.getBlob().getDataAsString('UTF-8');
  throw new Error('파일을 읽지 못함 (DriveApp: ' + first + ' / 드라이브 API ' + r.getResponseCode() + ': ' + clip_(r.getContentText(), 200) + ')');
}

// ===== 작은 도구들 =====
// 파일 이름에서 날짜·시각만 꺼낸 정렬 기준 (Memo/Meeting 글자와 상관없이 시간순)
function timeKey_(name) { const m = NOTE_RE.exec(name); return m ? m[2] + m[3] + name : name; }

function hasKey_() { return !!PropertiesService.getScriptProperties().getProperty('GEMINI_API_KEY'); }

function makeToken_() {
  const chars = 'abcdefghjkmnpqrstuvwxyz23456789';
  const hex = Utilities.getUuid().replace(/-/g, '');
  let s = '';
  for (let i = 0; i < 10; i++) s += chars[parseInt(hex.substr(i * 2, 2), 16) % chars.length];
  return s;
}

// 드라이브 미리보기에서 보이던 \# 같은 이스케이프 문자 정리
function cleanMd_(text) {
  return String(text || '').replace(/\r\n?/g, '\n').replace(/\\([#*_\[\]\-`>])/g, '$1');
}

// "## 제목" 기준으로 나눔 → {제목: 내용}
function parseSections_(text) {
  const out = {};
  let cur = null;
  text.split('\n').forEach(line => {
    const m = /^##\s+(.+?)\s*$/.exec(line);
    if (m) { cur = m[1]; out[cur] = ''; return; }
    if (cur) out[cur] += line + '\n';
  });
  return out;
}

function firstLines_(s, max) { return clip_(String(s || '').replace(/\s+/g, ' ').trim(), max); }
function clip_(s, max) { s = String(s || ''); return s.length > max ? s.slice(0, max - 1) + '…' : s; }
function uniq_(arr) { const o = []; arr.forEach(x => { x = String(x || '').trim(); if (x && o.indexOf(x) < 0) o.push(x); }); return o; }
function pushList_(L, arr) { if (!arr.length) L.push('없음'); else arr.forEach(x => L.push('- ' + x)); }
function weekday_(ymd) { const d = new Date(Date.UTC(+ymd.slice(0, 4), +ymd.slice(5, 7) - 1, +ymd.slice(8, 10))); return WEEK[d.getUTCDay()]; }
function fmtWhen_(when) { return `${when.slice(0, 10)} (${weekday_(when.slice(0, 10))}) ${when.slice(11)}`; }
function fmtNow_() { return Utilities.formatDate(new Date(), TZ, 'yyyy-MM-dd HH:mm'); }
