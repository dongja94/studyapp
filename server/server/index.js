// 스터디노트 서버: 계정 관리 + 앱이 올린 수업 노트 보관 + AI 커넥터(MCP: Claude·ChatGPT·Gemini)로 정리 받기
//  - 로그인: Begent 계정(SSO, sso.begentgroup.com). 웹은 /auth/sso/start, 앱은 /api/auth/sso/exchange
//  - 앱: 로그인 토큰 → PUT /api/notes/:clientId 로 노트를 올림 → GET /api/notes 로 정리 상태 확인 → 정리 가져감
//  - Claude: 커스텀 커넥터(https://<호스트>/mcp, OAuth)로 노트를 읽고 save_summary 로 정리를 저장
import http from 'node:http';
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import path from 'node:path';
import crypto from 'node:crypto';
import { db, DATA, now, hashPassword, verifyPassword, newToken, hashToken, noteDir, USERNAME_RE, MIN_PASSWORD, MAX_NAME } from './db.js';
import { oauthRoutes } from './oauth.js';
import { mcpRoutes } from './mcp.js';
import { push } from './push.js';
import * as sso from './sso.js';

const PORT = Number(process.env.PORT) || 3000;
const PUBLIC_URL = (process.env.PUBLIC_URL || 'https://studynote.begentgroup.com').replace(/\/$/, '');
const SSO_REDIRECT = `${PUBLIC_URL}/auth/sso/callback`;           // SSO 에 등록한 값과 같아야 한다
const APP_REDIRECTS = ['com.studynote.app:/oauth/callback'];       // Android 앱 (Custom Tabs)
const MAX_NOTE = (Number(process.env.MAX_NOTE_MB) || 300) * 1024 * 1024;
const SESSION_MS = 180 * 24 * 3600 * 1000;
const PUBLIC = path.join(import.meta.dirname, '..', 'public');
const STATIC = { '/app.js': 'app.js', '/style.css': 'style.css', '/icon.svg': 'icon.svg' };
const MIME = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml', '.png': 'image/png', '.jpg': 'image/jpeg',
};
const CLIENT_ID_RE = /^[A-Za-z0-9._-]{1,80}$/;
const IMAGE_EXT = { 'image/png': 'png', 'image/jpeg': 'jpg' };

class HttpError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}
const fail = (status, message) => { throw new HttpError(status, message); };

