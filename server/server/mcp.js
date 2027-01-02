// 원격 MCP 서버 (Streamable HTTP, JSON 응답). Claude·ChatGPT·Gemini 의 커스텀 커넥터가
// 앱이 올린 수업 노트(필기 이미지·칠판 사진·교재 표기·녹음 전사)를 읽고, 정리 결과를 저장한다.
// 앱은 저장된 정리를 가져가 "AI 정리" 화면에 보여 준다.
import fs from 'node:fs';
import path from 'node:path';
import { noteDir } from './db.js';

const PROTOCOLS = ['2025-11-25', '2025-06-18', '2025-03-26', '2024-11-05'];
const VERSION = '1.0.0';
const DEFAULT_IMAGES = 8;
const MAX_IMAGES = 16;

// 앱의 API 키 방식(ClaudeService.SYSTEM_PROMPT / LECTURE_INSTRUCTION)과 같은 기준으로 정리하게 한다
const GUIDE = `정리 기준 (앱의 API 키 방식과 같음):
- 입력: 학생이 태블릿에 쓴 필기 페이지 이미지(키보드 텍스트 위 펜 첨삭 포함), 칠판 사진, 교재(ebook)에 펜으로 표기한 부분(원문 + 표기 모습), 수업 녹음 전사본(타임스탬프).
- 각 필기·사진에 적힌 녹음 시간대로 같은 시간대의 설명과 필기를 연결하세요. 전사본의 인식 오류는 필기·칠판·문맥으로 바로잡으세요.
- 교재 표기는 학생이 중요하다고 여긴 부분입니다. 녹음·필기의 같은 내용과 연결하고 정리에서 강조하세요.
- 읽을 수 없거나 불확실하면 지어내지 말고 '(판독 불가)' 또는 '확인 필요' 라고 쓰세요.
- 모든 결과는 한국어로, 시험 공부에 바로 쓸 수 있게 명확하고 구조적으로. 수식은 LaTeX 대신 x^2, √2, ∫ 같은 일반 텍스트로.
save_summary 의 각 항목:
- title: 수업 주제 한 줄 / summary: 수업 흐름에 따른 요약 (마크다운 소제목·글머리표, 핵심 설명·예시 포함)
- keyPoints: 시험에 나올 핵심 개념 5~10개 (point 한 문장, detail 부연) / terms: 중요 용어와 정의
- pageNotes: 각 필기 페이지를 텍스트로 깔끔하게 옮기고 빠진 설명을 녹음으로 보충 (page 는 1부터)
- boardNotes: 각 칠판 사진 내용을 텍스트로 (photo 는 1부터)
- bookNotes: 교재에 표기한 부분마다 (book 교재 제목, quote 표기한 원문 구절, note 뜻과 수업에서 다룬 내용·펜 메모, 원서면 한국어 해석). 없으면 빈 배열
- flashcards: 복습 카드 8~15장 (front 질문, back 답)
- quiz: 객관식(choices 4개, answerIndex 0부터)과 단답형(choices 빈 배열, answerIndex -1)을 섞어 6~10문제, explanation 해설 포함
- reviewTips: 복습 순서와 방법 (오늘/3일 후/1주 후) / unclearParts: 선생님께 확인하면 좋을 불확실한 부분`;

const INSTRUCTIONS = `스터디노트(studynote) 서버입니다. 학생이 태블릿 앱에서 올린 수업 노트를 읽고 정리해 저장하면, 앱이 그 정리를 가져가 보여 줍니다.
계정: 이 커넥터에 로그인한 계정 자신의 노트와, 그 계정을 'AI 커넥터 로그인 계정'으로 지정한 학생들(관리하는 계정)의 노트를 다룰 수 있습니다.
- 사용자가 자기 스터디노트 ID 를 알려 주며 요청하면 (예: "ID kim 의 노트 정리해 줘") 모든 도구에 user="kim" 을 넘기세요.
- ID 를 말하지 않으면 user 를 비웁니다 (로그인한 계정 자신). list_users 로 관리하는 계정과 각자의 대기 노트 수를 볼 수 있습니다.
- 관리하지 않는 ID 는 거절됩니다. 그 학생이 앱 설정에서 이 계정을 'AI 커넥터 로그인 계정'으로 적어야 합니다.
작업 순서:
1. list_notes 로 정리를 기다리는 노트(기본)를 찾습니다.
2. get_note 로 노트 자료를 모두 받습니다. 이미지가 많으면 여러 번에 나눠 오니, 안내하는 from 으로 끝까지 받으세요.
3. 자료 전체를 보고 정리를 만든 뒤 save_summary 로 저장합니다. 노트가 여러 개면 하나씩 차례로 합니다.
4. "문제 더 만들기" 요청이 있는 노트는 get_summary 로 기존 정리·문제를 보고 add_quiz 로 새 문제만 더합니다.
사용자에게는 무엇을 정리했는지 짧게 알려 주세요. 정리 내용 전체를 대화에 다시 쓸 필요는 없습니다 (앱에서 보입니다).

${GUIDE}`;

