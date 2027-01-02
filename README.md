# 스터디노트 (StudyNote) — 갤럭시 탭용 수업 필기 + 녹음 + AI 복습 앱

S펜 필기와 수업 녹음을 한 화면에서 하고, 칠판 사진은 사람을 지운 채로 저장합니다.
수업이 끝나고 Wi-Fi에 연결되면 AI(Claude·ChatGPT·Gemini)가 필기·칠판·녹음을 합쳐 요약, 핵심 정리, 복습 카드, 문제를 만들어 줍니다.

소스 코드: https://github.com/dongja94/studyapp (MIT 라이선스)

## 주요 기능

| 요구사항 | 구현 |
|---|---|
| (1) 한 화면에서 필기 + 녹음 | 필기 화면 상단에 녹음 버튼/타이머/레벨미터. 화면이 꺼져도 녹음이 계속됩니다(포그라운드 서비스). 오늘 수업 노트를 열면 자동으로 녹음 시작(설정에서 끌 수 있음). |
| 키보드 입력 + 펜 첨삭 | 필기 도구의 ⌨ 버튼을 누르면 키보드로 줄노트에 텍스트를 입력합니다. 텍스트는 아래 층, 펜 필기는 위 층에 그려지므로 입력한 글에 밑줄·동그라미·메모로 첨삭할 수 있습니다. 페이지가 가득 차면 "다음 장"으로 넘기라고 알려 줍니다. AI에는 입력한 텍스트 원문과 첨삭이 그려진 이미지가 함께 전달됩니다. |
| (2) 칠판 촬영 시 사람 제외 | 사진 촬영(동영상 아님). 촬영 방식 3가지: **사람 지우기**(기본, 사진 1장 → ML Kit로 사람 영역을 찾아 주변 색으로 채움), **칠판 복원 (여러 장)**(2~8장을 0.7초 간격으로 찍어 사람이 가린 칠판 글씨까지 복원), **그대로 촬영**. 원본/결과를 비교한 뒤 저장하며, 마지막으로 고른 방식이 기억됩니다. 찍은 사진은 촬영할 때 보던 페이지에 붙어 **세로 모드에서는 페이지 아래, 가로 모드에서는 오른쪽**에 표시됩니다(눌러서 크게 보기/삭제). |
| (3) 다음 장 넘기기 + 음성과 합쳐 AI 정리 | "다음 장" 버튼, ◀ ▶ 이동, 손가락 좌우 스와이프로 페이지 이동. 모든 획에 녹음 시점이 기록되어 AI가 "이 페이지는 녹음 12:30~25:10 사이에 쓴 것"으로 필기와 설명을 연결합니다. 🎧 모드에서 필기를 누르면 그 순간의 녹음을 들려줍니다. |
| (4) 시간표 연동 | 주간 시간표 등록(시작 시간을 바꾸면 종료 시간이 50분 뒤로 자동 입력, 수업 추가 시 그 요일의 빈 시간—앞 수업 종료+10분—이 시작 시간으로 자동 입력). 수업 시간에 앱을 열면 "지금 수업 중: 수학 → 필기 + 녹음 시작". 노트는 과목·날짜별로 자동 분류됩니다. |
| (5) 요약/핵심/복습/문제 출제 | AI 정리: 요약, 핵심 개념, 용어, 페이지별 필기 판독, 칠판 판독, 교재에서 표기한 부분, 복습 계획, 선생님께 확인할 부분. 복습 카드(간격 반복 1→3→7→14→30일), 객관식/단답형 퀴즈 + 해설, "문제 더 만들기". |
| AI 연결 2가지 (Claude·ChatGPT·Gemini) | 둘 다 설정해 두고 **기능마다 한 목록에서 고릅니다** (수업 정리·문제 더 만들기·교재 질문; 고른 것은 다음에 먼저 나옴). **AI 앱 커넥터** (`ai:`, 내 구독으로, API 요금 없음): 수업을 마치면 같은 자료(필기·칠판 사진·교재 표기 이미지, 녹음 전사)를 Wi-Fi 에서 **스터디노트 서버**(studynote.begentgroup.com)에 올리고, 수업 상세의 **"AI 에 요청 보내기"** 가 요청 글을 그 AI 앱으로 공유합니다(앱이 없으면 웹, Gemini 는 복사 + 붙여넣기 안내). AI 가 커스텀 커넥터로 노트를 읽고 정리를 저장하면 **서버가 앱에 푸시(Firebase Cloud Messaging)** 를 보내고, 앱이 바로 가져와 같은 AI 정리 화면·복습 카드·문제로 보여 줍니다(앱이 화면에 없으면 "AI 정리가 도착했습니다" 알림). 푸시가 오지 않으면 홈·수업 상세 위쪽의 **갱신 버튼(⟳)** 으로 가져옵니다. 설정의 **"쓰는 AI"** 에 AI 마다 연결 방법·연결됨 표시가 있고, 서버에 커넥터가 연결된 AI 는 자동으로 켜집니다. **API 키** (`api:`): Claude·GPT·Gemini 키를 회사마다 넣고 모델을 고르면 앱이 바로 부릅니다(키는 기기 Keystore 로 암호화, 서버로 보내지 않음). **자동 정리 AI**: 수업이 끝나면 쓸 AI 를 설정에서 고르고, 수업 상세에서 다른 AI 로 다시 정리할 수 있습니다. **AI 커넥터 로그인 계정**(선택, 쉼표로 여러 개·최대 10개): 비우면 내 계정으로 커넥터에 로그인하고, 다른 계정(선생님·학원·보호자·AI 구독이 있는 가족 등)의 ID 를 적으면 요청 글 끝에 **내 ID 가 붙어** 그 계정들 중 어느 계정으로 연결한 AI 든 내 노트를 정리합니다. |
| 수업별 교재 ebook | **시간표 → 수업 수정 → "교재 ebook 등록·관리"** 또는 필기 화면의 **"교재 등록"** 에서 EPUB·PDF 를 등록합니다(여러 권 가능). 교재는 과목 이름으로 묶여 그 과목의 모든 노트에서 보입니다. 시간표에서 과목 이름을 고치면 교재도 따라 옮겨집니다. 교재 등록 화면의 **"종이 교재로 ebook 만드는 법"** 에서 책을 한 쪽씩 넘기며 찍은 동영상으로 Claude 데스크톱·Antigravity 에 ebook 을 만들어 달라고 하는 방법과 저작권 안내(내 책을 나 혼자 쓰는 경우만 허용, 배포는 위반)를 볼 수 있습니다. |
| 필기 화면에서 교재 보며 표기 | 교재를 등록한 과목은 필기 화면을 열면 **교재가 화면 반쪽에 자동으로 펼쳐지고** 지난번 읽던 위치에서 이어집니다(그 과목에서 ✕ 로 닫으면 다음에도 닫힌 채로 시작, 필기 화면의 **"교재"** 로 다시 엶). 교재가 가로 모드에서는 왼쪽, 세로 모드에서는 위쪽에 펼쳐집니다(⇄ 로 폭 40/50/60%). **S펜으로 교재 위에 바로 밑줄·형광펜·메모**를 합니다. 필기 도구 줄의 펜/형광펜/지우개와 색·굵기를 그대로 쓰고, S펜 버튼을 누른 채 그으면 지웁니다. 손가락은 스크롤용입니다(설정에서 'S펜으로만 필기'를 끄면 교재 위쪽에 👆 **손가락 표기** 버튼이 생기고, 켜면 손가락으로 표기·끄면 다시 스크롤. 기본은 꺼짐). 표기는 교재에 저장되어 다른 날 노트에서도 보입니다. **그 수업에서 표기한 문단·쪽은 AI 정리에 함께 들어가**(원문 + 표기 모습 이미지) 요약에서 강조되고, '교재에서 표기한 부분'에 구절별 설명(원서는 해석 포함)이 나옵니다. 문단을 길게 누르면 **노트에 옮겨 쓰기**(키보드 텍스트로 붙음), 이 문단 표기 지우기. 목차, 여러 교재 바꾸기, 읽던 위치 기억. |
| 노트 페이지별 교재 위치 기록 | 필기하거나 키보드로 입력하는 동안 **교재 화면 가운데 있던 쪽(PDF)·장과 위치(EPUB)가 그 노트 페이지에 기록**됩니다. 필기 화면 위쪽의 🔖 칩에 이 페이지를 쓸 때 본 교재 위치가 나오고, 누르면 교재가 그곳으로 이동합니다. 수업 상세의 필기 탭에도 페이지마다 표시되고, AI 정리 때 함께 전달됩니다. |
| 교재 내용 AI 질문 | 교재에서 궁금한 부분을 Claude 에게 묻습니다. **문단(또는 그림)을 길게 누르기 → "AI에게 질문"**, 교재 위쪽 💬 버튼은 **지금 화면에 보이는 부분**, PDF 는 쪽을 길게 누르거나 💬 로 **그 쪽 그림**을 보내 묻습니다. 고른 문단과 앞뒤 문맥·장 제목·원서 여부를 함께 보내고, "쉽게 설명해 줘·핵심만 요약·예를 들어·시험에 나올 내용" 같은 빠른 질문과 이어서 질문하기를 지원합니다. 답은 실시간으로 나오고 **노트에 옮겨 쓰기**·복사할 수 있습니다. 창 위쪽에서 AI 를 고릅니다: **API**(Claude·GPT·Gemini 키)면 앱 안에서 바로 답하고, **AI 앱**(Claude·ChatGPT·Gemini)이면 교재 부분과 질문을 넣은 대화를 그 앱(없으면 웹)으로 엽니다(그림은 넘길 수 없음). 사용자가 직접 묻는 것이라 '수업 시간 AI 제한' 설정과 관계없이 됩니다. |
| 원서 해석·단어 | 등록할 때 EPUB 의 언어가 한국어가 아니면 **원서**로 표시됩니다(교재 관리에서 켜고 끔). 원서는 **단어를 손가락으로 탭 → 한국어 뜻·영영 사전·발음·문장 해석**, 단어는 **복습 카드로 저장**(내일부터 복습 탭에 나옴). **문단을 길게 누르기 → 해석 보기 / 이 문단의 단어 보기(주요 단어와 뜻 목록) / 해석을 노트에 옮겨 쓰기**. 교재 위쪽 文A 버튼은 **모든 문단의 해석을 아래에 펼쳐** 보여 줍니다. ebookreader 앱과 같은 방식(ML Kit 온디바이스 번역 + Free Dictionary API)이라 API 요금이 없습니다. |
| 수업 중 AI 제한 / Wi-Fi 처리 | AI 작업은 WorkManager로 예약되며 **Wi-Fi(비종량제)에서만**, 그리고 **녹음 중·필기 화면 사용 중·시간표상 수업 시간에는 실행하지 않고** 수업이 끝나는 시각으로 자동으로 미룹니다. |