// ---------- DB 질의 ----------
const q = {
  userByName: db.prepare('SELECT * FROM users WHERE username = ?'),
  userById: db.prepare('SELECT * FROM users WHERE id = ?'),
  users: db.prepare(`SELECT u.id, u.username, u.name, u.is_admin, u.created_at,
      (SELECT COUNT(*) FROM notes n WHERE n.user_id = u.id) AS note_count,
      (SELECT COUNT(*) FROM notes n WHERE n.user_id = u.id AND n.status = 'done') AS done_count,
      (SELECT MAX(COALESCE(t.last_used, t.created_at)) FROM tokens t WHERE t.user_id = u.id) AS last_seen
    FROM users u ORDER BY u.created_at DESC, u.id DESC`),
  userCount: db.prepare('SELECT COUNT(*) AS n FROM users'),
  userBySub: db.prepare('SELECT * FROM users WHERE sso_sub = ?'),
  insertSsoUser: db.prepare("INSERT INTO users (username, pw, is_admin, created_at, name, sso_sub) VALUES (?, '!sso', ?, ?, ?, ?)"),
  deleteTokensOf: db.prepare('DELETE FROM tokens WHERE user_id = ?'),
  adminCount: db.prepare('SELECT COUNT(*) AS n FROM users WHERE is_admin = 1'),
  insertUser: db.prepare('INSERT INTO users (username, pw, is_admin, created_at, name) VALUES (?, ?, ?, ?, ?)'),
  setName: db.prepare('UPDATE users SET name = ? WHERE id = ?'),
  setPw: db.prepare('UPDATE users SET pw = ? WHERE id = ?'),
  setAdmin: db.prepare('UPDATE users SET is_admin = ? WHERE id = ?'),
  deleteUser: db.prepare('DELETE FROM users WHERE id = ?'),

  tokenByHash: db.prepare(`SELECT t.id AS token_id, t.kind, t.expires_at, t.last_used, u.id, u.username, u.name, u.is_admin
    FROM tokens t JOIN users u ON u.id = t.user_id WHERE t.hash = ?`),
  insertToken: db.prepare('INSERT INTO tokens (hash, user_id, kind, name, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?)'),
  touchToken: db.prepare('UPDATE tokens SET last_used = ? WHERE id = ?'),
  deleteToken: db.prepare('DELETE FROM tokens WHERE id = ?'),
  apiTokens: db.prepare("SELECT id, name, created_at, last_used FROM tokens WHERE user_id = ? AND kind = 'api' ORDER BY id DESC"),
  deleteApiToken: db.prepare("DELETE FROM tokens WHERE id = ? AND user_id = ? AND kind = 'api'"),
  sessionsOf: db.prepare("SELECT id, name, created_at, last_used FROM tokens WHERE user_id = ? AND kind = 'session' ORDER BY COALESCE(last_used, created_at) DESC"),
  deleteOtherSessions: db.prepare("DELETE FROM tokens WHERE user_id = ? AND kind = 'session' AND id != ?"),
  deleteSessions: db.prepare("DELETE FROM tokens WHERE user_id = ? AND kind = 'session'"),
  purgeExpired: db.prepare('DELETE FROM tokens WHERE expires_at IS NOT NULL AND expires_at < ?'),

  // 노트
  notesOf: db.prepare(`SELECT id, client_id, subject, title, date, image_count, status, request, version, summarized_by, summarized_at, uploaded_at,
      summary IS NOT NULL AS has_summary, summary
    FROM notes WHERE user_id = ? ORDER BY date DESC, uploaded_at DESC`),
  noteById: db.prepare('SELECT * FROM notes WHERE id = ? AND user_id = ?'),
  noteByClient: db.prepare('SELECT * FROM notes WHERE user_id = ? AND client_id = ?'),
  insertNote: db.prepare(`INSERT INTO notes (user_id, client_id, subject, title, date, parts, image_count, hash, status, uploaded_at, created_at)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'pending', ?, ?)`),
  updateNote: db.prepare(`UPDATE notes SET subject = ?, title = ?, date = ?, parts = ?, image_count = ?, hash = ?, status = ?, uploaded_at = ? WHERE id = ?`),
  saveSummary: db.prepare(`UPDATE notes SET summary = ?, status = 'done', request = NULL, version = version + 1, summarized_by = ?, summarized_at = ? WHERE id = ?`),
  addQuiz: db.prepare(`UPDATE notes SET summary = ?, request = NULL, version = version + 1 WHERE id = ?`),
  setRequest: db.prepare('UPDATE notes SET request = ? WHERE id = ?'),
  deleteNote: db.prepare('DELETE FROM notes WHERE id = ?'),
  noteIdsOf: db.prepare('SELECT id FROM notes WHERE user_id = ?'),

  // Claude 커넥터 로그인 계정(관리 계정) ↔ 학생
  managersOf: db.prepare(`SELECT u.id, u.username, u.name, d.created_at FROM delegations d JOIN users u ON u.id = d.manager_id WHERE d.member_id = ? ORDER BY d.created_at, u.username`),
  membersOf: db.prepare(`SELECT u.id, u.username, u.name, d.created_at,
      (SELECT COUNT(*) FROM notes n WHERE n.user_id = u.id AND (n.status = 'pending' OR n.request IS NOT NULL)) AS todo_count,
      (SELECT COUNT(*) FROM notes n WHERE n.user_id = u.id) AS note_count
    FROM delegations d JOIN users u ON u.id = d.member_id WHERE d.manager_id = ? ORDER BY u.username`),
  memberByName: db.prepare(`SELECT u.id, u.username, u.name FROM delegations d JOIN users u ON u.id = d.member_id
    WHERE d.manager_id = ? AND u.username = ?`),
  addManager: db.prepare('INSERT OR IGNORE INTO delegations (member_id, manager_id, created_at) VALUES (?, ?, ?)'),
  clearManager: db.prepare('DELETE FROM delegations WHERE member_id = ?'),
  removeMember: db.prepare('DELETE FROM delegations WHERE member_id = ? AND manager_id = ?'),
};

const userOut = (u) => ({ id: u.id, username: u.username, name: u.name || '', isAdmin: !!u.is_admin });
const userCookieName = 'sn_session';

const noteOut = (n, withSummary = false) => ({
  id: n.id,
  clientId: n.client_id,
  subject: n.subject,
  title: n.title,
  date: n.date,
  imageCount: n.image_count,
  status: n.status,
  request: n.request ? JSON.parse(n.request) : null,
  version: n.version,
  hasSummary: !!(n.has_summary ?? n.summary),
  summarizedBy: n.summarized_by,
  summarizedAt: n.summarized_at,
  uploadedAt: n.uploaded_at,
  ...(withSummary ? { summary: n.summary ? JSON.parse(n.summary) : null } : {}),
});

// ---------- HTTP 도우미 ----------
function setSecurityHeaders(res) {
  res.setHeader('x-content-type-options', 'nosniff');
  res.setHeader('referrer-policy', 'same-origin');
  res.setHeader('x-frame-options', 'DENY');
  res.setHeader('content-security-policy',
    "default-src 'self'; img-src 'self' data: blob:; style-src 'self'; script-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
}

function json(res, status, obj, headers = {}) {
  const body = JSON.stringify(obj);
  res.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    'content-length': Buffer.byteLength(body),
    'cache-control': 'no-store',
    ...headers,
  });
  res.end(body);
}

function parseCookies(header = '') {
  const out = {};
  for (const part of header.split(';')) {
    const i = part.indexOf('=');
    if (i > 0) out[part.slice(0, i).trim()] = decodeURIComponent(part.slice(i + 1).trim());
  }
  return out;
}

const isHttps = (req) => req.headers['x-forwarded-proto'] === 'https';
const origin = (req) => `${isHttps(req) ? 'https' : 'http'}://${req.headers['x-forwarded-host'] || req.headers.host}`;
const clientIp = (req) => req.headers['x-real-ip'] || req.socket.remoteAddress || '';