const int = (v, d) => (Number.isFinite(Number(v)) ? Math.trunc(Number(v)) : d);
const fmtTime = (ms) => (ms ? new Date(ms + 9 * 3600 * 1000).toISOString().slice(0, 16).replace('T', ' ') : '');

// 모든 도구 공통: 노트 주인 (관리하는 학생의 ID). 비우면 로그인한 계정
const USER_PROP = {
  user: {
    type: 'string',
    description: '노트 주인의 스터디노트 ID. 사용자가 자기 ID 를 알려 주며 요청했으면 그 ID, 아니면 비움 (커넥터에 로그인한 계정)',
  },
};

// ---------- save_summary / add_quiz 입력 스키마 (앱의 Schemas.lecture 와 같은 모양) ----------
const str = { type: 'string' };
const quizItem = {
  type: 'object',
  properties: {
    type: { type: 'string', enum: ['multiple_choice', 'short_answer'] },
    question: str,
    choices: { type: 'array', items: str, description: '객관식 보기 4개. 단답형은 빈 배열' },
    answerIndex: { type: 'integer', description: '객관식 정답 번호(0부터). 단답형은 -1' },
    answer: { type: 'string', description: '정답 (단답형 답 또는 객관식 정답 보기 글)' },
    explanation: str,
    difficulty: { type: 'string', enum: ['쉬움', '보통', '어려움'] },
  },
  required: ['type', 'question', 'answer', 'explanation'],
};
const arr = (items) => ({ type: 'array', items });
const obj = (props, required = Object.keys(props)) => ({ type: 'object', properties: props, required });

const SUMMARY_PROPS = {
  title: { type: 'string', description: '수업 주제 한 줄' },
  summary: { type: 'string', description: '수업 흐름에 따른 요약 (마크다운)' },
  keyPoints: arr(obj({ point: str, detail: str })),
  terms: arr(obj({ term: str, definition: str })),
  pageNotes: arr(obj({ page: { type: 'integer' }, text: str })),
  boardNotes: arr(obj({ photo: { type: 'integer' }, text: str })),
  bookNotes: arr(obj({ book: str, quote: str, note: str })),
  flashcards: arr(obj({ front: str, back: str })),
  quiz: arr(quizItem),
  reviewTips: { type: 'string', description: '복습 순서와 방법 (마크다운)' },
  unclearParts: arr(str),
};

class ToolError extends Error {}
const err = (m) => { throw new ToolError(m); };

const text = (v, max = 20000) => (typeof v === 'string' ? v.slice(0, max) : v == null ? '' : String(v).slice(0, max));
const list = (v, max = 200) => (Array.isArray(v) ? v.slice(0, max) : []);

function normQuiz(items) {
  return list(items, 100).filter((x) => x && typeof x === 'object' && text(x.question).trim()).map((x) => {
    const choices = list(x.choices, 8).map((c) => text(c, 500));
    const mc = x.type === 'multiple_choice' && choices.length >= 2;
    const ai = int(x.answerIndex, -1);
    return {
      type: mc ? 'multiple_choice' : 'short_answer',
      question: text(x.question, 2000),
      choices: mc ? choices : [],
      answerIndex: mc && ai >= 0 && ai < choices.length ? ai : -1,
      answer: text(x.answer, 2000) || (mc && ai >= 0 ? choices[ai] || '' : ''),
      explanation: text(x.explanation, 4000),
      difficulty: ['쉬움', '보통', '어려움'].includes(x.difficulty) ? x.difficulty : '보통',
    };
  });
}

