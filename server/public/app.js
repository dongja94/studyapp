// 스터디노트 웹: 로그인·가입, 노트와 정리 보기, Claude 연결 안내, 계정, 사용자 관리
const $app = document.getElementById('app');
let me = null;
let config = { signup: true, mcpUrl: `${location.origin}/mcp` };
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

// ---------- 로그인·가입 ----------
function authView(mode = 'login') {
  const err = h('p', { class: 'error' });
  const isSignup = mode === 'signup';
  const form = h('form', {
    onsubmit: async (e) => {
      e.preventDefault();
      const f = new FormData(form);
      try {
        const d = await api('POST', isSignup ? '/api/signup' : '/api/login', { username: f.get('username'), password: f.get('password'), name: f.get('name') || '', client: 'web' });
        me = d.user;
        render();
      } catch (x) { err.textContent = x.message; }
    },
  },
  h('label', { class: 'field' }, '아이디', h('input', { name: 'username', autocomplete: 'username', required: true, autofocus: true })),
  isSignup ? h('label', { class: 'field' }, '이름 (선택)', h('input', { name: 'name', autocomplete: 'nickname' })) : null,
  h('label', { class: 'field' }, '비밀번호', h('input', { name: 'password', type: 'password', autocomplete: isSignup ? 'new-password' : 'current-password', required: true, minlength: isSignup ? 8 : null })),
  err,
  h('button', { class: 'btn primary' }, isSignup ? '가입하기' : '로그인'));
  $app.replaceChildren(h('main', {}, h('div', { class: 'card auth' },
    h('div', { class: 'brand' }, h('img', { src: '/icon.svg', alt: '' }), '스터디노트'),
    h('p', { class: 'muted' }, '태블릿 앱의 수업 노트를 올려 두고, Claude 커넥터로 정리해 앱에서 받아 보는 서버입니다.'),
    form,
    config.signup
      ? h('p', { class: 'muted' }, isSignup ? '이미 계정이 있나요? ' : '처음인가요? ', h('a', { href: '#', onclick: (e) => { e.preventDefault(); authView(isSignup ? 'login' : 'signup'); } }, isSignup ? '로그인' : '가입하기'))
      : h('p', { class: 'muted' }, '계정은 관리자에게 요청하세요.'),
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
async function connectView(box) {
  const [{ connections }, { tokens }] = await Promise.all([api('GET', '/api/connections'), api('GET', '/api/tokens')]);
  box.append(h('div', { class: 'card' },
    h('h2', {}, 'Claude 에 커넥터 등록하기'),
    h('ol', { class: 'steps' },
      h('li', {}, 'claude.ai (또는 Claude 앱) → 설정 → 커넥터 → ', h('b', {}, '커스텀 커넥터 추가')),
      h('li', {}, '이름은 "스터디노트", 주소(URL)에 아래 주소를 넣고 추가'),
      h('li', {}, h('b', {}, '연결'), ' 을 누르면 이 서버의 로그인·허용 화면이 열립니다. 스터디노트 아이디로 로그인하고 허용'),
      h('li', {}, '대화에서 커넥터를 켜고 "스터디노트에서 대기 중인 노트 정리해 줘" 라고 요청')),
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

  const pwMsg = h('p');
  const pwForm = h('form', { onsubmit: async (e) => {
    e.preventDefault();
    const f = new FormData(pwForm);
    try { await api('POST', '/api/me/password', { current: f.get('current'), next: f.get('next') }); pwMsg.className = 'ok'; pwMsg.textContent = '비밀번호를 바꿨습니다. 다른 기기는 로그아웃됩니다.'; pwForm.reset(); } catch (x) { pwMsg.className = 'error'; pwMsg.textContent = x.message; }
  } },
  h('div', { class: 'row' },
    h('input', { name: 'current', type: 'password', placeholder: '현재 비밀번호', autocomplete: 'current-password', required: true }),
    h('input', { name: 'next', type: 'password', placeholder: '새 비밀번호 (8자 이상)', autocomplete: 'new-password', minlength: 8, required: true }),
    h('button', { class: 'btn' }, '바꾸기')), pwMsg);
  box.append(h('div', { class: 'card' }, h('h2', {}, '비밀번호 바꾸기'), pwForm));

  box.append(h('div', { class: 'card' },
    h('h2', {}, '로그인한 기기'),
    h('table', {}, h('tr', {}, h('th', {}, '기기'), h('th', {}, '로그인'), h('th', {}, '마지막 사용'), h('th')),
      sessions.map((s) => h('tr', {}, h('td', {}, s.name || '-', s.current ? ' (지금 이 브라우저)' : ''), h('td', {}, fmt(s.createdAt)), h('td', {}, fmt(s.lastUsed)),
        h('td', {}, s.current ? null : h('button', { class: 'btn small danger', onclick: async () => { await api('DELETE', `/api/sessions/${s.id}`); go('account'); } }, '로그아웃')))))));

  box.append(h('div', { class: 'card' },
    h('h2', {}, '탈퇴'),
    h('p', { class: 'muted' }, '계정과 서버에 올린 노트·정리를 모두 지웁니다. 앱 안의 노트는 남습니다.'),
    h('div', {}, h('button', { class: 'btn danger', onclick: async () => {
      const pw = prompt('정말 탈퇴하려면 비밀번호를 입력하세요');
      if (!pw) return;
      try { await api('POST', '/api/me/delete', { password: pw }); me = null; render(); } catch (x) { alert(x.message); }
    } }, '탈퇴하기'))));
}

// ---------- 사용자 관리 (관리자) ----------
async function usersView(box) {
  const { users, signup } = await api('GET', '/api/users');
  const msg = h('p');
  const form = h('form', { onsubmit: async (e) => {
    e.preventDefault();
    const f = new FormData(form);
    try { await api('POST', '/api/users', { username: f.get('username'), password: f.get('password'), name: f.get('name'), isAdmin: f.get('isAdmin') === 'on' }); go('users'); } catch (x) { msg.className = 'error'; msg.textContent = x.message; }
  } },
  h('div', { class: 'row' },
    h('input', { name: 'username', placeholder: '아이디', required: true }),
    h('input', { name: 'name', placeholder: '이름 (선택)' }),
    h('input', { name: 'password', type: 'password', placeholder: '비밀번호 (8자 이상)', minlength: 8, required: true, autocomplete: 'new-password' }),
    h('label', { class: 'row' }, h('input', { type: 'checkbox', name: 'isAdmin' }), '관리자'),
    h('button', { class: 'btn primary' }, '계정 만들기')), msg);
  box.append(h('div', { class: 'card' }, h('h2', {}, '계정 만들기'),
    h('p', { class: 'muted' }, `회원가입: ${signup ? '열림 (누구나 가입)' : '닫힘 (관리자만 계정을 만듦)'} — 서버의 SIGNUP 환경 변수로 바꿉니다.`), form));
  box.append(h('div', { class: 'card' },
    h('h2', {}, `사용자 ${users.length}명`),
    h('table', {},
      h('tr', {}, h('th', {}, '아이디'), h('th', {}, '이름'), h('th', {}, '노트 (정리됨)'), h('th', {}, '가입'), h('th', {}, '마지막 접속'), h('th')),
      users.map((u) => h('tr', {},
        h('td', {}, u.username, u.isAdmin ? h('span', { class: 'badge req' }, '관리자') : ''),
        h('td', {}, u.name), h('td', {}, `${u.noteCount} (${u.doneCount})`), h('td', {}, fmt(u.createdAt)), h('td', {}, fmt(u.lastSeen)),
        h('td', { class: 'row' },
          h('button', { class: 'btn small', onclick: async () => {
            const pw = prompt(`${u.username} 의 새 비밀번호 (8자 이상)`);
            if (!pw) return;
            try { await api('PATCH', `/api/users/${u.id}`, { password: pw }); alert('바꿨습니다'); } catch (x) { alert(x.message); }
          } }, '비밀번호'),
          u.id === me.id ? null : h('button', { class: 'btn small', onclick: async () => {
            try { await api('PATCH', `/api/users/${u.id}`, { isAdmin: !u.isAdmin }); go('users'); } catch (x) { alert(x.message); }
          } }, u.isAdmin ? '관리자 해제' : '관리자로'),
          u.id === me.id ? null : h('button', { class: 'btn small danger', onclick: async () => {
            if (!confirm(`${u.username} 계정과 노트 ${u.noteCount}개를 지울까요?`)) return;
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
    h('button', { class: 'btn small', onclick: async () => { await api('POST', '/api/logout'); me = null; render(); } }, '로그아웃'));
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