function sessionCookie(req, token, maxAgeSec) {
  return `sn_session=${token}; Path=/; HttpOnly; SameSite=Lax; Max-Age=${maxAgeSec}${isHttps(req) ? '; Secure' : ''}`;
}

async function readRaw(req, limit) {
  const chunks = [];
  let n = 0;
  for await (const c of req) {
    n += c.length;
    if (n > limit) fail(413, '요청이 너무 큽니다');
    chunks.push(c);
  }
  return Buffer.concat(chunks);
}

async function readJson(req, limit = 64 * 1024) {
  const raw = await readRaw(req, limit);
  if (!raw.length) return {};
  try {
    const v = JSON.parse(raw.toString('utf8'));
    return v && typeof v === 'object' ? v : {};
  } catch {
    fail(400, 'JSON 형식이 아닙니다');
  }
}

const clean = (v, max = 300) => (typeof v === 'string' ? v.replace(/[\x00-\x1f\x7f]/g, ' ').trim().slice(0, max) : '');

// ---------- 인증 ----------
function getAuth(req) {
  let raw = null;
  let via = null;
  const h = req.headers.authorization;
  if (h && /^Bearer\s+/i.test(h)) {
    raw = h.replace(/^Bearer\s+/i, '').trim();
    via = 'bearer';
  } else {
    const c = parseCookies(req.headers.cookie).sn_session;
    if (c) { raw = c; via = 'cookie'; }
  }
  if (!raw) return null;
  const row = q.tokenByHash.get(hashToken(raw));
  // 커넥터(oauth)·API 토큰은 /mcp 전용
  if (!row || row.kind !== 'session') return null;
  const t = now();
  if (row.expires_at && row.expires_at < t) {
    q.deleteToken.run(row.token_id);
    return null;
  }
  if (!row.last_used || t - row.last_used > 60_000) q.touchToken.run(t, row.token_id);
  return { user: userOut(row), tokenId: row.token_id, kind: row.kind, via };
}

function requireAuth(req) {
  const auth = getAuth(req);
  if (!auth) fail(401, '로그인이 필요합니다');
  // 쿠키로 들어온 변경 요청은 같은 사이트의 스크립트만 보낼 수 있는 헤더를 요구한다 (CSRF 방지)
  if (auth.via === 'cookie' && !['GET', 'HEAD'].includes(req.method) && req.headers['x-requested-with'] !== 'sn') {
    fail(403, '허용되지 않은 요청입니다');
  }
  return auth;
}

function requireAdmin(req) {
  const auth = requireAuth(req);
  if (!auth.user.isAdmin) fail(403, '관리자만 할 수 있습니다');
  return auth;
}

// 로그인 실패 제한: IP 당 15분에 10번
const loginFails = new Map();
const FAIL_LIMIT = 10;
const FAIL_WINDOW = 15 * 60 * 1000;
const DUMMY_HASH = hashPassword(crypto.randomBytes(16).toString('hex'));

function checkLogin(req, username, password) {
  const ip = clientIp(req);
  const f = loginFails.get(ip);
  if (f && f.count >= FAIL_LIMIT && f.until > Date.now()) fail(429, '로그인 시도가 너무 많습니다. 15분 뒤에 다시 시도하세요');
  const u = username ? q.userByName.get(username) : null;
  const ok = verifyPassword(password, u ? u.pw : DUMMY_HASH) && !!u;
  if (!ok) {
    const cur = f && f.until > Date.now() ? f : { count: 0 };
    loginFails.set(ip, { count: cur.count + 1, until: Date.now() + FAIL_WINDOW });
    fail(401, '아이디 또는 비밀번호가 맞지 않습니다');
  }
  loginFails.delete(ip);
  return u;
}

function issueSession(req, u, body = {}) {
  const token = newToken('sns');
  const client = clean(body.client, 20) || 'web';
  const device = clean(body.device || req.headers['user-agent'] || '', 80);
  q.insertToken.run(hashToken(token), u.id, 'session', `${client} ${device}`.trim(), now(), now() + SESSION_MS);
  return token;
}

function startSession(req, res, u, status, body) {
  const token = issueSession(req, u, body);
  json(res, status, { token, user: userOut(u) }, { 'set-cookie': sessionCookie(req, token, SESSION_MS / 1000) });
}

// ---------- Begent SSO ----------
// SSO 사용자(sub) → 로컬 사용자. 처음이면 만든다. (SSO 전환 때 로컬 회원이 0명이라 기존 계정 연결 화면은 두지 않음)
// 관리자: 관리자가 한 명도 없을 때 처음 들어온 사람. 그 뒤로는 기존 관리자가 지정한다
function ssoUser(claims) {
  const u = q.userBySub.get(claims.sub);
  const name = clean(claims.name || '', MAX_NAME);
  if (u) {
    if (name && name !== u.name) q.setName.run(name, u.id);
    return q.userById.get(u.id);
  }
  const base = (String(claims.preferred_username || '').replace(/[^A-Za-z0-9._-]/g, '').slice(0, 28)) || `user${claims.sub.slice(0, 6)}`;
  let username = base;
  for (let i = 2; q.userByName.get(username); i++) username = `${base}_${i}`;
  const admin = q.adminCount.get().n === 0 ? 1 : 0;
  const id = Number(q.insertSsoUser.run(username, admin, now(), name, claims.sub).lastInsertRowid);
  return q.userById.get(id);
}

