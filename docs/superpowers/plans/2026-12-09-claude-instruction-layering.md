# Claude 지침 계층화 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 루트 `CLAUDE.md`를 모든 작업에 걸리는 것만 남긴 라우팅 표 구조로 바꾸고, network-interceptor 맥락을 `plugins/network-interceptor/CLAUDE.md`로 lazy loading한다.

**Architecture:** 루트 = 개요 + 지침 배치 표 + 작업별 진입점 표 + 설계 판단 기준 + 커밋 + Review team. 플러그인 맥락은 하위 `CLAUDE.md`. `.claude/rules/`는 만들지 않는다(#22).

**Tech Stack:** Markdown, Claude Code 메모리 로딩(`CLAUDE.md`, `InstructionsLoaded` 훅), node(`npm test`), Gradle(`./gradlew check`).

**Spec:** `docs/superpowers/specs/2026-12-09-claude-instruction-layering-design.md`

## Global Constraints

- 루트 `CLAUDE.md`에 `@` import를 쓰지 않는다. 문서는 일반 링크로 가리킨다.
- Review team 블록(`<!-- team-plugin v1.1.0 -->` ~ `<!-- /team-plugin -->`)은 `origin/develop`과 바이트 단위로 같다.
- `.claude/rules/`, `.editorconfig`, `kmp/**/build.gradle.kts`, 스킬 본문은 건드리지 않는다(#18, #21, #22 범위).
- 커밋은 Conventional Commits, 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

- 루트에서 뺀 브랜치 정책이 스킬에 없으면 정보가 사라진다: Task 1 Step 3 대응표로 확인.
- 하위 `CLAUDE.md`가 사실과 다르면 다음 세션을 잘못 이끈다: Task 2 Step 2 대조로 확인.
- 하위 `CLAUDE.md`가 세션 시작 때 읽히면 lazy loading이 아니다: Task 3 관찰로 확인.
- 라우팅 표의 상대 링크가 깨지면 진입점이 사라진다: Task 1 Step 2, Task 2 Step 1.
- Review team 블록이 바뀌면 team 플러그인이 패널을 못 찾는다: Task 1 Step 1.

---

### Task 1: 루트 `CLAUDE.md` 재구성

**Files:**
- Modify: `CLAUDE.md` (브랜치 정책 절 → 지침 배치 + 작업별 진입점, 커밋 절에 직접 커밋 금지 한 줄)

**Interfaces:**
- Produces: 라우팅 표의 행 `network-interceptor (계약, 패널 manifest, KMP 라이브러리) → plugins/network-interceptor/CLAUDE.md` (Task 2가 이 파일을 만든다)

- [ ] **Step 1: 스펙 `## 설계` > `### 루트 CLAUDE.md`대로 편집한다.** 순서: 개요 → `## 지침 배치`(4행 표: 루트/하위 `CLAUDE.md`/`.claude/rules`+`paths` 필수/스킬, 열 = 지침·둘 곳·읽히는 때, 그 아래 `@` import 금지와 새 플러그인 규칙 두 줄) → `## 작업별 진입점`(5행) → 설계 판단 기준 → 커밋 → Review team.
- [ ] **Step 2: 정적 검사.**
  - `grep -nE '(^|[[:space:]])@[A-Za-z0-9_./~-]' CLAUDE.md` → 출력 없음.
  - `diff <(git show origin/develop:CLAUDE.md | sed -n '/<!-- team-plugin/,/<!-- \/team-plugin -->/p') <(sed -n '/<!-- team-plugin/,/<!-- \/team-plugin -->/p' CLAUDE.md)` → 출력 없음.
  - 표의 스킬 이름 `create-issue`, `git-flow`, `merge-pr` 각각 `.claude/skills/<이름>/SKILL.md` 존재.
  - `grep -n 'network-interceptor' CLAUDE.md` → 배치 표 예시 1행과 라우팅 표 1행, 2행만 출력(플러그인 전용 맥락 0줄).
- [ ] **Step 3: 뺀 줄 대응표.** `git diff origin/develop -- CLAUDE.md`의 삭제 줄마다 같은 뜻이 있는 곳(해당 스킬 `SKILL.md` 줄 번호 또는 라우팅 표 행)을 적는다(PR 본문용, 스크래치에 저장). 어디에도 없으면 루트 커밋 절에 남긴다.
- [ ] **Step 4: 커밋** `docs: 루트 CLAUDE.md를 지침 배치 표와 작업별 진입점 표로 재구성 (#19)`

### Task 2: `plugins/network-interceptor/CLAUDE.md`

**Files:**
- Create: `plugins/network-interceptor/CLAUDE.md`

**Interfaces:**
- Consumes: Task 1 라우팅 표가 이 경로를 가리킨다.

- [ ] **Step 1: 스펙 `### plugins/network-interceptor/CLAUDE.md` 목록대로 쓴다.** 절: 개요(`id`, README 링크) / 계약(표 + manifest 생성·더하기만·`npm test`) / 버전 / KMP 라이브러리(모듈 표, `./gradlew check`, CI, 설계 스펙 링크). 상대 링크는 모두 존재 확인.
- [ ] **Step 2: 사실 대조.** `id`·`version` ↔ `contract/schemas.mjs` `buildManifest()`; 버전 읽기 ↔ `kmp/build.gradle.kts:11`; `:core` 무의존·`:ktor`/`:necto`→`:core` ↔ `kmp/*/build.gradle.kts`; `:necto` Android 전용 ↔ `kmp/necto/build.gradle.kts` 타깃; 좌표 ↔ 각 모듈 `mavenPublishing`/`coordinates` 또는 README.
- [ ] **Step 3: 명령 실행** (모두 exit 0)
  - 루트: `node plugins/network-interceptor/contract/build-manifest.mjs --check`
  - 루트: `npm test`
  - `plugins/network-interceptor/kmp`: `./gradlew check`
- [ ] **Step 4: 두 파일의 상대 링크 일괄 검사.** 각 파일에서 `](` 뒤 `http`로 시작하지 않는 대상을 뽑아 그 파일 폴더 기준으로 `test -e` → 누락 0건.
- [ ] **Step 5: 커밋** `docs: network-interceptor 하위 CLAUDE.md 추가 (#19)`

### Task 3: 로딩 시점 관찰과 PR 자료

**Files:** 없음(스크래치에 로그만)

- [ ] **Step 1: 훅 설정을 스크래치에 만든다.** `$SCRATCH/hooks.json`:
  ```json
  {"hooks":{"InstructionsLoaded":[{"hooks":[{"type":"command","command":"jq -r '[.load_reason,.file_path]|@tsv' >> \"$LOG\""}]}]}}
  ```
  실행마다 `LOG`를 새 파일로 export한다. `load_reason` 값(`session_start`, `nested_traversal`, `path_glob_match`, `include`, `compact`)은 https://code.claude.com/docs/en/hooks#instructionsloaded 기준. 프롬프트가 도구를 쓰지 말라고 해도 모델이 파일을 읽을 수 있으므로, 판정은 `session_start` 줄만 본다.
- [ ] **Step 2: 변경 전 관찰.** `origin/develop`을 스크래치 경로에 `git worktree add --detach`로 꺼내 그곳에서 `claude -p --settings <훅> "Reply OK. Do not use tools."` → 저장소 쪽 `session_start` 파일 목록 기록. 끝나면 worktree 제거.
- [ ] **Step 3: 변경 후 관찰.** 이 브랜치 루트에서 같은 프롬프트 → `session_start`에 루트 `CLAUDE.md`만, `plugins/network-interceptor/CLAUDE.md` 없음. 이어서 `"Read plugins/network-interceptor/contract.md with the Read tool and reply with its first line."` → `nested_traversal`로 `plugins/network-interceptor/CLAUDE.md` 추가.
- [ ] **Step 4: 루트 줄 수** `git show origin/develop:CLAUDE.md | wc -l`, `wc -l < CLAUDE.md` 기록.
