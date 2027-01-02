// OAuth 2.1 (PKCE, 동적 클라이언트 등록) — Claude·ChatGPT·Gemini 의 커스텀 커넥터가 이 서버의 MCP(/mcp)에 로그인하는 데 쓴다.
// (privateebook 서버의 oauth.js 를 바탕으로 함)
// 발급한 토큰(kind='oauth')은 /mcp 에서만 통하고 /api 에서는 통하지 않는다.
import crypto from 'node:crypto';
import { db, now, newToken, hashToken } from './db.js';

db.exec(`
  CREATE TABLE IF NOT EXISTS oauth_clients (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL DEFAULT '',
    redirect_uris TEXT NOT NULL,     -- JSON 배열
    created_at INTEGER NOT NULL
  );
  CREATE TABLE IF NOT EXISTS oauth_grants (
    id INTEGER PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    client_id TEXT NOT NULL REFERENCES oauth_clients(id) ON DELETE CASCADE,
    client_name TEXT NOT NULL DEFAULT '',
    refresh_hash TEXT NOT NULL UNIQUE,
    created_at INTEGER NOT NULL,
    last_used INTEGER,
    expires_at INTEGER NOT NULL
  );
  CREATE INDEX IF NOT EXISTS oauth_grants_user ON oauth_grants(user_id);
`);
if (!db.prepare('PRAGMA table_info(tokens)').all().some((c) => c.name === 'grant_id')) {
  db.exec('ALTER TABLE tokens ADD COLUMN grant_id INTEGER REFERENCES oauth_grants(id) ON DELETE CASCADE');
}

const ACCESS_MS = 3600 * 1000;               // 접근 토큰 1시간
const REFRESH_MS = 180 * 24 * 3600 * 1000;   // 연결 유지 180일 (쓸 때마다 늘어난다)
const CODE_MS = 10 * 60 * 1000;
const REQUEST_MS = 15 * 60 * 1000;
const SCOPE = 'notes';

const q = {
  client: db.prepare('SELECT * FROM oauth_clients WHERE id = ?'),
  insertClient: db.prepare('INSERT INTO oauth_clients (id, name, redirect_uris, created_at) VALUES (?, ?, ?, ?)'),
  insertGrant: db.prepare('INSERT INTO oauth_grants (user_id, client_id, client_name, refresh_hash, created_at, last_used, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?)'),
  grantByRefresh: db.prepare('SELECT * FROM oauth_grants WHERE refresh_hash = ?'),
  rotateGrant: db.prepare('UPDATE oauth_grants SET refresh_hash = ?, last_used = ?, expires_at = ? WHERE id = ?'),
  touchGrant: db.prepare('UPDATE oauth_grants SET last_used = ? WHERE id = ?'),
  grantsOf: db.prepare('SELECT id, client_name, created_at, last_used FROM oauth_grants WHERE user_id = ? ORDER BY COALESCE(last_used, created_at) DESC'),
  deleteGrant: db.prepare('DELETE FROM oauth_grants WHERE id = ? AND user_id = ?'),
  deleteGrantById: db.prepare('DELETE FROM oauth_grants WHERE id = ?'),
  purgeGrants: db.prepare('DELETE FROM oauth_grants WHERE expires_at < ?'),
  purgeClients: db.prepare(`DELETE FROM oauth_clients WHERE created_at < ? AND NOT EXISTS (SELECT 1 FROM oauth_grants g WHERE g.client_id = oauth_clients.id)`),
  insertAccess: db.prepare("INSERT INTO tokens (hash, user_id, kind, name, created_at, expires_at, grant_id) VALUES (?, ?, 'oauth', ?, ?, ?, ?)"),
  dropAccessOf: db.prepare("DELETE FROM tokens WHERE grant_id = ? AND kind = 'oauth'"),
  tokenRow: db.prepare(`SELECT t.id AS token_id, t.kind, t.name AS token_name, t.expires_at, t.last_used, t.grant_id, u.id, u.username, u.name
    FROM tokens t JOIN users u ON u.id = t.user_id WHERE t.hash = ?`),
  touchToken: db.prepare('UPDATE tokens SET last_used = ? WHERE id = ?'),
  deleteToken: db.prepare('DELETE FROM tokens WHERE id = ?'),
  user: db.prepare('SELECT id, username, name FROM users WHERE id = ?'),
};

const codes = new Map();     // 인가 코드 → { clientId, userId, redirectUri, challenge, exp }
const requests = new Map();  // 동의 화면 번호 → 요청 내용
const registers = new Map(); // IP → { count, until }