const txCookie = (req, value, maxAge) =>
  `sso_tx=${value}; Path=/auth/sso; HttpOnly; SameSite=Lax; Max-Age=${maxAge}${isHttps(req) ? '; Secure' : ''}`;

function ssoStart(req, res, url) {
  const { url: to, txCookie: tx } = sso.startLogin({ redirectUri: SSO_REDIRECT, returnTo: url.searchParams.get('return') || '/' });
  res.writeHead(302, { location: to, 'set-cookie': txCookie(req, tx, 600), 'cache-control': 'no-store' });
  res.end();
}

function htmlPage(res, status, title, body) {
  res.writeHead(status, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' });
  res.end(`<!doctype html><html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${title} · 스터디노트</title><link rel="stylesheet" href="/style.css"></head>
<body class="oauth-page"><main class="oauth-box"><div class="oauth-brand"><img src="/icon.svg" alt=""><span>스터디노트</span></div>${body}</main></body></html>`);
}
const escHtml = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

async function ssoCallback(req, res, url) {
  try {
    const { claims, returnTo } = await sso.finishLogin({
      query: Object.fromEntries(url.searchParams), txCookie: parseCookies(req.headers.cookie).sso_tx, redirectUri: SSO_REDIRECT,
    });
    const u = ssoUser(claims);
    const token = issueSession(req, u, { client: 'web' });
    res.writeHead(302, {
      location: returnTo,
      'set-cookie': [sessionCookie(req, token, SESSION_MS / 1000), txCookie(req, '', 0)],
      'cache-control': 'no-store',
    });
    res.end();
  } catch (e) {
    htmlPage(res, 400, '로그인 실패', `<h1>로그인하지 못했습니다</h1><p class="error">${escHtml(e.message)}</p><p><a class="btn primary" href="/auth/sso/start">다시 시도</a></p>`);
  }
}

// 모바일 앱: 앱이 Custom Tab 으로 받은 code 를 서버가 client_secret 으로 교환하고 앱 세션 토큰을 준다
async function ssoExchange(req, res) {
  const body = await readJson(req);
  const redirectUri = String(body.redirect_uri || '');
  if (!APP_REDIRECTS.includes(redirectUri)) fail(400, 'redirect_uri 가 올바르지 않습니다');
  if (!body.code || !body.code_verifier) fail(400, 'code 와 code_verifier 가 필요합니다');
  let claims;
  try {
    const tokens = await sso.exchangeCode({ code: String(body.code), redirectUri, codeVerifier: String(body.code_verifier) });
    claims = await sso.verifyIdToken(tokens.id_token);
  } catch (e) {
    fail(401, e.message);
  }
  const u = ssoUser(claims);
  json(res, 200, { token: issueSession(req, u, { client: clean(body.client, 20) || 'android', device: body.device }), user: userOut(u) });
}

// SSO 웹훅: 탈퇴·정보 수정·통합 로그아웃
async function ssoWebhook(req, res) {
  const raw = (await readRaw(req, 256 * 1024)).toString('utf8');
  let ev;
  try { ev = sso.verifyWebhook(raw, req.headers['x-sso-signature']); } catch { res.writeHead(401); return res.end(); }
  const u = ev?.data?.sub ? q.userBySub.get(ev.data.sub) : null;
  if (u) {
    if (ev.type === 'user.deleted') {
      // Begent 계정을 지우면 이 앱의 계정·노트·Claude 연결도 모두 지운다
      const ids = q.noteIdsOf.all(u.id).map((r) => r.id);
      q.deleteUser.run(u.id);
      for (const id of ids) await removeNoteFiles(id);
    } else if (ev.type === 'user.updated') {
      if (typeof ev.data.name === 'string') q.setName.run(clean(ev.data.name, MAX_NAME), u.id);
    } else if (ev.type === 'user.logout') {
      q.deleteSessions.run(u.id);   // 웹·앱 로그인만 끊는다. Claude 연결(커넥터)은 그대로
    }
  }
  res.writeHead(200);
  res.end();
}

// ---------- 계정 ----------
// 아이디·비밀번호 로그인은 막았다 (Begent 계정으로 로그인). SSO 전에 만든 관리자 계정의 비상용으로만 남긴다
async function login(req, res) {
  const body = await readJson(req);
  const u = checkLogin(req, clean(body.username, 64), typeof body.password === 'string' ? body.password : '');
  if (!u.is_admin) fail(403, 'Begent 계정으로 로그인하세요');
  startSession(req, res, u, 200, body);
}

// 앱 세션을 지우고, 웹은 redirect 로 SSO 로그아웃까지 한다 (앱은 무시)
async function logout(req, res) {
  const auth = getAuth(req);
  if (auth) q.deleteToken.run(auth.tokenId);
  json(res, 200, { ok: true, redirect: sso.logoutUrl(`${PUBLIC_URL}/`) }, { 'set-cookie': sessionCookie(req, '', 0) });
}

async function updateMe(req, res) {
  const auth = requireAuth(req);
  const body = await readJson(req);
  if (typeof body.name === 'string') q.setName.run(clean(body.name, MAX_NAME), auth.user.id);
  json(res, 200, { user: userOut(q.userById.get(auth.user.id)) });
}

// ---------- AI 커넥터 로그인 계정 (관리 계정, 여러 개) ----------
const MAX_MANAGERS = 10;
function delegationOut(userId) {
  const managers = q.managersOf.all(userId).map((m) => ({ id: m.id, username: m.username, name: m.name || '', since: m.created_at }));
  return {
    managers,
    manager: managers[0] || null,   // 예전 앱·화면용: 첫 번째
    members: q.membersOf.all(userId).map((u) => ({ id: u.id, username: u.username, name: u.name || '', since: u.created_at, todoCount: u.todo_count, noteCount: u.note_count })),
  };
}

function getDelegation(req, res) {
  const auth = requireAuth(req);
  json(res, 200, { user: auth.user, ...delegationOut(auth.user.id) });
}

// 학생이 관리 계정들을 정한다: 그 계정들로 연결한 AI 가 이 학생의 노트를 읽고 정리를 저장할 수 있게 된다.
// PUT /api/me/managers { usernames: [...] } 는 목록을 통째로 바꾼다 (빈 목록 = 내 계정으로만).
// PUT /api/me/manager { username } 은 예전 앱용: 쉼표로 여러 개도 받는다
async function setManagers(req, res) {
  const auth = requireAuth(req);
  const body = await readJson(req);
  const raw = Array.isArray(body.usernames) ? body.usernames : String(body.username ?? '').split(/[,\s]+/);
  const names = [...new Set(raw.map((x) => clean(String(x), 64)).filter(Boolean).map((x) => x.toLowerCase()))];
  if (names.length > MAX_MANAGERS) fail(400, `관리 계정은 ${MAX_MANAGERS}개까지 정할 수 있습니다`);
  const users = names.map((name) => {
    const m = q.userByName.get(name);
    if (!m) fail(404, `'${name}' 계정이 스터디노트 서버에 없습니다. 그 계정으로 한 번 로그인(앱 또는 웹)해야 지정할 수 있습니다`);
    if (m.id === auth.user.id) fail(400, '자기 자신은 지정할 필요가 없습니다 (비워 두면 내 계정으로 연결합니다)');
    return m;
  });
  db.exec('BEGIN');
  try {
    q.clearManager.run(auth.user.id);
    users.forEach((m, i) => q.addManager.run(auth.user.id, m.id, now() + i));
    db.exec('COMMIT');
  } catch (e) { db.exec('ROLLBACK'); throw e; }
  json(res, 200, { user: auth.user, ...delegationOut(auth.user.id) });
}

function clearManager(req, res) {
  const auth = requireAuth(req);
  q.clearManager.run(auth.user.id);
  json(res, 200, { user: auth.user, ...delegationOut(auth.user.id) });
}

// 관리 계정이 학생을 목록에서 뺀다 (그 학생의 노트에 더는 접근하지 않음)
function removeMember(req, res, id) {
  const auth = requireAuth(req);
  if (!q.removeMember.run(Number(id), auth.user.id).changes) fail(404, '관리하는 계정이 아닙니다');
  json(res, 200, { user: auth.user, ...delegationOut(auth.user.id) });
}

async function removeNoteFiles(id) { await fsp.rm(noteDir(id), { recursive: true, force: true }); }

// 이 앱에서 내 데이터 삭제: 아이디를 다시 적어 확인한 뒤 이 서버의 계정과 노트를 모두 지운다
// (Begent 계정 자체의 탈퇴는 SSO 의 /account/delete)
async function deleteMe(req, res) {
  const auth = requireAuth(req);
  const body = await readJson(req);
  const u = q.userById.get(auth.user.id);
  if (String(body.confirm || '') !== u.username) fail(400, '확인용 아이디가 맞지 않습니다');
  if (u.is_admin && q.adminCount.get().n <= 1 && q.userCount.get().n > 1) fail(400, '마지막 관리자는 탈퇴할 수 없습니다. 다른 관리자를 먼저 지정하세요');
  const ids = q.noteIdsOf.all(u.id).map((r) => r.id);
  q.deleteUser.run(u.id);
  for (const id of ids) await removeNoteFiles(id);
  json(res, 200, { ok: true }, { 'set-cookie': sessionCookie(req, '', 0) });
}

// ---------- 관리자: 사용자 관리 ----------
function listUsers(req, res) {
  requireAdmin(req);
  json(res, 200, {
    users: q.users.all().map((u) => ({ ...userOut(u), createdAt: u.created_at, lastSeen: u.last_seen, noteCount: u.note_count, doneCount: u.done_count })),
  });
}

async function patchUser(req, res, id) {
  const auth = requireAdmin(req);
  const u = q.userById.get(Number(id));
  if (!u) fail(404, '계정이 없습니다');
  const body = await readJson(req);
  if (body.isAdmin !== undefined) {
    const want = body.isAdmin ? 1 : 0;
    if (!want && u.id === auth.user.id) fail(400, '자기 자신의 관리자 권한은 해제할 수 없습니다');
    if (!want && u.is_admin && q.adminCount.get().n <= 1) fail(400, '마지막 관리자는 해제할 수 없습니다');
    q.setAdmin.run(want, u.id);
  }
  json(res, 200, { user: userOut(q.userById.get(u.id)) });
}

async function deleteUser(req, res, id) {
  const auth = requireAdmin(req);
  const u = q.userById.get(Number(id));
  if (!u) fail(404, '계정이 없습니다');
  if (u.id === auth.user.id) fail(400, '자기 자신은 여기서 삭제할 수 없습니다');
  const ids = q.noteIdsOf.all(u.id).map((r) => r.id);
  q.deleteUser.run(u.id);
  for (const nid of ids) await removeNoteFiles(nid);
  json(res, 200, { ok: true, deletedNotes: ids.length });
}

// ---------- API 토큰 (Claude Code·Claude Desktop 등에서 /mcp 에 헤더로 쓸 때) ----------
function listTokens(req, res) {
  const auth = requireAuth(req);
  json(res, 200, {
    tokens: q.apiTokens.all(auth.user.id).map((t) => ({ id: t.id, name: t.name, createdAt: t.created_at, lastUsed: t.last_used })),
    sessions: q.sessionsOf.all(auth.user.id).map((t) => ({ id: t.id, name: t.name, createdAt: t.created_at, lastUsed: t.last_used, current: t.id === auth.tokenId })),
  });
}

async function createApiToken(req, res) {
  const auth = requireAuth(req);
  const body = await readJson(req);
  const name = clean(body.name, 60) || 'Claude Code';
  const token = newToken('snt');
  const id = Number(q.insertToken.run(hashToken(token), auth.user.id, 'api', name, now(), null).lastInsertRowid);
  json(res, 201, { id, name, token });
}

function deleteApiToken(req, res, id) {
  const auth = requireAuth(req);
  const r = q.deleteApiToken.run(Number(id), auth.user.id);
  if (!r.changes) fail(404, '토큰이 없습니다');
  json(res, 200, { ok: true });
}

// ---------- 노트 ----------
function noteFor(auth, clientId) {
  if (!CLIENT_ID_RE.test(clientId)) fail(400, '노트 번호가 올바르지 않습니다');
  const n = q.noteByClient.get(auth.user.id, clientId);
  if (!n) fail(404, '노트가 없습니다');
  return n;
}

/**
 * 노트 올리기 (같은 clientId 면 바꿈).
 * body: { subject, title, date, parts: [{t:'text', text} | {t:'image', mime:'image/png'|'image/jpeg', data:base64}] }
 * 내용이 그대로면 정리 상태를 두고, 바뀌었으면 '정리 대기' 로 돌린다 (기존 정리는 다시 정리될 때까지 남는다).
 */
async function putNote(req, res, clientId) {
  const auth = requireAuth(req);
  if (!CLIENT_ID_RE.test(clientId)) fail(400, '노트 번호가 올바르지 않습니다');
  const raw = await readRaw(req, MAX_NOTE);
  let body;
  try { body = JSON.parse(raw.toString('utf8')); } catch { fail(400, 'JSON 형식이 아닙니다'); }
  const parts = Array.isArray(body?.parts) ? body.parts : [];
  if (!parts.length) fail(400, '올릴 내용이 없습니다');
  if (parts.length > 2000) fail(400, '조각이 너무 많습니다');
  const hash = crypto.createHash('sha256').update(raw).digest('hex');
  const subject = clean(body.subject, 100);
  const title = clean(body.title, 200);
  const date = /^\d{4}-\d{2}-\d{2}$/.test(body.date) ? body.date : new Date().toISOString().slice(0, 10);

  const old = q.noteByClient.get(auth.user.id, clientId);
  if (old && old.hash === hash) return json(res, 200, { note: noteOut(old), unchanged: true });

  // 새 파일을 임시 폴더에 쓴 뒤 바꿔 끼운다
  const tmp = path.join(DATA, 'tmp', `n${auth.user.id}_${crypto.randomBytes(6).toString('hex')}`);
  await fsp.mkdir(tmp, { recursive: true });
  const manifest = [];
  let images = 0;
  try {
    for (const p of parts) {
      if (p?.t === 'text') {
        const t = typeof p.text === 'string' ? p.text.slice(0, 400_000) : '';
        if (t) manifest.push({ t: 'text', text: t });
      } else if (p?.t === 'image') {
        const ext = IMAGE_EXT[p.mime];
        if (!ext || typeof p.data !== 'string') fail(400, '이미지는 PNG 또는 JPEG(base64) 여야 합니다');
        const buf = Buffer.from(p.data, 'base64');
        const sig = ext === 'png' ? buf.subarray(0, 4).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47])) : buf[0] === 0xff && buf[1] === 0xd8;
        if (!sig) fail(400, '이미지 형식이 맞지 않습니다');
        const file = `${images}.${ext}`;
        await fsp.writeFile(path.join(tmp, file), buf);
        manifest.push({ t: 'image', file, mime: p.mime });
        images++;
      }
    }
    let id;
    db.exec('BEGIN');
    try {
      if (old) {
        id = old.id;
        q.updateNote.run(subject, title, date, JSON.stringify(manifest), images, hash, 'pending', now(), id);
      } else {
        id = Number(q.insertNote.run(auth.user.id, clientId, subject, title, date, JSON.stringify(manifest), images, hash, now(), now()).lastInsertRowid);
      }
      db.exec('COMMIT');
    } catch (e) {
      db.exec('ROLLBACK');
      throw e;
    }
    await removeNoteFiles(id);
    await fsp.rename(tmp, noteDir(id));
    json(res, old ? 200 : 201, { note: noteOut(q.noteById.get(id, auth.user.id)) });
  } finally {
    await fsp.rm(tmp, { recursive: true, force: true });
  }
}