## 필요 환경

- 갤럭시 탭 Android 10 이상 (음성 → 텍스트 전사는 Android 13 이상, Galaxy Tab S7 이상 권장)
- AI API 키 (Claude·GPT·Gemini 중 하나 이상) **또는** AI 앱 커넥터: Begent 계정(https://sso.begentgroup.com) + Claude·ChatGPT·Gemini 에 커스텀 커넥터 등록
- 빌드: Android Studio (JDK 17+), Android SDK 36

## 빌드 & 설치

```bash
# Android Studio 로 폴더 열기 → Run, 또는:
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

릴리스 APK는 개인 설치용으로 debug 키로 서명되어 있습니다. 배포하려면 `app/build.gradle.kts`의 `signingConfig`를 본인 키로 바꾸세요.

## 처음 사용

1. **설정 → AI 연결** (둘 중 하나 이상)
   - **AI 앱 커넥터**: "Begent 계정으로 로그인" → "쓰는 AI" 에서 AI 를 펼쳐 안내대로 `https://studynote.begentgroup.com/mcp` 를 커스텀 커넥터로 등록 → 연결·허용 (Claude: 맞춤 설정 → 커넥터, ChatGPT: 설정 → 앱 → 사용자 지정 MCP 서버, Gemini: 설정 → 연결된 앱)
   - **AI API 키**: Claude·GPT·Gemini 블록을 펼쳐 키 저장, 모델 선택 (기기 Keystore로 암호화 저장)
   - **수업 정리에 쓸 AI** 고르기
2. **시간표** → 수업 추가 (과목, 요일, 시작/종료 시각)
3. 갤럭시 **설정 > 일반 > 음성 인식(또는 Google 음성 인식) > 한국어 오프라인 언어팩** 설치 → 녹음 전사를 기기 안에서 처리
4. 수업 시간에 홈의 **"필기 + 녹음 시작"** → S펜으로 필기, 칠판은 📷 버튼
5. **수업 종료** → Wi-Fi 연결 + 수업 시간이 끝나면 AI 정리가 자동 실행 (알림으로 진행 표시)
   - AI 앱 커넥터로 정리하면 노트가 서버로 올라가고, 수업 상세의 "AI 에 요청 보내기" 로 그 AI 에 부탁하면 정리가 앱으로 돌아옵니다

## 구조

```
app/src/main/java/com/studynote/app/
├── data/        Room DB (시간표, 수업, 페이지, 녹음, 사진, AI 결과, 복습카드, 퀴즈), Repo
├── note/        Ink.kt (획 모델/직렬화/렌더러), InkView.kt (S펜 캔버스: 압력, 지우개, 팜 리젝션, 실행취소),
│                PageView.kt (종이 / 키보드 텍스트 / 펜 3개 층)
├── audio/       WavRecorder (16kHz mono WAV), RecordingService (포그라운드 녹음)
├── ebook/       EpubParser (ebookreader 와 같은 블록 규칙), EbookStore (가져오기·형식 판별), Translator (ML Kit 번역, TTS),
│                Dictionary (영영사전), MarkLayer (교재 위 S펜 표기), EbookMarks (표기 저장 + 표기한 수업 기록)
├── camera/      PersonRemover (ML Kit 사람 분할 + 다중 프레임 중앙값 합성 + push-pull 보간)
├── ai/          AiScheduler/AiPolicy (Wi-Fi·수업시간 정책), AiWorker (전사→AI→저장),
│                AiProviders (API 키용·커넥터용 AI 목록, 모델·가격), AiClients (공통 AiClient + GPT Responses·Gemini 어댑터),
│                ClaudeService (anthropic-java SDK), ConnectorRequests (커넥터 요청 글, AI 앱으로 공유),
│                Transcriber (Android SpeechRecognizer 파일 입력),
│                EbookMarkInputs (수업 중 교재 표기를 AI 입력 이미지로)
├── settings/    AppSettings (Keystore 암호화 API 키)
└── ui/          홈, 시간표, 필기, 카메라, 수업 상세(AI 정리/필기/칠판/녹음·전사/문제), 복습, 설정,
                 EbookPane (필기 옆 교재 보기), EbookShelf (교재 등록), EbookWordSheets (단어 뜻·문단 단어)
```

### AI 처리 흐름 (AiWorker)

1. 정책 확인: 녹음/필기 중이거나 시간표상 수업 시간이면 → 수업 종료 시각 + 2분으로 재예약
2. 녹음 WAV → Android 음성인식(기기 내 우선)으로 타임스탬프 포함 전사 (결과 캐시)
3. 필기 페이지를 PNG로 렌더링(긴 변 1568px) + 칠판 사진 + 전사본을 고른 AI(Claude·GPT·Gemini)로 전송
   - 각 이미지 앞에 "녹음 mm:ss~mm:ss 구간에 작성" 같은 시간 정보를 붙여 필기와 설명을 연결
   - JSON 스키마(structured outputs)로 출력 형식을 강제 (세 API 모두 통하게 모든 필드 required + additionalProperties false; Gemini 가 스키마를 거절하면 스키마를 글로 넣어 다시)
   - Claude 는 안전 분류기 거절 시 서버 측 fallback 모델로 자동 재시도 (`fallbacks: "default"`, Haiku 제외)
4. 요약/핵심/용어/판독 결과 저장, 복습 카드와 퀴즈 생성

모델은 회사마다 설정에서 고릅니다 (기본: Claude Sonnet 5.6, GPT-6.2 Sol, Gemini Helium). 예전 버전의 Claude 모델 설정은 같은 계열의 지금 모델로 이어집니다.

## 스터디노트 서버 (AI 앱 커넥터 방식)

`server/` — Node 24, 외부 패키지 없음(node:sqlite), Docker. privateebook 서버의 OAuth·MCP 구조를 바탕으로 했습니다.

- **계정**: **Begent 계정(SSO, sso.begentgroup.com)** 으로 로그인합니다 (OIDC + PKCE, `server/server/sso.js`). 웹은 `/auth/sso/start` → `/auth/sso/callback`, 앱은 Custom Tab 으로 `com.studynote.app:/oauth/callback` 을 받아 `POST /api/auth/sso/exchange` 로 서버가 client_secret 으로 교환합니다. 로컬 사용자는 SSO `sub`(`users.sso_sub`)로 연결되고 처음 로그인할 때 만들어집니다. 관리자가 한 명도 없을 때 처음 들어온 사람이 관리자가 되고, 그 뒤로는 웹의 "사용자 관리"에서 지정합니다. 가입·비밀번호·이름 변경·Begent 탈퇴는 SSO 의 `/account` 에서 하고, 웹의 "이 앱에서 내 데이터 삭제"는 이 서버의 계정·노트만 지웁니다. SSO 웹훅(`/auth/sso/webhook`): `user.deleted` → 계정·노트 삭제, `user.updated` → 이름 반영, `user.logout` → 웹·앱 로그인 해제(Claude 연결은 유지).
- **앱 API**: `PUT /api/notes/{설치번호-s수업번호}` 노트 올리기(같은 내용이면 상태 유지, 바뀌면 '정리 대기'), `GET /api/notes` 상태·판 번호, `GET /api/notes/{id}` 정리 받기, `POST /api/notes/{id}/request` 문제 더 만들기.
- **MCP** (`/mcp`, Streamable HTTP, OAuth 2.1 + PKCE + 동적 클라이언트 등록): `list_users`, `list_notes`, `get_note`(이미지 포함, 나눠 받기), `save_summary`, `get_summary`, `add_quiz`, 프롬프트 `summarize_pending`(인자 `user`). 노트 도구는 모두 `user`(노트 주인 ID)를 받습니다. 비우면 커넥터에 로그인한 계정, 적으면 그 계정을 관리 계정으로 정한 학생이어야 하고 아니면 거절합니다.
- **커넥터 로그인 계정(위임)**: 학생이 `PUT /api/me/managers {usernames: [...]}` 로 관리 계정들을 정하면(`delegations` 표, 학생당 최대 10개, 목록을 통째로 바꿈; 예전 `PUT /api/me/manager {username}` 도 쉼표로 여러 개를 받음) 그 계정들로 연결한 AI 가 `user="학생ID"` 로 그 학생의 노트를 읽고 정리를 저장할 수 있습니다. 학생은 빈 목록이나 `DELETE /api/me/manager` 로, 관리 계정은 `DELETE /api/me/members/{id}` 로 끊습니다. `GET /api/me/delegation` 은 내 ID·관리 계정들(`managers`, 예전 호환 `manager` 는 첫 번째)·나를 지정한 사람(대기 노트 수)을 줍니다. 예전 표(학생당 하나)는 서버가 시작할 때 자동으로 옮깁니다. 관리 계정은 서버에 한 번 로그인해 있어야 지정할 수 있습니다. 웹의 "Claude 연결" 화면에서도 정하고 볼 수 있습니다. Claude Code 는 웹의 "Claude 연결"에서 API 토큰을 만들어 헤더로 씁니다.
- **AI 에 등록**: Claude(맞춤 설정 → 커넥터 → 커스텀 커넥터 추가), ChatGPT(설정 → 앱 → 사용자 지정 MCP 서버, 인증 OAuth; 쓰기 도구는 요금제에 따라 막힐 수 있음), Gemini(설정 → 연결된 앱 → 커스텀 앱 추가)에 `https://studynote.begentgroup.com/mcp` → 연결 → 로그인·허용. 동의한 뒤에는 302 대신 meta refresh 페이지로 돌아갑니다(Gemini 처럼 리다이렉트가 다른 도메인으로 이어지면 CSP form-action 에 막히므로).
- **연결된 AI**: `GET /api/ai/grants` → `{ grants, connected }`. OAuth 동적 등록의 `client_name` 으로 AI 를 구분합니다(Claude → claude, ChatGPT/OpenAI → chatgpt, Google/Gemini → gemini). `connected` 에는 커넥터 로그인 계정(관리 계정)의 연결도 들어가고, 앱은 로그인·설정 화면에서 이것으로 '쓰는 AI' 를 자동으로 켭니다.
- **앱 동기화 (푸시)**: AI 가 MCP 로 `save_summary`·`add_quiz` 를 하면 서버(`server/server/push.js`, 외부 라이브러리 없이 FCM HTTP v1)가 노트 주인의 기기에 data 푸시(`type=summary|quiz`)를 보내고, 앱(`ai/PushService.kt`)은 받으면 바로 가져옵니다. 정리 판 번호가 새로우면 받습니다. 그 밖에는 갱신 버튼, 수업 상세를 열 때, 로그인·노트를 올린 직후에 가져옵니다(주기적으로 묻지 않음). 기기 토큰은 `POST /api/push/register {token}` 으로 로그인 세션에 묶어 두므로 로그아웃하면 함께 지워집니다(`POST /api/push/unregister`). `GET /api/health` 의 `push` 가 true 면 서버 푸시가 켜진 것입니다.
- **푸시 설정 (Firebase)**: ① Firebase 콘솔에서 프로젝트(기존 프로젝트도 됨)에 Android 앱 `com.studynote.app` 을 추가하고 받은 `google-services.json` 을 `app/` 에 두고 빌드합니다(없으면 푸시 없이 빌드되고 갱신 버튼으로만 갱신). ② 프로젝트 설정 → 서비스 계정 → 새 비공개 키(JSON, 비밀)를 받아 서버 `/opt/studynote/.env` 에 `FCM_SERVICE_ACCOUNT_B64=$(base64 -w0 key.json)` 로 넣고 `sudo docker compose up -d`. 키는 git 에 넣지 않습니다.
- **SSO 설정**: SSO 에 client `studynote` 로 등록되어 있고(redirect: `https://studynote.begentgroup.com/auth/sso/callback`, `com.studynote.app:/oauth/callback`), `SSO_CLIENT_ID/SECRET/WEBHOOK_SECRET` 은 서버의 `/opt/studynote/.env`(root, 600)에만 있습니다. git 에 넣지 않습니다.
- **배포** (서버 `ssh guest`): `/opt/studynote` 에 `server/` 내용을 두고(`.env` 는 덮어쓰지 않게) `sudo docker compose up -d --build` (127.0.0.1:8100). nginx 설정은 `server/nginx-studynote.begentgroup.com.conf`, 인증서는 certbot webroot(`/var/www/studynote.begentgroup.com`). 데이터는 docker 볼륨 `studynote_studynote-data`.

## 알려진 제한

- **API 키 보관**: 키는 각 사용자가 자기 키를 넣어 이 기기에만(Keystore 암호화) 둡니다. 서버는 키를 받지도 저장하지도 않습니다.
- **GPT·Gemini API**: 어댑터는 풀고와 같은 요청 모양이지만 이 앱에서 실제 키로는 아직 확인하지 않았습니다. Gemini 는 한 요청의 인라인 이미지 크기 제한이 있어 필기·사진이 아주 많은 수업은 실패할 수 있습니다(그때는 Claude 나 커넥터로). Gemini 교재 질문 답은 스트리밍 없이 한 번에 나옵니다.
- **커넥터 결과 반영**: 푸시는 Firebase 설정(`google-services.json` + 서버의 서비스 계정 키)이 있어야 동작합니다. 없거나 푸시가 늦으면 갱신 버튼으로 가져옵니다. 알림은 Android 13+ 에서 알림 권한을 허용해야 보입니다(서버에 로그인하면 묻습니다).
- **사람 지우기**: 기본(1장) 방식은 사람이 가린 칠판 글씨를 복원하지 못하고 주변 색으로만 채웁니다. '칠판 복원' 방식은 연속 촬영 중 태블릿이 움직이면 결과가 흐려집니다(정렬 보정 없음). 선생님이 계속 같은 자리에 서 있으면 그 부분은 주변 색으로만 채워집니다 — 화면에 가려진 비율이 표시됩니다.
- **음성 전사**: Android 13+의 음성인식기 "오디오 파일 입력" 기능을 사용합니다. 기기/인식 엔진에 따라 지원하지 않을 수 있으며, 그 경우 필기와 칠판 사진만으로 정리합니다. 타임스탬프는 근사값입니다.
- **녹음 용량**: WAV 16kHz 기준 약 1.9MB/분 (50분 ≈ 96MB).
- **교재 표기**: EPUB 은 글자 크기를 교재 폭에 비례시켜 화면 크기·방향이 바뀌어도 표기 위치가 같게 했습니다. 표기가 있어도 글자 크기를 바꿀 수 있습니다: 바꾸는 순간 표기가 있는 문단마다 옛 글자 배치와 새 배치를 재서, 표기의 각 점을 '가장 가까운 글자 + 그 글자에서의 거리' 로 옮기고 굵기·크기도 글자 크기 비율대로 맞춥니다(줄바꿈이 달라진 곳에서는 획을 나눔). 여러 번 바꾸면 조금씩 어긋날 수 있고, 줄 사이를 가로지르는 큰 그림·화살표는 모양이 갈라질 수 있습니다. 표기는 문단(PDF 는 쪽) 단위로 저장되며, 지우기는 지우개 또는 문단 메뉴로 합니다(교재 표기에는 실행 취소가 없습니다).
- **교재 해석**: 문단 해석·단어 뜻은 EPUB 에서만 됩니다(PDF 는 글자를 꺼내지 않음). 단어 탭은 띄어쓰기하는 언어(영어 등) 기준이고, 영영 사전은 영어 책에만 나옵니다. 번역 모델은 언어마다 처음 한 번 약 30MB 를 내려받습니다.
- 실제 갤럭시 탭 기기에서의 동작 테스트는 아직 하지 않았습니다 (빌드만 확인).

## 라이선스

[MIT](LICENSE)
