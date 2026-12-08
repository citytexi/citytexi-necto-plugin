# Claude 지침 계층화와 lazy loading 구조 설계

이슈: #19 (상위 #17, 이 구조 위에 규칙 내용을 더하는 #22를 막고 있다)

## 의도

Claude 지침을 "매 세션 읽히는 것"과 "필요할 때만 읽히는 것"으로 나눈다. 매 세션 읽히는 지침이 늘면 비용이 커지고 중요한 규칙이 묻힌다. 플러그인이 늘 때 그 폴더의 `CLAUDE.md`와 rule만 더하고 루트는 안 건드리게 한다.

## 로딩 시점 (공식 문서로 확인)

| 수단 | 읽히는 때 | 근거 |
|---|---|---|
| 작업 디렉터리와 그 위의 `CLAUDE.md` | 세션 시작 | [memory#how-claude-md-files-load](https://code.claude.com/docs/en/memory#how-claude-md-files-load) |
| 하위 폴더 `CLAUDE.md` | 그 폴더의 파일을 Read·Write·Edit하거나 `cat`·`head`로 단일 파일을 읽을 때 | 같은 절 |
| `.claude/rules/*.md` + `paths` | `paths`에 맞는 파일을 읽거나 고칠 때 | [memory#path-specific-rules](https://code.claude.com/docs/en/memory#path-specific-rules) |
| `.claude/rules/*.md`, `paths` 없음 | 세션 시작 (`.claude/CLAUDE.md`와 같은 우선순위) | [memory#organize-rules-with-claude/rules/](https://code.claude.com/docs/en/memory#organize-rules-with-claude%2Frules%2F) |
| `@path` import | 가져오는 `CLAUDE.md`와 함께. 문맥 비용이 줄지 않는다 | [memory#import-additional-files](https://code.claude.com/docs/en/memory#import-additional-files) |
| 스킬 | 시작 때 `description`만, 본문은 호출 때 | [skills](https://code.claude.com/docs/en/skills) ("full skill content only loads when invoked") |

## 목표

- 루트 `CLAUDE.md`에는 모든 작업에 걸리는 것만 둔다: Necto 플러그인 개요, 지침 배치 규칙, 작업별 진입점 라우팅 표, 설계 판단 기준, 커밋, Review team.
- 루트에 `@import`가 없다. 라우팅 표는 일반 링크와 스킬 이름만 쓴다.
- `plugins/network-interceptor/CLAUDE.md`에 그 플러그인에만 해당하는 맥락을 둔다.
- 배치 규칙(루트 / 하위 `CLAUDE.md` / `.claude/rules` + `paths` / 스킬)을 루트에 표로 적는다.

## 비목표

- 규칙 내용(어떤 코드 규칙을 둘지)과 `.claude/rules/` 파일 추가: #22.
- ktlint·detekt·Konsist 설정과 그 안내: #18, #20, #21.
- 스킬 본문 수정.

## 안티 목표

- `paths` 없는 rule 파일이나 `@import`로 lazy 원칙이 깨지는 것.
- Review team 블록 형식이 바뀌어 team 플러그인이 못 읽는 것.

## 접근안

- **A (선택)**: 루트에 배치 표와 라우팅 표를 두고, 플러그인 맥락은 하위 `CLAUDE.md`로. `.claude/rules/`는 #22가 만든다. 플러그인을 더할 때 하위 `CLAUDE.md`와 라우팅 표 한 줄만 더하면 되어 루트 형식이 바뀌지 않는다(확장성). 하위 지침은 그 폴더 작업에만 붙어 다른 작업 지침과 섞이지 않는다(안정성).
- B: A에 `.claude/rules/` 골격(README 등)을 지금 더한다. `paths` 없는 `.md`는 세션 시작 때 rule로 읽혀 lazy 원칙을 깨고, #22 범위와 겹친다.
- C: 라우팅 표를 `docs/index.md`로 빼고 루트는 링크만. 이슈 완료 조건이 루트의 라우팅 표를 요구하고, 진입점이 한 단계 더 멀어진다.

A는 코디네이터를 거쳐 사용자가 확정했다.

## 설계

### 루트 `CLAUDE.md`

순서: 개요(그대로) → 지침 배치 → 작업별 진입점 → 설계 판단 기준(그대로) → 커밋 → Review team(바이트 그대로).

- "브랜치 정책: git flow" 절의 `main`/`develop` 설명 4줄과 스킬 안내 문단은 `git-flow`·`create-issue`·`merge-pr` 스킬 본문과 중복이라 뺀다. 모든 작업에 걸리는 "`main`·`develop`에 직접 커밋·푸시하지 않는다"는 커밋 절에 한 줄로 남긴다.
- 라우팅 표 행: 이슈 → `create-issue`, 브랜치·커밋·PR·릴리스·핫픽스·태그 → `git-flow`, 머지·이슈 현행화 → `merge-pr`, Necto manifest·브리지 → Necto 문서와 `tools/necto-contract/`, network-interceptor → `plugins/network-interceptor/CLAUDE.md`.
- 배치 표에 "새 플러그인은 하위 `CLAUDE.md` + 라우팅 표 한 줄"을 적는다.

### `plugins/network-interceptor/CLAUDE.md`

현재 루트에는 이 플러그인 전용 맥락이 없다. 그래서 저장소에서 확인한 사실로 새로 쓴다.

- `id`(`com.citytexi.network-interceptor`)와 바꾸면 안 되는 이유, 사용법은 루트 `README.md`.
- 계약 위치 표: `contract.md`(기준 문서), `contract/schemas.mjs`(원본), `panel/manifest.json`(생성물), 설계 스펙.
- `manifest.json`은 손으로 고치지 않고 `build-manifest.mjs`로 생성. 계약은 더하기만 한다(`contract.md` 1절). 계약 테스트는 루트 `npm test`.
- 버전의 단일 출처는 `panel/manifest.json`의 `version`(값은 `schemas.mjs`에서 정함). `kmp/build.gradle.kts`가 읽어 Maven 버전으로 쓴다.
- KMP: 독립 Gradle 프로젝트, 모듈 표(`:core`는 `ktor`·`necto`를 모른다, `:necto`는 Android 전용), `./gradlew check`, CI.

## 성공 기준

- 저장소 루트에서 시작한 세션에서 저장소 쪽 지침 중 시작 때 읽히는 것은 루트 `CLAUDE.md` 하나다(스킬은 `description`만).
- 루트에 network-interceptor 전용 맥락이 0줄이다.
- 새 플러그인을 더할 때 루트 diff는 라우팅 표 한 줄이다(배치 표에 규칙으로 적는다).
- 루트 줄 수는 배치 표와 라우팅 표가 더해져 늘 수 있다. 이 이슈의 목표는 줄 수보다 "작업별 내용이 루트에 없는 것"이고, 이후 작업별 지침(#22 등)이 루트 대신 rule·하위 `CLAUDE.md`로 가서 루트가 더 늘지 않게 하는 것이다.
- "중요한 규칙이 묻힌다"는 관찰 사례가 아니라 공식 문서의 권고(파일이 길수록 지침 준수가 떨어진다, [memory#write-effective-instructions](https://code.claude.com/docs/en/memory#write-effective-instructions))에 기댄 가정이다.

## 검증

정적 검사:

1. 루트에 `@` import가 없다: `grep -nE '(^|[[:space:]])@[A-Za-z0-9_./~-]' CLAUDE.md`가 아무것도 찾지 않는다.
2. Review team 블록(`<!-- team-plugin` ~ `<!-- /team-plugin -->`)이 `origin/develop`과 바이트 단위로 같다.
3. 두 `CLAUDE.md`의 상대 링크가 모두 실제 파일·폴더를 가리킨다.
4. 라우팅 표의 스킬 이름마다 `.claude/skills/<이름>/SKILL.md`가 있다.
5. 루트에서 뺀 브랜치 정책 줄마다 같은 뜻이 `.claude/skills/git-flow/SKILL.md`에 있다(대응표를 PR 본문에 적는다).
6. 하위 `CLAUDE.md`의 사실 진술을 근거 파일과 대조한다: `id`·버전 값(`contract/schemas.mjs`), 버전 읽기(`kmp/build.gradle.kts`), 모듈 의존 방향(`kmp/*/build.gradle.kts`), `:necto` Android 전용(`kmp/necto/build.gradle.kts`).

명령 실행(모두 종료 코드 0):

7. 저장소 루트: `node plugins/network-interceptor/contract/build-manifest.mjs --check`
8. 저장소 루트: `npm test`
9. `plugins/network-interceptor/kmp`: `./gradlew check`

로딩 시점 관찰(수동, 결과를 PR 본문에 적는다):

10. 저장소 루트에서 `InstructionsLoaded` 훅이 로드 이벤트를 로그 파일에 남기게 `--settings`로 주고 `claude -p`를 두 번 돌린다.
    - 파일을 읽지 않는 프롬프트: 로그에 루트 `CLAUDE.md`만 있고 `plugins/network-interceptor/CLAUDE.md`는 없어야 한다.
    - `plugins/network-interceptor/contract.md`를 Read하게 하는 프롬프트: 로그에 `plugins/network-interceptor/CLAUDE.md`가 더해져야 한다.
11. PR 본문에 세션 시작 때 읽히는 파일 목록과 루트 줄 수를 변경 전후로 적는다.

## 빌더에게 남기는 것

- 문장 다듬기. 규칙 의미는 바꾸지 않는다.