function listNotes(req, res) {
  const auth = requireAuth(req);
  json(res, 200, { notes: q.notesOf.all(auth.user.id).map((n) => noteOut(n)) });
}

function getNote(req, res, clientId) {
  const auth = requireAuth(req);
  const n = noteFor(auth, clientId);
  const parts = JSON.parse(n.parts).map((p) => (p.t === 'image' ? { t: 'image', url: `/api/notes/${encodeURIComponent(n.client_id)}/files/${p.file}` } : p));
  json(res, 200, { note: { ...noteOut(n, true), parts } });
}

async function sendNoteFile(req, res, clientId, file) {
  const auth = requireAuth(req);
  const n = noteFor(auth, clientId);
  const f = path.join(noteDir(n.id), path.basename(file));
  if (!fs.existsSync(f)) fail(404, '파일이 없습니다');
  const data = await fsp.readFile(f);
  res.writeHead(200, { 'content-type': MIME[path.extname(f)] || 'application/octet-stream', 'content-length': data.length, 'cache-control': 'private, max-age=3600' });
  res.end(data);
}

// 앱의 "문제 더 만들기" 같은 추가 요청. Claude 가 list_notes 에서 보고 처리한다
async function putRequest(req, res, clientId) {
  const auth = requireAuth(req);
  const n = noteFor(auth, clientId);
  const body = await readJson(req);
  if (body.kind !== 'more_quiz') fail(400, '알 수 없는 요청입니다');
  if (!n.summary) fail(400, '먼저 정리가 있어야 합니다');
  const r = { kind: 'more_quiz', count: Math.min(20, Math.max(1, Math.trunc(Number(body.count) || 5))), difficulty: ['쉬움', '보통', '어려움'].includes(body.difficulty) ? body.difficulty : '보통', at: now() };
  q.setRequest.run(JSON.stringify(r), n.id);
  json(res, 200, { note: noteOut(q.noteById.get(n.id, auth.user.id)) });
}

