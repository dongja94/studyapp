// 스터디노트 웹: 로그인·가입, 노트와 정리 보기, Claude 연결 안내, 계정, 사용자 관리
const $app = document.getElementById('app');
let me = null;
let config = { mcpUrl: `${location.origin}/mcp`, ssoAccountUrl: 'https://sso.begentgroup.com/account', ssoSignupUrl: 'https://sso.begentgroup.com/signup' };
let tab = location.hash.slice(1) || 'notes';

// ---------- 도우미 ----------
function h(tag, attrs = {}, ...kids) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v == null || v === false) continue;
    if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
    else if (k === 'class') el.className = v;
    else el.setAttribute(k, v === true ? '' : v);
  }
  for (const k of kids.flat()) if (k != null && k !== false) el.append(k instanceof Node ? k : String(k));
  return el;
}

async function api(method, url, body) {
  const res = await fetch(url, {
    method,
    headers: { 'x-requested-with': 'sn', ...(body ? { 'content-type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const data = await res.json().catch(() => ({}));
  if (res.status === 401 && me && url !== '/api/login') { me = null; render(); }
  if (!res.ok) throw new Error(data.error || `오류 (${res.status})`);
  return data;
}

const fmt = (ms) => (ms ? new Date(ms).toLocaleString('ko-KR', { dateStyle: 'short', timeStyle: 'short' }) : '-');

function copyBox(text) {
  const btn = h('button', { class: 'btn small', onclick: async () => { await navigator.clipboard.writeText(text); btn.textContent = '복사됨'; setTimeout(() => { btn.textContent = '복사'; }, 1500); } }, '복사');
  return h('div', { class: 'copy' }, h('code', {}, text), btn);
}

// 아주 간단한 마크다운 (제목, 글머리표, 굵게)
function md(text) {
  const box = h('div', { class: 'md' });
  let ul = null;
  const inline = (s) => {
    const span = h('span');
    s.split(/(\*\*[^*]+\*\*)/).forEach((p) => span.append(p.startsWith('**') && p.endsWith('**') ? h('b', {}, p.slice(2, -2)) : p));
    return span;
  };
  for (const raw of String(text || '').split('\n')) {
    const line = raw.trimEnd();
    const m = line.match(/^(#{1,4})\s+(.*)$/);
    const li = line.match(/^\s*[-*•]\s+(.*)$/) || line.match(/^\s*\d+[.)]\s+(.*)$/);
    if (li) { if (!ul) { ul = h('ul'); box.append(ul); } ul.append(h('li', {}, inline(li[1]))); continue; }
    ul = null;
    if (m) box.append(h(`h${m[1].length + 1}`, {}, inline(m[2])));
    else if (line.trim()) box.append(h('p', {}, inline(line)));
  }
  return box;
}

function statusBadge(n) {
  return [
    n.status === 'done' ? h('span', { class: 'badge done' }, '정리됨') : h('span', { class: 'badge pending' }, n.hasSummary ? '다시 정리 대기' : '정리 대기'),
    n.request ? h('span', { class: 'badge req' }, `문제 ${n.request.count}개 추가 요청`) : null,
  ];
}

// ---------- 로그인 (Begent 계정) ----------
function authView() {
  const err = new URLSearchParams(location.search).get('error');
  $app.replaceChildren(h('main', {}, h('div', { class: 'card auth' },
    h('div', { class: 'brand' }, h('img', { src: '/icon.svg', alt: '' }), '스터디노트'),
    h('p', { class: 'muted' }, '태블릿 앱의 수업 노트를 올려 두고, Claude 커넥터로 정리해 앱에서 받아 보는 서버입니다.'),
    err ? h('p', { class: 'error' }, err) : null,
    h('a', { class: 'btn primary', href: '/auth/sso/start?return=/' }, 'Begent 계정으로 로그인'),
    h('p', { class: 'muted' }, '계정이 없으면 로그인 화면에서 가입할 수 있습니다. ', h('a', { href: config.ssoSignupUrl }, 'Begent 계정 만들기')),
  )));
}

// ---------- 노트 ----------
async function notesView(box) {
  const { notes } = await api('GET', '/api/notes');
  const todo = notes.filter((n) => n.status !== 'done' || n.request).length;
  box.append(h('div', { class: 'card' },
    h('h2', {}, `노트 ${notes.length}개`),
    h('p', { class: 'muted' }, todo
      ? `정리를 기다리는 노트가 ${todo}개 있습니다. Claude 에서 "스터디노트에서 대기 중인 노트 정리해 줘" 라고 하세요.`
      : '앱의 설정에서 "Claude 커넥터" 방식을 고르고 로그인하면, 수업을 마칠 때 노트가 여기로 올라옵니다.'),
    notes.length ? h('table', {},
      h('tr', {}, h('th', {}, '날짜'), h('th', {}, '과목 · 제목'), h('th', {}, '이미지'), h('th', {}, '상태'), h('th', {}, '정리한 때')),
      notes.map((n) => h('tr', { class: 'click', onclick: () => noteDetail(n.clientId) },
        h('td', {}, n.date), h('td', {}, h('b', {}, n.subject), n.title && n.title !== n.subject ? ` · ${n.title}` : ''),
        h('td', {}, n.imageCount), h('td', {}, statusBadge(n)), h('td', {}, fmt(n.summarizedAt))))) : null,
  ));
}

async function noteDetail(clientId) {
  const main = h('main');
  $app.replaceChildren(header(), tabs(), main);
  const { note: n } = await api('GET', `/api/notes/${encodeURIComponent(clientId)}`);
  const s = n.summary;
  main.append(h('div', { class: 'row' },
    h('button', { class: 'btn', onclick: () => go('notes') }, '← 목록'),
    h('span', { class: 'grow' }),
    h('button', { class: 'btn danger', onclick: async () => {
      if (!confirm('이 노트를 서버에서 지울까요? (앱의 노트는 그대로입니다)')) return;
      await api('DELETE', `/api/notes/${encodeURIComponent(clientId)}`); go('notes');
    } }, '서버에서 지우기')));
  main.append(h('div', { class: 'card' },
    h('h2', {}, `${n.date} ${n.subject}${n.title && n.title !== n.subject ? ` · ${n.title}` : ''}`),
    h('div', { class: 'row' }, statusBadge(n), h('span', { class: 'muted' }, `노트 번호 ${n.id} · 올린 때 ${fmt(n.uploadedAt)}${n.summarizedAt ? ` · 정리 ${fmt(n.summarizedAt)} (${n.summarizedBy || 'Claude'})` : ''}`))));
  if (s) {
    main.append(h('div', { class: 'card' }, h('h2', {}, s.title || '정리'), md(s.summary)));
    const sec = (title, items) => (items && items.length ? h('div', { class: 'card' }, h('h2', {}, title), items) : null);
    main.append(...[
      sec('핵심 개념', (s.keyPoints || []).map((k, i) => h('div', { class: 'kp' }, h('b', {}, `${i + 1}. ${k.point}`), k.detail))),
      sec('용어', (s.terms || []).map((t) => h('div', { class: 'kp' }, h('b', {}, t.term), t.definition))),
      sec('교재에서 표기한 부분', (s.bookNotes || []).map((b) => h('div', { class: 'kp' }, h('b', {}, `“${b.quote}”`), b.note))),
      sec(`복습 카드 ${(s.flashcards || []).length}장 · 문제 ${(s.quiz || []).length}개`, [h('p', { class: 'muted' }, '앱의 복습·문제 탭에서 풀 수 있습니다.')]),
      s.reviewTips ? h('div', { class: 'card' }, h('h2', {}, '복습 계획'), md(s.reviewTips)) : null,
      sec('선생님께 확인할 부분', (s.unclearParts || []).map((u) => h('div', {}, `• ${u}`))),
    ].filter(Boolean));
  } else {
    main.append(h('div', { class: 'card' }, h('p', { class: 'muted' }, '아직 정리가 없습니다. Claude 에서 이 노트를 정리해 달라고 하세요.'), copyBox(`스터디노트 노트 ${n.id}번 정리해 줘`)));
  }
  const parts = h('div', { class: 'parts' });
  const det = h('details', { ontoggle: () => {
    if (!det.open || parts.childElementCount) return;
    for (const p of n.parts) parts.append(p.t === 'image' ? h('img', { src: p.url, loading: 'lazy', alt: '' }) : h('div', { class: 't' }, p.text));
  } }, h('summary', {}, `올린 자료 보기 (이미지 ${n.imageCount}장)`), parts);
  main.append(h('div', { class: 'card' }, det));
}

// ---------- Claude 연결 ----------
// Claude 에 보낼 요청 문구: 관리 계정이 있으면 내 ID 를 넣어 그 계정의 Claude 가 내 노트를 찾게 한다
const requestText = (manager) => (manager
  ? `스터디노트 커넥터에서 사용자 ID '${me.username}' 의 정리를 기다리는 노트를 모두 정리해 줘.`
  : '스터디노트에서 대기 중인 노트 정리해 줘');

async function connectView(box) {
  const [{ connections }, { tokens }, del] = await Promise.all([api('GET', '/api/connections'), api('GET', '/api/tokens'), api('GET', '/api/me/delegation')]);

  // Claude 커넥터 로그인 계정
  const mgrIn = h('input', { value: del.manager?.username || '', maxlength: 64, placeholder: '비우면 내 계정으로 연결' });
  const mgrMsg = h('span');
  const saveMgr = async (name) => {
    try {
      const d = name ? await api('PUT', '/api/me/manager', { username: name }) : await api('DELETE', '/api/me/manager');
      go('connect');
      return d;
    } catch (x) { mgrMsg.className = 'error'; mgrMsg.textContent = x.message; }
  };
  box.append(h('div', { class: 'card' },
    h('h2', {}, 'Claude 커넥터 로그인 계정'),
    h('p', { class: 'muted' }, '비워 두면 Claude 커넥터에 내 계정으로 로그인합니다. 다른 계정(예: 선생님·보호자·Claude 구독이 있는 가족)을 적으면, ',
      '그 계정으로 로그인한 Claude 에 내 ID 를 알려 주며 요청할 때 그 Claude 가 내 노트를 읽고 정리를 저장할 수 있습니다.'),
    h('div', { class: 'row' }, h('label', { class: 'field grow' }, '커넥터 로그인 계정 ID', mgrIn),
      h('button', { class: 'btn primary', onclick: () => saveMgr(mgrIn.value.trim()) }, '저장'),
      del.manager ? h('button', { class: 'btn', onclick: () => saveMgr('') }, '비우기') : null, mgrMsg),
    del.manager
      ? h('p', { class: 'ok' }, `${del.manager.username}${del.manager.name ? ` (${del.manager.name})` : ''} 계정의 Claude 가 내 노트를 정리할 수 있습니다 (${fmt(del.manager.since)} 부터).`)
      : null,
    h('p', {}, '내 ID: ', h('b', {}, me.username)),
    h('p', { class: 'muted' }, 'Claude 에 보낼 요청 문구:'),
    copyBox(requestText(del.manager))));

  if (del.members.length) {
    box.append(h('div', { class: 'card' },
      h('h2', {}, `내 계정을 커넥터 로그인 계정으로 지정한 사람 ${del.members.length}명`),
      h('p', { class: 'muted' }, '내 계정으로 연결한 Claude 는 이 사람들의 노트를 ID 로 찾아 정리할 수 있습니다 (도구에 user="ID"). 빼면 더는 접근하지 않습니다.'),
      h('table', {},
        h('tr', {}, h('th', {}, 'ID'), h('th', {}, '이름'), h('th', {}, '대기 / 노트'), h('th', {}, '지정한 때'), h('th')),
        del.members.map((m) => h('tr', {}, h('td', {}, m.username), h('td', {}, m.name), h('td', {}, `${m.todoCount} / ${m.noteCount}`), h('td', {}, fmt(m.since)),
          h('td', {}, h('button', { class: 'btn small danger', onclick: async () => {
            if (!confirm(`${m.username} 을(를) 목록에서 뺄까요? 내 Claude 가 그 사람의 노트에 더는 접근하지 않습니다.`)) return;
            await api('DELETE', `/api/me/members/${m.id}`); go('connect');
          } }, '빼기')))))));
  }
  box.append(h('div', { class: 'card' },
    h('h2', {}, 'Claude 에 커넥터 등록하기'),
    h('ol', { class: 'steps' },
      h('li', {}, 'claude.ai (또는 Claude 앱) → 설정 → 커넥터 → ', h('b', {}, '커스텀 커넥터 추가')),
      h('li', {}, '이름은 "스터디노트", 주소(URL)에 아래 주소를 넣고 추가'),
      h('li', {}, h('b', {}, '연결'), ' 을 누르면 이 서버의 허용 화면이 열립니다. ',
        del.manager ? h('b', {}, `커넥터 로그인 계정(${del.manager.username})으로 로그인`) : 'Begent 계정으로 로그인', '하고 허용'),
      h('li', {}, '대화에서 커넥터를 켜고 위의 요청 문구로 요청')),
    del.manager ? h('p', { class: 'muted' }, `커넥터 로그인 계정을 정했으므로, 커넥터 등록은 ${del.manager.username} 계정의 Claude 에서 한 번만 하면 됩니다.`) : null,
    copyBox(config.mcpUrl),
    h('p', { class: 'muted' }, 'Claude 가 노트 자료(필기·칠판 사진·교재 표기·녹음 전사)를 읽고 정리를 저장하면, 앱이 Wi-Fi 에서 자동으로 가져가 "AI 정리" 화면에 보여 줍니다. API 키는 필요 없습니다.')));

  box.append(h('div', { class: 'card' },
    h('h2', {}, '연결된 Claude'),
    connections.length ? h('table', {},
      h('tr', {}, h('th', {}, '앱'), h('th', {}, '연결한 때'), h('th', {}, '마지막 사용'), h('th')),
      connections.map((c) => h('tr', {}, h('td', {}, c.name), h('td', {}, fmt(c.createdAt)), h('td', {}, fmt(c.lastUsed)),
        h('td', {}, h('button', { class: 'btn small danger', onclick: async () => { if (confirm(`${c.name} 연결을 끊을까요?`)) { await api('DELETE', `/api/connections/${c.id}`); go('connect'); } } }, '끊기')))))
      : h('p', { class: 'muted' }, '아직 연결된 Claude 가 없습니다.')));

  const out = h('div');
  box.append(h('div', { class: 'card' },
    h('h2', {}, 'Claude Code 에서 쓰기 (API 토큰)'),
    h('p', { class: 'muted' }, 'Claude Code 처럼 OAuth 로그인 대신 헤더로 인증하는 곳에서는 토큰을 만들어 씁니다. 토큰은 만들 때 한 번만 보입니다.'),
    h('div', { class: 'row' }, h('button', { class: 'btn', onclick: async () => {
      const name = prompt('토큰 이름', 'Claude Code');
      if (name == null) return;
      const t = await api('POST', '/api/tokens', { name });
      out.replaceChildren(h('p', { class: 'ok' }, '토큰을 만들었습니다. 지금 복사해 두세요.'), copyBox(t.token),
        h('p', { class: 'muted' }, 'Claude Code 에 등록:'), copyBox(`claude mcp add --transport http studynote ${config.mcpUrl} --header "Authorization: Bearer ${t.token}"`));
    } }, '토큰 만들기')),
    out,
    tokens.length ? h('table', {},
      h('tr', {}, h('th', {}, '이름'), h('th', {}, '만든 때'), h('th', {}, '마지막 사용'), h('th')),
      tokens.map((t) => h('tr', {}, h('td', {}, t.name), h('td', {}, fmt(t.createdAt)), h('td', {}, fmt(t.lastUsed)),
        h('td', {}, h('button', { class: 'btn small danger', onclick: async () => { if (confirm('이 토큰을 지울까요?')) { await api('DELETE', `/api/tokens/${t.id}`); go('connect'); } } }, '지우기'))))) : null));
}

// ---------- 계정 ----------
async function accountView(box) {
  const { sessions } = await api('GET', '/api/tokens');
  const nameMsg = h('span', { class: 'ok' });
  const nameIn = h('input', { value: me.name || '', maxlength: 40 });
  box.append(h('div', { class: 'card' },
    h('h2', {}, '내 정보'),
    h('p', {}, `아이디: ${me.username}${me.isAdmin ? ' (관리자)' : ''}`),
    h('div', { class: 'row' }, h('label', { class: 'field grow' }, '이름', nameIn),
      h('button', { class: 'btn', onclick: async () => { const d = await api('PATCH', '/api/me', { name: nameIn.value }); me = d.user; nameMsg.textContent = '저장했습니다'; } }, '저장'), nameMsg)));

  box.append(h('div', { class: 'card' },
    h('h2', {}, 'Begent 계정'),
    h('p', { class: 'muted' }, '로그인은 Begent 통합 계정으로 합니다. 이름·이메일·비밀번호 변경과 Begent 계정 탈퇴는 Begent 계정 관리에서 합니다.'),
    h('div', {}, h('a', { class: 'btn', href: config.ssoAccountUrl, target: '_blank', rel: 'noopener' }, 'Begent 계정 관리'))));

  box.append(h('div', { class: 'card' },
    h('h2', {}, '로그인한 기기'),
    h('table', {}, h('tr', {}, h('th', {}, '기기'), h('th', {}, '로그인'), h('th', {}, '마지막 사용'), h('th')),
      sessions.map((s) => h('tr', {}, h('td', {}, s.name || '-', s.current ? ' (지금 이 브라우저)' : ''), h('td', {}, fmt(s.createdAt)), h('td', {}, fmt(s.lastUsed)),
        h('td', {}, s.current ? null : h('button', { class: 'btn small danger', onclick: async () => { await api('DELETE', `/api/sessions/${s.id}`); go('account'); } }, '로그아웃')))))));

  box.append(h('div', { class: 'card' },
    h('h2', {}, '이 앱에서 내 데이터 삭제'),
    h('p', { class: 'muted' }, '스터디노트 서버의 내 계정과 올린 노트·정리, Claude 연결을 모두 지웁니다. 태블릿 앱 안의 노트와 Begent 계정은 남습니다.'),
    h('div', {}, h('button', { class: 'btn danger', onclick: async () => {
      const c = prompt(`정말 지우려면 아이디(${me.username})를 입력하세요`);
      if (!c) return;
      try { await api('POST', '/api/me/delete', { confirm: c }); me = null; render(); } catch (x) { alert(x.message); }
    } }, '내 데이터 삭제'))));
}

// ---------- 사용자 관리 (관리자) ----------
async function usersView(box) {
  const { users } = await api('GET', '/api/users');
  box.append(h('div', { class: 'card' }, h('p', { class: 'muted' },
    '사용자는 Begent 계정으로 처음 로그인할 때 만들어집니다. 비밀번호는 Begent 계정에서 관리하므로 여기서는 관리자 지정과 삭제만 합니다.')));
  box.append(h('div', { class: 'card' },
    h('h2', {}, `사용자 ${users.length}명`),
    h('table', {},
      h('tr', {}, h('th', {}, '아이디'), h('th', {}, '이름'), h('th', {}, '노트 (정리됨)'), h('th', {}, '가입'), h('th', {}, '마지막 접속'), h('th')),
      users.map((u) => h('tr', {},
        h('td', {}, u.username, u.isAdmin ? h('span', { class: 'badge req' }, '관리자') : ''),
        h('td', {}, u.name), h('td', {}, `${u.noteCount} (${u.doneCount})`), h('td', {}, fmt(u.createdAt)), h('td', {}, fmt(u.lastSeen)),
        h('td', { class: 'row' },
          u.id === me.id ? null : h('button', { class: 'btn small', onclick: async () => {
            try { await api('PATCH', `/api/users/${u.id}`, { isAdmin: !u.isAdmin }); go('users'); } catch (x) { alert(x.message); }
          } }, u.isAdmin ? '관리자 해제' : '관리자로'),
          u.id === me.id ? null : h('button', { class: 'btn small danger', onclick: async () => {
            if (!confirm(`${u.username} 의 스터디노트 계정과 노트 ${u.noteCount}개를 지울까요? (Begent 계정은 남습니다)`)) return;
            try { await api('DELETE', `/api/users/${u.id}`); go('users'); } catch (x) { alert(x.message); }
          } }, '삭제')))))));
}

// ---------- 화면 틀 ----------
const TABS = () => [['notes', '노트'], ['connect', 'Claude 연결'], ['account', '계정'], ...(me?.isAdmin ? [['users', '사용자 관리']] : [])];

function header() {
  return h('div', { class: 'top' },
    h('div', { class: 'brand' }, h('img', { src: '/icon.svg', alt: '' }), '스터디노트'),
    h('span', { class: 'grow' }),
    h('span', { class: 'muted' }, me.name || me.username),
    h('button', { class: 'btn small', onclick: async () => {
      const d = await api('POST', '/api/logout').catch(() => ({}));
      me = null;
      if (d.redirect) location.href = d.redirect; else render();   // Begent 계정에서도 로그아웃
    } }, '로그아웃'));
}

function tabs() {
  return h('nav', { class: 'tabs' }, TABS().map(([k, label]) => h('button', { class: k === tab ? 'on' : '', onclick: () => go(k) }, label)));
}

function go(t) {
  tab = t;
  history.replaceState(null, '', `#${t}`);
  render();
}

async function render() {
  if (!me) return authView();
  if (!TABS().some(([k]) => k === tab)) tab = 'notes';
  const main = h('main');
  $app.replaceChildren(header(), tabs(), main);
  try {
    await ({ notes: notesView, connect: connectView, account: accountView, users: usersView })[tab](main);
  } catch (x) {
    main.append(h('div', { class: 'card' }, h('p', { class: 'error' }, x.message)));
  }
}

(async () => {
  config = await api('GET', '/api/config').catch(() => config);
  me = (await api('GET', '/api/me').catch(() => null))?.user || null;
  render();
})();