function normSummary(a) {
  const s = {
    title: text(a.title, 200).trim(),
    summary: text(a.summary, 100000).trim(),
    keyPoints: list(a.keyPoints).map((x) => ({ point: text(x?.point, 1000), detail: text(x?.detail, 4000) })).filter((x) => x.point),
    terms: list(a.terms).map((x) => ({ term: text(x?.term, 200), definition: text(x?.definition, 4000) })).filter((x) => x.term),
    pageNotes: list(a.pageNotes, 500).map((x) => ({ page: int(x?.page, 0), text: text(x?.text, 30000) })).filter((x) => x.page > 0),
    boardNotes: list(a.boardNotes, 500).map((x) => ({ photo: int(x?.photo, 0), text: text(x?.text, 30000) })).filter((x) => x.photo > 0),
    bookNotes: list(a.bookNotes, 300).map((x) => ({ book: text(x?.book, 300), quote: text(x?.quote, 2000), note: text(x?.note, 6000) })).filter((x) => x.quote || x.note),
    flashcards: list(a.flashcards).map((x) => ({ front: text(x?.front, 2000), back: text(x?.back, 4000) })).filter((x) => x.front && x.back),
    quiz: normQuiz(a.quiz),
    reviewTips: text(a.reviewTips, 20000),
    unclearParts: list(a.unclearParts).map((x) => text(x, 2000)).filter(Boolean),
  };
  if (!s.summary) err('summary(요약)가 비어 있습니다.');
  if (!s.title) err('title(수업 주제)이 비어 있습니다.');
  return s;
}