async function deleteNote(req, res, clientId) {
  const auth = requireAuth(req);
  const n = noteFor(auth, clientId);
  q.deleteNote.run(n.id);
  await removeNoteFiles(n.id);
  json(res, 200, { ok: true });
}

// ---------- Claude 연결 (OAuth + MCP) ----------
const oauth = oauthRoutes({ json, fail, clean, clientIp, origin, getAuth, checkLogin });
const mcp = mcpRoutes({ json, oauth, q, push });

// ---------- 라우팅 ----------
const NOTE = '([A-Za-z0-9._-]{1,80})';
const routes = [
  ['GET', /^\/api\/health$/, (req, res) => json(res, 200, { ok: true, push: push.enabled })],
  ['GET', /^\/api\/config$/, (req, res) => json(res, 200, { mcpUrl: `${PUBLIC_URL}/mcp`, ssoAccountUrl: sso.ssoAccountUrl, ssoSignupUrl: sso.ssoSignupUrl })],
  ['POST', /^\/api\/login$/, login],
  ['POST', /^\/api\/logout$/, logout],
  ['POST', /^\/api\/auth\/sso\/exchange$/, ssoExchange],
  ['POST', /^\/api\/signup$/, () => fail(410, '가입은 Begent 계정(https://sso.begentgroup.com/signup)에서 합니다')],
  ['GET', /^\/api\/me$/, (req, res) => json(res, 200, { user: requireAuth(req).user })],
  ['PATCH', /^\/api\/me$/, updateMe],
  ['POST', /^\/api\/me\/password$/, () => fail(410, '비밀번호는 Begent 계정 관리(https://sso.begentgroup.com/account)에서 바꿉니다')],
  ['POST', /^\/api\/me\/delete$/, deleteMe],
  ['GET', /^\/api\/me\/delegation$/, getDelegation],
  ['PUT', /^\/api\/me\/managers$/, setManagers],
  ['PUT', /^\/api\/me\/manager$/, setManagers],
  ['DELETE', /^\/api\/me\/manager$/, clearManager],
  ['DELETE', /^\/api\/me\/members\/(\d+)$/, (req, res, url, id) => removeMember(req, res, id)],
  ['GET', /^\/api\/users$/, listUsers],
  ['PATCH', /^\/api\/users\/(\d+)$/, (req, res, url, id) => patchUser(req, res, id)],
  ['DELETE', /^\/api\/users\/(\d+)$/, (req, res, url, id) => deleteUser(req, res, id)],
  ['GET', /^\/api\/tokens$/, listTokens],
  ['POST', /^\/api\/tokens$/, createApiToken],
  ['DELETE', /^\/api\/tokens\/(\d+)$/, (req, res, url, id) => deleteApiToken(req, res, id)],
  ['DELETE', /^\/api\/sessions\/(\d+)$/, (req, res, url, id) => {
    const auth = requireAuth(req);
    const t = q.sessionsOf.all(auth.user.id).find((x) => x.id === Number(id));
    if (!t) fail(404, '로그인 기록이 없습니다');
    q.deleteToken.run(t.id);
    json(res, 200, { ok: true });
  }],
  ['GET', /^\/api\/connections$/, (req, res) => json(res, 200, { connections: oauth.listGrants(requireAuth(req)) })],
  // 앱 설정: 연결된 AI 목록. connected 는 커넥터가 연결된 AI (내 계정 + 커넥터 로그인 계정)
  ['GET', /^\/api\/ai\/grants$/, (req, res) => {
    const auth = requireAuth(req);
    const managers = q.managersOf.all(auth.user.id).map((m) => m.id);
    json(res, 200, { grants: oauth.listGrants(auth), connected: oauth.connectedAis([auth.user.id, ...managers]) });
  }],
  // 앱 푸시(FCM) 기기 토큰: 로그인 세션에 묶는다 (로그아웃하면 함께 지워짐)
  ['POST', /^\/api\/push\/register$/, async (req, res) => {
    const auth = requireAuth(req);
    const body = await readJson(req);
    if (!push.register(auth.user.id, auth.tokenId, body.token, body.platform)) fail(400, '잘못된 푸시 토큰입니다');
    json(res, 200, { ok: true, push: push.enabled });
  }],
  ['POST', /^\/api\/push\/unregister$/, async (req, res) => {
    const auth = requireAuth(req);
    push.unregister(auth.user.id, (await readJson(req)).token);
    json(res, 200, { ok: true });
  }],
  ['DELETE', /^\/api\/connections\/(\d+)$/, (req, res, url, id) => { oauth.dropGrant(requireAuth(req), id); json(res, 200, { ok: true }); }],
  ['GET', /^\/api\/notes$/, listNotes],
  ['PUT', new RegExp(`^/api/notes/${NOTE}$`), (req, res, url, id) => putNote(req, res, id)],
  ['GET', new RegExp(`^/api/notes/${NOTE}$`), (req, res, url, id) => getNote(req, res, id)],
  ['DELETE', new RegExp(`^/api/notes/${NOTE}$`), (req, res, url, id) => deleteNote(req, res, id)],
  ['POST', new RegExp(`^/api/notes/${NOTE}/request$`), (req, res, url, id) => putRequest(req, res, id)],
  ['GET', new RegExp(`^/api/notes/${NOTE}/files/(\\d+\\.(?:png|jpg))$`), (req, res, url, id, f) => sendNoteFile(req, res, id, f)],
];