const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const sha256url = (s) => crypto.createHash('sha256').update(s).digest('base64url');

// 동적 등록 때 클라이언트가 보내는 client_name 으로 어느 AI 인지 안다 (Gemini 는 "Google" 로 온다)
export const aiLabel = (n) => (/claude/i.test(n) ? 'Claude' : /chatgpt|openai/i.test(n) ? 'ChatGPT' : /gemini|google/i.test(n) ? 'Gemini' : n);
export const aiKey = (n) => ({ Claude: 'claude', ChatGPT: 'chatgpt', Gemini: 'gemini' }[aiLabel(n)] || null);

function okRedirect(u) {
  try {
    const x = new URL(u);
    if (x.hash) return false;
    if (x.protocol === 'https:') return true;
    return x.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(x.hostname);
  } catch { return false; }
}

export function oauthRoutes(ctx) {
  const { json, fail, clean, clientIp, origin, getAuth } = ctx;
  const base = (req) => process.env.PUBLIC_URL || origin(req);
  const resourceMeta = (req) => `${base(req)}/.well-known/oauth-protected-resource/mcp`;

  function cors(res) {
    res.setHeader('access-control-allow-origin', '*');
    res.setHeader('access-control-allow-methods', 'GET, POST, DELETE, OPTIONS');
    res.setHeader('access-control-allow-headers', 'authorization, content-type, mcp-protocol-version, mcp-session-id, last-event-id');
    res.setHeader('access-control-expose-headers', 'www-authenticate, mcp-session-id');
    res.setHeader('access-control-max-age', '86400');
  }

  async function readBody(req, limit = 64 * 1024) {
    const chunks = [];
    let n = 0;
    for await (const c of req) {
      n += c.length;
      if (n > limit) fail(413, '요청이 너무 큽니다');
      chunks.push(c);
    }
    const raw = Buffer.concat(chunks).toString('utf8');
    const type = String(req.headers['content-type'] || '');
    if (type.includes('application/json')) {
      try { const v = JSON.parse(raw || '{}'); return v && typeof v === 'object' ? v : {}; } catch { return {}; }
    }
    return Object.fromEntries(new URLSearchParams(raw));
  }

  const oauthError = (res, status, error, description) => json(res, status, { error, error_description: description });

  function asMeta(req) {
    const b = base(req);
    return {
      issuer: b,
      authorization_endpoint: `${b}/oauth/authorize`,
      token_endpoint: `${b}/oauth/token`,
      registration_endpoint: `${b}/oauth/register`,
      revocation_endpoint: `${b}/oauth/revoke`,
      response_types_supported: ['code'],
      grant_types_supported: ['authorization_code', 'refresh_token'],
      code_challenge_methods_supported: ['S256'],
      token_endpoint_auth_methods_supported: ['none'],
      revocation_endpoint_auth_methods_supported: ['none'],
      scopes_supported: [SCOPE],
      service_documentation: `${b}/`,
    };
  }

  // ----- 동적 클라이언트 등록 (RFC 7591): 공개 클라이언트만 (PKCE 필수) -----
  async function register(req, res) {
    const ip = clientIp(req);
    const r = registers.get(ip);
    if (r && r.count >= 30 && r.until > Date.now()) return oauthError(res, 429, 'too_many_requests', '등록 요청이 너무 많습니다');
    registers.set(ip, r && r.until > Date.now() ? { count: r.count + 1, until: r.until } : { count: 1, until: Date.now() + 3600 * 1000 });
    const body = await readBody(req);
    const uris = Array.isArray(body.redirect_uris) ? body.redirect_uris.map(String) : [];
    if (!uris.length || uris.length > 10 || !uris.every(okRedirect)) {
      return oauthError(res, 400, 'invalid_redirect_uri', 'redirect_uris 는 https 주소(또는 localhost)여야 합니다');
    }
    const id = `snc_${crypto.randomBytes(16).toString('hex')}`;
    const name = clean(String(body.client_name || ''), 80) || 'AI 앱';
    q.insertClient.run(id, name, JSON.stringify(uris), now());
    json(res, 201, {
      client_id: id,
      client_id_issued_at: Math.floor(Date.now() / 1000),
      client_name: name,
      redirect_uris: uris,
      grant_types: ['authorization_code', 'refresh_token'],
      response_types: ['code'],
      token_endpoint_auth_method: 'none',
      scope: SCOPE,
    });
  }

  // ----- 동의 화면 -----
  function page(res, { title, body, formTarget, head = '' }) {
    const html = `<!doctype html><html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">${head}
<title>${esc(title)} · 스터디노트</title><link rel="stylesheet" href="/style.css"><link rel="icon" href="/icon.svg"></head>
<body class="oauth-page"><main class="oauth-box"><div class="oauth-brand"><img src="/icon.svg" alt=""><span>스터디노트</span></div>${body}</main></body></html>`;
    // 동의한 뒤 AI 로 돌아가는 주소로 폼을 보낼 수 있게 한다
    res.setHeader('content-security-policy',
      `default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'${formTarget ? ` ${formTarget}` : ''}`);
    res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' });
    res.end(html);
  }

  function errorPage(res, message) {
    page(res, { title: '연결할 수 없습니다', body: `<h1>연결할 수 없습니다</h1><p class="error">${esc(message)}</p>` });
  }

  function consentPage(req, res, rid, error = '') {
    const r = requests.get(rid);
    const auth = getAuth(req);
    const target = new URL(r.redirectUri).origin;
    const who = auth ? `<p class="oauth-who"><strong>${esc(auth.user.name || auth.user.username)}</strong> (${esc(auth.user.username)}) 계정으로 연결합니다.</p>` : '';
    // 로그인은 Begent 계정(SSO). 로그인하고 나면 같은 연결 요청 주소로 돌아와 이 화면이 다시 열린다
    if (!auth) {
      return page(res, {
        title: '로그인',
        body: `<h1>${esc(r.clientName)} 에 스터디노트를 연결합니다</h1>
<p>먼저 Begent 계정으로 로그인하세요.</p>${error ? `<p class="error">${esc(error)}</p>` : ''}
<div class="row oauth-actions"><a class="btn primary" href="/auth/sso/start?return=${encodeURIComponent(r.returnPath)}">Begent 계정으로 로그인</a></div>`,
      });
    }
    const login = '';
    page(res, {
      title: '연결 허용',
      formTarget: target,
      body: `<h1>${esc(r.clientName)} 에 연결할까요?</h1>
<p>허용하면 <strong>${esc(r.clientName)}</strong> 가 대화 중에 아래 일을 할 수 있습니다.</p>
<ul class="oauth-scopes"><li>앱에서 올린 수업 노트(필기·칠판 사진·교재 표기·녹음 전사) 보기</li><li>수업 정리(요약·핵심·복습 카드·문제) 저장하기 — 앱이 가져가 보여 줍니다</li></ul>
<p class="muted">노트를 지우거나 비밀번호를 바꾸는 일은 할 수 없습니다. 연결은 스터디노트 웹의 "AI 연결" 에서 언제든 끊을 수 있습니다.</p>
${who}${error ? `<p class="error">${esc(error)}</p>` : ''}
<form method="post" action="/oauth/authorize"><input type="hidden" name="rid" value="${esc(rid)}">${login}
<div class="row oauth-actions"><button class="btn" name="action" value="deny">거부</button><button class="btn primary" name="action" value="allow">허용</button></div></form>`,
    });
  }

  function authorizeGet(req, res, url) {
    const p = url.searchParams;
    const client = q.client.get(String(p.get('client_id') || ''));
    if (!client) return errorPage(res, '등록되지 않은 앱입니다. 커넥터를 다시 추가하세요.');
    const redirectUri = String(p.get('redirect_uri') || '');
    if (!JSON.parse(client.redirect_uris).includes(redirectUri)) return errorPage(res, '돌아갈 주소가 등록된 것과 다릅니다.');
    const back = (error, description) => {
      const u = new URL(redirectUri);
      u.searchParams.set('error', error);
      if (description) u.searchParams.set('error_description', description);
      if (p.get('state')) u.searchParams.set('state', p.get('state'));
      res.writeHead(302, { location: u.toString(), 'cache-control': 'no-store' });
      res.end();
    };
    if (p.get('response_type') !== 'code') return back('unsupported_response_type');
    const challenge = String(p.get('code_challenge') || '');
    if (!/^[A-Za-z0-9_-]{43,128}$/.test(challenge) || p.get('code_challenge_method') !== 'S256') {
      return back('invalid_request', 'PKCE (S256) 가 필요합니다');
    }
    const rid = crypto.randomBytes(18).toString('base64url');
    requests.set(rid, {
      clientId: client.id, clientName: client.name, redirectUri, challenge,
      state: p.get('state') || '', exp: Date.now() + REQUEST_MS,
      returnPath: url.pathname + url.search,
    });
    consentPage(req, res, rid);
  }

  async function authorizePost(req, res) {
    const body = await readBody(req);
    const rid = String(body.rid || '');
    const r = requests.get(rid);
    if (!r || r.exp < Date.now()) return errorPage(res, '시간이 지났습니다. AI 앱에서 다시 연결하세요.');
    // 302 대신 meta refresh: 폼 POST 뒤 302 가 다른 도메인으로 이어지면(Gemini: googleusercontent → google.com)
    // CSP form-action 에 막혀 연결이 끝나지 않는다. meta refresh 는 form-action 대상이 아니다
    const finish = (params) => {
      requests.delete(rid);
      const u = new URL(r.redirectUri);
      for (const [k, v] of Object.entries(params)) u.searchParams.set(k, v);
      if (r.state) u.searchParams.set('state', r.state);
      const url = u.toString();
      page(res, {
        title: params.error ? '거부함' : '연결됨',
        head: `<meta http-equiv="refresh" content="0;url=${esc(url)}">`,
        body: `<h1>${params.error ? '연결을 거부했습니다' : '연결했습니다'}</h1><p>${esc(r.clientName)} 로 돌아가는 중…</p>
<div class="row oauth-actions"><a class="btn primary" href="${esc(url)}">돌아가기</a></div>`,
      });
    };
    if (body.action !== 'allow') return finish({ error: 'access_denied' });
    const user = getAuth(req)?.user;
    if (!user) return consentPage(req, res, rid, '로그인이 풀렸습니다. 다시 로그인하세요.');
    const code = crypto.randomBytes(32).toString('base64url');
    codes.set(code, { clientId: r.clientId, clientName: r.clientName, userId: user.id, redirectUri: r.redirectUri, challenge: r.challenge, exp: Date.now() + CODE_MS });
    finish({ code });
  }

  function issue(res, grantId, userId, clientName, refresh) {
    const access = newToken('sno');
    q.insertAccess.run(hashToken(access), userId, clientName, now(), now() + ACCESS_MS, grantId);
    json(res, 200, { access_token: access, token_type: 'Bearer', expires_in: ACCESS_MS / 1000, refresh_token: refresh, scope: SCOPE });
  }

  async function token(req, res) {
    const body = await readBody(req);
    const grant = String(body.grant_type || '');
    if (grant === 'authorization_code') {
      const c = codes.get(String(body.code || ''));
      codes.delete(String(body.code || ''));
      if (!c || c.exp < Date.now()) return oauthError(res, 400, 'invalid_grant', '인가 코드가 없거나 지났습니다');
      if (body.client_id && body.client_id !== c.clientId) return oauthError(res, 400, 'invalid_grant', '다른 앱의 코드입니다');
      if (body.redirect_uri && body.redirect_uri !== c.redirectUri) return oauthError(res, 400, 'invalid_grant', '돌아갈 주소가 다릅니다');
      if (!body.code_verifier || sha256url(String(body.code_verifier)) !== c.challenge) return oauthError(res, 400, 'invalid_grant', 'PKCE 확인에 실패했습니다');
      if (!q.user.get(c.userId)) return oauthError(res, 400, 'invalid_grant', '계정이 없습니다');
      const refresh = newToken('snr');
      const gid = Number(q.insertGrant.run(c.userId, c.clientId, c.clientName, hashToken(refresh), now(), now(), now() + REFRESH_MS).lastInsertRowid);
      return issue(res, gid, c.userId, c.clientName, refresh);
    }
    if (grant === 'refresh_token') {
      const g = q.grantByRefresh.get(hashToken(String(body.refresh_token || '')));
      if (!g || g.expires_at < now()) return oauthError(res, 400, 'invalid_grant', '연결이 끊겼습니다. 다시 연결하세요');
      if (body.client_id && body.client_id !== g.client_id) return oauthError(res, 400, 'invalid_grant', '다른 앱의 토큰입니다');
      const refresh = newToken('snr');
      q.rotateGrant.run(hashToken(refresh), now(), now() + REFRESH_MS, g.id);
      return issue(res, g.id, g.user_id, g.client_name, refresh);
    }
    oauthError(res, 400, 'unsupported_grant_type', 'authorization_code 또는 refresh_token 만 됩니다');
  }

  async function revoke(req, res) {
    const body = await readBody(req);
    const t = String(body.token || '');
    const g = q.grantByRefresh.get(hashToken(t));
    if (g) q.deleteGrantById.run(g.id);
    else {
      const row = q.tokenRow.get(hashToken(t));
      if (row && row.kind === 'oauth' && row.grant_id) q.deleteGrantById.run(row.grant_id);
    }
    res.writeHead(200, { 'cache-control': 'no-store' });
    res.end();
  }

  // /mcp 용 인증: OAuth 접근 토큰 또는 API 토큰(Claude Code 등에서 헤더로)
  function mcpAuth(req) {
    const h = req.headers.authorization;
    if (!h || !/^Bearer\s+/i.test(h)) return null;
    const row = q.tokenRow.get(hashToken(h.replace(/^Bearer\s+/i, '').trim()));
    if (!row || !['oauth', 'api'].includes(row.kind)) return null;
    const t = now();
    if (row.expires_at && row.expires_at < t) {
      q.deleteToken.run(row.token_id);
      return null;
    }
    if (!row.last_used || t - row.last_used > 60_000) {
      q.touchToken.run(t, row.token_id);
      if (row.grant_id) q.touchGrant.run(t, row.grant_id);
    }
    // 관리자라도 AI 에게는 일반 사용자 권한만 준다
    return { user: { id: row.id, username: row.username, name: row.name || '', isAdmin: false }, kind: row.kind, clientName: row.token_name || 'AI' };
  }

  function unauthorized(req, res) {
    cors(res);
    json(res, 401, { error: '로그인이 필요합니다' }, {
      'www-authenticate': `Bearer realm="studynote", resource_metadata="${resourceMeta(req)}"`,
    });
  }

  // 웹 "AI 연결" 화면·앱 설정용
  const listGrants = (auth) => q.grantsOf.all(auth.user.id).map((g) => ({ id: g.id, name: g.client_name, ai: aiKey(g.client_name), createdAt: g.created_at, lastUsed: g.last_used }));
  // 커넥터가 연결된 AI (claude | chatgpt | gemini). 커넥터 로그인 계정(관리 계정)의 연결도 센다
  const connectedAis = (userIds) => [...new Set(userIds.filter(Boolean)
    .flatMap((id) => q.grantsOf.all(id).map((g) => aiKey(g.client_name)).filter(Boolean)))];
  function dropGrant(auth, id) {
    const r = q.deleteGrant.run(Number(id), auth.user.id);
    if (!r.changes) fail(404, '연결이 없습니다');
  }

  setInterval(() => {
    const t = Date.now();
    for (const [k, v] of codes) if (v.exp < t) codes.delete(k);
    for (const [k, v] of requests) if (v.exp < t) requests.delete(k);
    for (const [k, v] of registers) if (v.until < t) registers.delete(k);
    q.purgeGrants.run(now());
    q.purgeClients.run(now() - 7 * 24 * 3600 * 1000);
  }, 10 * 60 * 1000).unref();

  // 처리하면 true
  async function handle(req, res, url) {
    const p = url.pathname;
    const m = req.method;
    const isMeta = p.startsWith('/.well-known/oauth-');
    if (isMeta || p.startsWith('/oauth/') && p !== '/oauth/authorize') {
      cors(res);
      if (m === 'OPTIONS') { res.writeHead(204); res.end(); return true; }
    }
    if (m === 'GET' && (p === '/.well-known/oauth-protected-resource' || p === '/.well-known/oauth-protected-resource/mcp')) {
      json(res, 200, { resource: `${base(req)}/mcp`, authorization_servers: [base(req)], scopes_supported: [SCOPE], bearer_methods_supported: ['header'], resource_name: '스터디노트' });
      return true;
    }
    if (m === 'GET' && (p === '/.well-known/oauth-authorization-server' || p === '/.well-known/oauth-authorization-server/mcp')) {
      json(res, 200, asMeta(req));
      return true;
    }
    if (p === '/oauth/register' && m === 'POST') { await register(req, res); return true; }
    if (p === '/oauth/authorize' && m === 'GET') { authorizeGet(req, res, url); return true; }
    if (p === '/oauth/authorize' && m === 'POST') { await authorizePost(req, res); return true; }
    if (p === '/oauth/token' && m === 'POST') { await token(req, res); return true; }
    if (p === '/oauth/revoke' && m === 'POST') { await revoke(req, res); return true; }
    if (isMeta || p.startsWith('/oauth/')) { json(res, 404, { error: 'not_found' }); return true; }
    return false;
  }

  return { handle, mcpAuth, unauthorized, cors, readBody, listGrants, dropGrant, connectedAis };
}