export function mcpRoutes(ctx) {
  const { json, oauth, q, push } = ctx;
  // AI 가 저장하면 노트 주인의 앱에 푸시 → 앱이 바로 가져오고 알림을 띄운다 (기다리지 않음)
  const notify = (n, kind, by) => { push?.send(n.user_id, { type: kind, note: n.client_id, subject: n.subject, title: n.title, by }); };

  // 노트 주인: user 가 비었거나 자신이면 로그인한 계정, 아니면 이 계정을 관리 계정으로 지정한 학생
  function ownerOf(auth, user) {
    const name = text(user, 64).trim();
    if (!name || name.toLowerCase() === auth.user.username.toLowerCase()) return { ...auth.user, self: true };
    const m = q.memberByName.get(auth.user.id, name);
    if (!m) {
      err(`'${name}' 은(는) 이 커넥터 계정(${auth.user.username})이 관리하는 계정이 아닙니다. ` +
        `그 학생이 스터디노트 앱 설정의 'AI 커넥터 로그인 계정'에 ${auth.user.username} 을(를) 적었는지, ID 가 맞는지 확인하세요. list_users 로 관리하는 계정을 볼 수 있습니다.`);
    }
    return { id: m.id, username: m.username, name: m.name || '', self: false };
  }
  // 다음 호출 안내에 붙일 user 인자
  const ua = (o) => (o.self ? '' : `, user="${o.username}"`);
  const who = (o) => (o.self ? '' : ` (${o.name ? `${o.name}, ` : ''}ID ${o.username})`);

  function noteOf(auth, a) {
    const o = ownerOf(auth, a.user);
    const n = q.noteById.get(int(a.note_id, -1), o.id);
    if (!n) err(`${o.self ? '' : `${o.username} 의 `}노트 ${a.note_id} 을(를) 찾을 수 없습니다. list_notes${o.self ? '' : `(user="${o.username}")`} 로 번호를 확인하세요.`);
    return { n, o };
  }

  const parts = (n) => { try { return JSON.parse(n.parts); } catch { return []; } };
  const requestOf = (n) => { try { return n.request ? JSON.parse(n.request) : null; } catch { return null; } };
  const requestText = (r) => (r?.kind === 'more_quiz' ? `문제 ${r.count || 5}개 더 만들기 (난이도 ${r.difficulty || '보통'})` : r ? JSON.stringify(r) : '');
  const label = (n) => `[노트 ${n.id}] ${n.date} ${n.subject}${n.title && n.title !== n.subject ? ` · ${n.title}` : ''}`;

  // 이미지 하나와 그 앞의 글들을 한 묶음으로 나눈다. 마지막 이미지 뒤의 글(전사본 등)은 tail
  function chunks(n) {
    const out = [];
    let pending = [];
    for (const p of parts(n)) {
      if (p.t === 'image') { out.push({ texts: pending, image: p }); pending = []; } else if (p.t === 'text') pending.push(p.text);
    }
    return { chunks: out, tail: pending };
  }

  function imageBlock(n, p) {
    const file = path.join(noteDir(n.id), path.basename(String(p.file)));
    if (!fs.existsSync(file)) return { type: 'text', text: '(이미지 파일이 서버에 없습니다)' };
    return { type: 'image', data: fs.readFileSync(file).toString('base64'), mimeType: p.mime === 'image/jpeg' ? 'image/jpeg' : 'image/png' };
  }

  // ---------- 도구 ----------
  const tools = {
    list_users: {
      description: '이 커넥터 계정이 다룰 수 있는 계정: 로그인한 계정 자신과, 이 계정을 \'AI 커넥터 로그인 계정\'으로 지정한 학생들. 각자 정리를 기다리는 노트 수.',
      inputSchema: { type: 'object', properties: {} },
      annotations: { title: '계정 목록', readOnlyHint: true },
      run(auth) {
        const mine = q.notesOf.all(auth.user.id);
        const todo = mine.filter((n) => n.status === 'pending' || !!n.request).length;
        const members = q.membersOf.all(auth.user.id);
        const lines = [`- ${auth.user.username}${auth.user.name ? ` (${auth.user.name})` : ''} — 로그인한 계정 · 대기 ${todo} / 노트 ${mine.length} · user 비움`];
        for (const m of members) lines.push(`- ${m.username}${m.name ? ` (${m.name})` : ''} — 관리하는 계정 · 대기 ${m.todo_count} / 노트 ${m.note_count} · user="${m.username}"`);
        return `${lines.join('\n')}\n\n${members.length ? '학생의 노트는 list_notes(user="ID") 처럼 user 를 넘겨 다룹니다.' : '이 계정을 관리 계정으로 지정한 학생이 없습니다.'}`;
      },
    },

    list_notes: {
      description: '앱에서 올린 수업 노트 목록. 기본은 정리를 기다리는 노트(아직 정리 안 됨, 또는 다시 정리/문제 추가 요청이 있음). status=done 은 정리된 노트, all 은 전부.',
      inputSchema: {
        type: 'object',
        properties: {
          status: { type: 'string', enum: ['todo', 'done', 'all'], description: '기본 todo' },
          subject: { type: 'string', description: '과목 이름으로 거르기 (선택)' },
          limit: { type: 'integer', description: '최대 개수 (기본 30, 최대 100)' },
          ...USER_PROP,
        },
      },
      annotations: { title: '노트 목록', readOnlyHint: true },
      run(auth, a) {
        const o = ownerOf(auth, a.user);
        const status = ['todo', 'done', 'all'].includes(a.status) ? a.status : 'todo';
        const word = text(a.subject, 100).trim().toLowerCase();
        const limit = Math.min(100, Math.max(1, int(a.limit, 30)));
        let rows = q.notesOf.all(o.id).filter((n) => {
          if (word && !n.subject.toLowerCase().includes(word)) return false;
          if (status === 'todo') return n.status === 'pending' || !!n.request;
          if (status === 'done') return n.status === 'done';
          return true;
        });
        const total = rows.length;
        rows = rows.slice(0, limit);
        // 자기 노트를 볼 때, 관리하는 학생이 있으면 알려 준다
        const others = o.self ? q.membersOf.all(auth.user.id) : [];
        const otherLine = others.length
          ? `\n\n관리하는 계정 ${others.length}명: ${others.map((m) => `${m.username}(대기 ${m.todo_count})`).join(', ')} — 학생의 노트는 user="ID" 로.`
          : '';
        if (!rows.length) {
          return (status === 'todo' ? `${o.self ? '' : `${o.username} 에게 `}정리를 기다리는 노트가 없습니다. 앱에서 수업을 마치면(Wi-Fi 연결 시) 노트가 올라옵니다.` : '노트가 없습니다.') + otherLine;
        }
        const lines = rows.map((n) => {
          const r = requestOf(n);
          const st = n.status === 'pending' ? (n.summary ? '다시 정리 필요 (노트가 바뀜)' : '정리 대기') : `정리됨 (${fmtTime(n.summarized_at)})`;
          return `- ${label(n)} · 이미지 ${n.image_count}장 · ${st}${r ? ` · 요청: ${requestText(r)}` : ''} · 올린 시각 ${fmtTime(n.uploaded_at)}`;
        });
        return `${o.self ? '' : `${o.username}${who(o)} 의 `}노트 ${total}개${total > rows.length ? ` (앞의 ${rows.length}개)` : ''}\n${lines.join('\n')}\n\n자료 보기: get_note(note_id${ua(o)})${otherLine}`;
      },
    },

    get_note: {
      description: `수업 노트 자료: 수업 정보, 필기 페이지 이미지, 칠판 사진, 교재 표기 이미지와 원문, 녹음 전사본. 이미지는 한 번에 max_images 장(기본 ${DEFAULT_IMAGES})까지 오고, 남으면 이어 받을 from 을 알려 준다. 정리하기 전에 끝까지 받으세요.`,
      inputSchema: {
        type: 'object',
        properties: {
          note_id: { type: 'integer', description: '노트 번호 (list_notes 의 [노트 N])' },
          from: { type: 'integer', description: '몇 번째 이미지부터 (0부터, 기본 0)' },
          max_images: { type: 'integer', description: `이번에 받을 이미지 수 (기본 ${DEFAULT_IMAGES}, 최대 ${MAX_IMAGES})` },
          ...USER_PROP,
        },
        required: ['note_id'],
      },
      annotations: { title: '노트 자료 보기', readOnlyHint: true },
      run(auth, a) {
        const { n, o } = noteOf(auth, a);
        const { chunks: cs, tail } = chunks(n);
        const from = Math.max(0, int(a.from, 0));
        const max = Math.min(MAX_IMAGES, Math.max(1, int(a.max_images, DEFAULT_IMAGES)));
        if (from > 0 && from >= cs.length) err(`이미지 번호는 0–${Math.max(0, cs.length - 1)} 입니다.`);
        const to = Math.min(cs.length, from + max);
        const out = [];
        if (from === 0) {
          const r = requestOf(n);
          out.push({
            type: 'text',
            text: [
              `${label(n)}${who(o)}`,
              `과목: ${n.subject} / 날짜: ${n.date} / 수업 제목(학생 입력): ${n.title}`,
              `자료: 이미지 ${cs.length}장${cs.length > to ? ` — 이번에 ${from}–${to - 1}번, 나머지는 get_note(note_id=${n.id}, from=${to}${ua(o)})` : ''}`,
              n.summary ? `이 노트에는 이미 정리가 있습니다 (${fmtTime(n.summarized_at)}). ${n.status === 'pending' ? '그 뒤 노트가 바뀌어 다시 정리가 필요합니다.' : ''}` : '',
              r ? `요청: ${requestText(r)} → get_summary 로 기존 문제를 보고 add_quiz 로 추가하세요.` : '',
              '',
              'save_summary 로 저장할 정리 형식은 서버 안내(instructions)와 같습니다. 요약 기준:',
              GUIDE,
            ].filter((x, i) => x !== '' || i > 4).join('\n'),
          });
        } else {
          out.push({ type: 'text', text: `${label(n)} — 이미지 ${from}–${to - 1}번 (전체 ${cs.length}장)` });
        }
        for (let i = from; i < to; i++) {
          const c = cs[i];
          if (c.texts.length) out.push({ type: 'text', text: c.texts.join('\n') });
          out.push(imageBlock(n, c.image));
        }
        if (to >= cs.length) {
          if (tail.length) out.push({ type: 'text', text: tail.join('\n') });
          out.push({ type: 'text', text: `— 노트 ${n.id} 자료 끝. 정리를 만들어 save_summary(note_id=${n.id}${ua(o)}, …) 로 저장하세요.` });
        } else {
          out.push({ type: 'text', text: `— 이어서: get_note(note_id=${n.id}, from=${to}${ua(o)})` });
        }
        return out;
      },
    },

    save_summary: {
      description: '노트의 정리를 저장한다 (이미 있으면 바꾼다). 앱이 이 정리를 가져가 "AI 정리" 화면·복습 카드·문제로 보여 준다. 형식은 서버 안내(instructions)를 따른다.',
      inputSchema: {
        type: 'object',
        properties: { note_id: { type: 'integer', description: '노트 번호' }, ...USER_PROP, ...SUMMARY_PROPS },
        required: ['note_id', 'title', 'summary', 'keyPoints', 'flashcards', 'quiz'],
      },
      annotations: { title: '정리 저장', readOnlyHint: false, destructiveHint: false, idempotentHint: true },
      run(auth, a, meta) {
        const { n, o } = noteOf(auth, a);
        const s = normSummary(a);
        q.saveSummary.run(JSON.stringify(s), meta.clientName, Date.now(), n.id);
        notify(n, 'summary', meta.clientName);
        return `${o.self ? '' : `${o.username} 의 `}노트 ${n.id} (${n.subject}) 의 정리를 저장했습니다: 핵심 ${s.keyPoints.length}개, 용어 ${s.terms.length}개, 복습 카드 ${s.flashcards.length}장, 문제 ${s.quiz.length}개${s.bookNotes.length ? `, 교재 표기 ${s.bookNotes.length}곳` : ''}. 앱에 알렸습니다.`;
      },
    },

    get_summary: {
      description: '노트에 저장된 정리(JSON)를 본다. 정리를 고치거나 문제를 더 만들 때 기존 내용을 확인하는 데 쓴다.',
      inputSchema: { type: 'object', properties: { note_id: { type: 'integer', description: '노트 번호' }, ...USER_PROP }, required: ['note_id'] },
      annotations: { title: '정리 보기', readOnlyHint: true },
      run(auth, a) {
        const { n } = noteOf(auth, a);
        if (!n.summary) return `${label(n)} 은(는) 아직 정리가 없습니다. get_note 로 자료를 보고 save_summary 로 저장하세요.`;
        return `${label(n)} 정리 (${fmtTime(n.summarized_at)}, ${n.summarized_by || 'Claude'}):\n${JSON.stringify(JSON.parse(n.summary), null, 1)}`;
      },
    },

    add_quiz: {
      description: '이미 정리된 노트에 문제를 더한다 (기존 문제는 그대로). 앱의 "문제 더 만들기" 요청이 있으면 그 개수·난이도에 맞추고, 기존 문제와 겹치지 않게, 단순 암기보다 이해·적용을 묻는 문제를 섞는다.',
      inputSchema: {
        type: 'object',
        properties: { note_id: { type: 'integer', description: '노트 번호' }, ...USER_PROP, quiz: arr(quizItem) },
        required: ['note_id', 'quiz'],
      },
      annotations: { title: '문제 추가', readOnlyHint: false, destructiveHint: false, idempotentHint: false },
      run(auth, a, meta) {
        const { n, o } = noteOf(auth, a);
        if (!n.summary) err('먼저 save_summary 로 정리를 저장하세요.');
        const add = normQuiz(a.quiz);
        if (!add.length) err('추가할 문제가 없습니다.');
        const s = JSON.parse(n.summary);
        s.quiz = [...(s.quiz || []), ...add];
        q.addQuiz.run(JSON.stringify(s), n.id);
        notify(n, 'quiz', meta?.clientName);
        return `${o.self ? '' : `${o.username} 의 `}노트 ${n.id} 에 문제 ${add.length}개를 더했습니다 (모두 ${s.quiz.length}개). 앱에 알렸습니다.`;
      },
    },
  };

  const toolList = Object.entries(tools).map(([name, t]) => ({ name, description: t.description, inputSchema: t.inputSchema, annotations: t.annotations }));

  const PROMPTS = {
    summarize_pending: {
      title: '대기 중인 노트 정리',
      description: '스터디노트에서 정리를 기다리는 노트를 모두 정리해 저장합니다.',
      arguments: [{ name: 'user', description: '노트 주인의 스터디노트 ID (비우면 로그인한 계정)', required: false }],
      text: (args) => {
        const u = text(args?.user, 64).trim();
        return u
          ? `스터디노트에서 사용자 ID '${u}' 의 정리를 기다리는 노트를 모두 찾아서 (도구에 user="${u}" 를 넘겨), 노트마다 자료를 끝까지 보고 정리해 저장해 줘. 다 하면 어떤 노트를 정리했는지 짧게 알려 줘.`
          : '스터디노트에서 정리를 기다리는 노트를 모두 찾아서, 노트마다 자료를 끝까지 보고 정리해 저장해 줘. 다 하면 어떤 노트를 정리했는지 짧게 알려 줘.';
      },
    },
  };

  function rpc(auth, msg) {
    const { id, method, params = {} } = msg || {};
    const reply = (result) => ({ jsonrpc: '2.0', id, result });
    const error = (code, message) => ({ jsonrpc: '2.0', id: id ?? null, error: { code, message } });
    if (!msg || msg.jsonrpc !== '2.0' || typeof method !== 'string') return error(-32600, 'Invalid Request');
    if (id === undefined) return null; // 알림
    switch (method) {
      case 'initialize':
        return reply({
          protocolVersion: PROTOCOLS.includes(params.protocolVersion) ? params.protocolVersion : PROTOCOLS[1],
          capabilities: { tools: { listChanged: false }, prompts: { listChanged: false } },
          serverInfo: { name: 'studynote', title: '스터디노트', version: VERSION },
          instructions: INSTRUCTIONS,
        });
      case 'ping':
        return reply({});
      case 'tools/list':
        return reply({ tools: toolList });
      case 'tools/call': {
        const t = tools[params.name];
        if (!t) return error(-32602, `없는 도구입니다: ${params.name}`);
        try {
          const r = t.run(auth, params.arguments || {}, { clientName: auth.clientName || 'Claude' });
          return reply({ content: typeof r === 'string' ? [{ type: 'text', text: r }] : r });
        } catch (e) {
          if (!(e instanceof ToolError)) console.error(new Date().toISOString(), 'mcp', params.name, e);
          return reply({ content: [{ type: 'text', text: e instanceof ToolError ? e.message : `서버 오류가 났습니다: ${e.message}` }], isError: true });
        }
      }
      case 'prompts/list':
        return reply({ prompts: Object.entries(PROMPTS).map(([name, p]) => ({ name, title: p.title, description: p.description, arguments: p.arguments })) });
      case 'prompts/get': {
        const p = PROMPTS[params.name];
        if (!p) return error(-32602, `없는 프롬프트입니다: ${params.name}`);
        return reply({ description: p.description, messages: [{ role: 'user', content: { type: 'text', text: p.text(params.arguments || {}) } }] });
      }
      case 'resources/list': return reply({ resources: [] });
      default:
        return error(-32601, `Method not found: ${method}`);
    }
  }

  async function handle(req, res) {
    oauth.cors(res);
    if (req.method === 'OPTIONS') { res.writeHead(204); return res.end(); }
    if (req.method !== 'POST') {
      res.writeHead(405, { allow: 'POST, OPTIONS', 'content-type': 'application/json; charset=utf-8' });
      return res.end(JSON.stringify({ error: 'POST 로 보내세요' }));
    }
    const auth = oauth.mcpAuth(req);
    if (!auth) return oauth.unauthorized(req, res);
    const chunks = [];
    let n = 0;
    for await (const c of req) {
      n += c.length;
      if (n > 8 * 1024 * 1024) return json(res, 413, { jsonrpc: '2.0', id: null, error: { code: -32600, message: '요청이 너무 큽니다' } });
      chunks.push(c);
    }
    let body;
    try { body = JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch {
      return json(res, 400, { jsonrpc: '2.0', id: null, error: { code: -32700, message: 'Parse error' } });
    }
    if (Array.isArray(body)) {
      const out = body.map((m) => rpc(auth, m)).filter(Boolean);
      if (!out.length) { res.writeHead(202); return res.end(); }
      return json(res, 200, out);
    }
    const out = rpc(auth, body);
    if (!out) { res.writeHead(202); return res.end(); }
    json(res, 200, out);
  }

  return { handle };
}