async function serveStatic(req, res, pathname) {
  const name = STATIC[pathname] || 'index.html';
  const data = await fsp.readFile(path.join(PUBLIC, name));
  res.writeHead(200, {
    'content-type': MIME[path.extname(name)] || 'application/octet-stream',
    'content-length': data.length,
    'cache-control': name === 'index.html' ? 'no-cache' : 'public, max-age=300',
  });
  res.end(req.method === 'HEAD' ? undefined : data);
}

const server = http.createServer(async (req, res) => {
  setSecurityHeaders(res);
  let url;
  try {
    url = new URL(req.url, 'http://localhost');
  } catch {
    return json(res, 400, { error: '잘못된 주소입니다' });
  }
  try {
    const method = req.method === 'HEAD' ? 'GET' : req.method;
    if (url.pathname === '/mcp') return await mcp.handle(req, res);
    if (url.pathname === '/auth/sso/start' && method === 'GET') return ssoStart(req, res, url);
    if (url.pathname === '/auth/sso/callback' && method === 'GET') return await ssoCallback(req, res, url);
    if (url.pathname === '/auth/sso/webhook' && method === 'POST') return await ssoWebhook(req, res);
    if (await oauth.handle(req, res, url)) return;
    if (url.pathname.startsWith('/api/')) {
      for (const [m, re, handler] of routes) {
        const match = url.pathname.match(re);
        if (match && m === method) return await handler(req, res, url, ...match.slice(1));
      }
      fail(404, '없는 API 입니다');
    }
    if (method !== 'GET') fail(405, '허용되지 않은 메서드입니다');
    await serveStatic(req, res, url.pathname);
  } catch (err) {
    const status = err instanceof HttpError ? err.status : 500;
    if (status === 500) console.error(new Date().toISOString(), req.method, url.pathname, err);
    if (!res.headersSent) json(res, status, { error: status === 500 ? '서버 오류가 났습니다' : err.message });
    else res.destroy();
  }
});

server.requestTimeout = 0; // 큰 노트 업로드를 끊지 않는다
server.listen(PORT, () => console.log(`studynote listening on :${PORT}, data=${DATA}`));
setInterval(() => q.purgeExpired.run(now()), 6 * 3600 * 1000).unref();
// 남은 임시 폴더 정리 (업로드 도중 끊긴 것)
setInterval(async () => {
  const dir = path.join(DATA, 'tmp');
  for (const f of await fsp.readdir(dir).catch(() => [])) {
    const st = await fsp.stat(path.join(dir, f)).catch(() => null);
    if (st && Date.now() - st.mtimeMs > 6 * 3600 * 1000) await fsp.rm(path.join(dir, f), { recursive: true, force: true });
  }
}, 3600 * 1000).unref();
