import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';

export const DATA = process.env.DATA_DIR || path.join(import.meta.dirname, '..', 'data');
for (const d of ['notes', 'tmp']) fs.mkdirSync(path.join(DATA, d), { recursive: true });

export const db = new DatabaseSync(path.join(DATA, 'studynote.sqlite'));
db.exec(`
  PRAGMA journal_mode = WAL;
  PRAGMA foreign_keys = ON;
  PRAGMA busy_timeout = 5000;
  CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY,
    username TEXT NOT NULL UNIQUE COLLATE NOCASE,
    pw TEXT NOT NULL,
    name TEXT NOT NULL DEFAULT '',
    is_admin INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL
  );
  CREATE TABLE IF NOT EXISTS tokens (
    id INTEGER PRIMARY KEY,
    hash TEXT NOT NULL UNIQUE,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind TEXT NOT NULL,            -- session(웹·앱 로그인) | api(Claude Code 등) | oauth(커넥터)
    name TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL,
    last_used INTEGER,
    expires_at INTEGER
  );
  CREATE INDEX IF NOT EXISTS tokens_user ON tokens(user_id);

  -- 앱이 올린 수업 노트 한 개 (앱의 수업 하나 = client_id 하나)
  CREATE TABLE IF NOT EXISTS notes (
    id INTEGER PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    client_id TEXT NOT NULL,           -- 기기 설치 번호 + 수업 번호
    subject TEXT NOT NULL DEFAULT '',
    title TEXT NOT NULL DEFAULT '',
    date TEXT NOT NULL DEFAULT '',     -- YYYY-MM-DD
    parts TEXT NOT NULL DEFAULT '[]',  -- JSON: [{t:'text',text}|{t:'image',file,mime}]
    image_count INTEGER NOT NULL DEFAULT 0,
    hash TEXT NOT NULL DEFAULT '',     -- 올린 내용의 sha256 (같은 내용을 다시 올리면 정리 상태를 그대로 둔다)
    status TEXT NOT NULL DEFAULT 'pending',   -- pending(정리 대기) | done
    request TEXT,                      -- 추가 요청 JSON (예: 문제 더 만들기)
    summary TEXT,                      -- 정리 결과 JSON (앱의 AI 정리와 같은 형식)
    version INTEGER NOT NULL DEFAULT 0,       -- 정리가 바뀔 때마다 1씩 (앱이 새 결과를 알아보는 데 씀)
    summarized_by TEXT NOT NULL DEFAULT '',
    summarized_at INTEGER,
    uploaded_at INTEGER NOT NULL,
    created_at INTEGER NOT NULL,
    UNIQUE (user_id, client_id)
  );
  CREATE INDEX IF NOT EXISTS notes_user_status ON notes(user_id, status);
`);

// Begent SSO: SSO 사용자 ID(sub) ↔ 로컬 사용자. SSO 로 만든 사용자의 pw 는 '!sso' (로컬 로그인 불가)
if (!db.prepare('PRAGMA table_info(users)').all().some((c) => c.name === 'sso_sub')) {
  db.exec('ALTER TABLE users ADD COLUMN sso_sub TEXT');
}
db.exec('CREATE UNIQUE INDEX IF NOT EXISTS users_sso_sub ON users(sso_sub) WHERE sso_sub IS NOT NULL');

// AI 커넥터 로그인 계정(관리 계정): 학생(member)이 정한 관리 계정(manager)으로 연결한 AI(Claude·ChatGPT·Gemini)가
// MCP 도구에 학생 ID 를 넘겨 그 학생의 노트를 읽고 정리를 저장할 수 있다. 학생이 정하고 학생이 해제한다 (관리 계정도 해제 가능).
// 학생 한 명이 관리 계정을 여러 개(학원·집 등, 최대 10개) 정할 수 있다 (풀고의 user_connectors 와 같은 방식)
db.exec(`
  CREATE TABLE IF NOT EXISTS delegations (
    member_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    manager_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (member_id, manager_id)
  );
`);
// 예전 표(학생당 관리 계정 하나: member_id 만 기본 키)를 여러 개 되는 표로 옮긴다
if (!db.prepare('PRAGMA table_info(delegations)').all().some((c) => c.name === 'manager_id' && c.pk > 0)) {
  db.exec(`BEGIN;
    CREATE TABLE delegations_new (
      member_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      manager_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      created_at INTEGER NOT NULL,
      PRIMARY KEY (member_id, manager_id)
    );
    INSERT INTO delegations_new (member_id, manager_id, created_at) SELECT member_id, manager_id, created_at FROM delegations;
    DROP TABLE delegations;
    ALTER TABLE delegations_new RENAME TO delegations;
    COMMIT;`);
}
db.exec('CREATE INDEX IF NOT EXISTS delegations_manager ON delegations(manager_id)');

export const now = () => Date.now();

export function hashPassword(pw) {
  const salt = crypto.randomBytes(16);
  const key = crypto.scryptSync(pw, salt, 64, { N: 16384, r: 8, p: 1 });
  return `scrypt$${salt.toString('base64')}$${key.toString('base64')}`;
}

export function verifyPassword(pw, stored) {
  const [alg, salt, key] = String(stored).split('$');
  if (alg !== 'scrypt' || !salt || !key) return false;
  const want = Buffer.from(key, 'base64');
  const got = crypto.scryptSync(pw, Buffer.from(salt, 'base64'), want.length, { N: 16384, r: 8, p: 1 });
  return crypto.timingSafeEqual(want, got);
}

export const newToken = (prefix) => `${prefix}_${crypto.randomBytes(32).toString('base64url')}`;
export const hashToken = (t) => crypto.createHash('sha256').update(t).digest('hex');

export const USERNAME_RE = /^[A-Za-z0-9._-]{2,32}$/;
export const MIN_PASSWORD = 8;
export const MAX_NAME = 40;

export const noteDir = (id) => path.join(DATA, 'notes', String(id));
