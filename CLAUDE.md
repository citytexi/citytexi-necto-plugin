# citytexi-necto-plugin

[Necto](https://github.com/toss/necto)에 설치해 쓰는 개인 커스텀 플러그인 모음이다.
Necto 플러그인은 `manifest.json`과 웹 에셋으로 이루어진다. 플러그인 형식과 브리지 규칙은 Necto 문서([plugin-manifest](https://github.com/toss/necto/blob/main/docs/plugin-manifest.md), [bridges](https://github.com/toss/necto/blob/main/docs/bridges.md))를 따른다.

- device 플러그인: `necto.device.*`를 쓴다. 앱의 Swift 패키지나 Gradle 모듈에 Panel 리소스로 들어가고, 앱이 연결될 때 Necto에 표시된다.
- desktop 플러그인: 앱 없이 동작한다. GitHub Release, 폴더, ZIP으로 설치한다. `necto.device.*`를 쓰면 설치가 거부된다.

## 지침 배치

이 파일은 매 세션 처음부터 읽힌다. 모든 작업에 걸리는 것만 둔다. 새 지침은 읽히는 시점에 맞춰 아래 중 한 곳에 둔다.

| 지침 | 둘 곳 | 읽히는 때 |
|---|---|---|
| 모든 작업에 걸리는 것 | 이 파일 | 세션 시작 |
| 한 플러그인에만 해당하는 맥락 | 그 플러그인 폴더의 `CLAUDE.md` (예: `plugins/network-interceptor/CLAUDE.md`) | 그 폴더의 파일을 읽거나 고칠 때 |
| 언어·도구별 코드 규칙 | `.claude/rules/*.md`, `paths` 프론트매터 필수 | `paths`에 맞는 파일을 읽거나 고칠 때. `paths`가 없으면 세션 시작 때 읽힌다 |
| 절차형 작업 | `.claude/skills/<이름>/SKILL.md` | 스킬을 부를 때. 그 전에는 `name`과 `description`만 읽힌다 |

- 이 파일에서 `@경로` import를 쓰지 않는다. 가져온 파일은 세션 시작 때 함께 읽혀 lazy loading이 되지 않는다. 다른 문서는 아래 표처럼 일반 링크로 가리킨다.
- 플러그인을 더하면 그 폴더에 `CLAUDE.md`를 두고 아래 표에 한 줄을 더한다. 이 파일의 다른 부분은 바꾸지 않는다.

## 작업별 진입점

작업 전에 해당 문서를 읽거나 스킬을 부른다.

| 작업 | 먼저 읽을 것 |
|---|---|
| 이슈 만들기, 나누기, 연결 | `create-issue` 스킬 |
| 브랜치, 커밋, PR, 릴리스, 핫픽스, 태그 | `git-flow` 스킬 |
| PR 머지, 머지 뒤 이슈 현행화 | `merge-pr` 스킬 |
| Necto manifest 형식, 브리지 | Necto 문서 [plugin-manifest](https://github.com/toss/necto/blob/main/docs/plugin-manifest.md), [bridges](https://github.com/toss/necto/blob/main/docs/bridges.md), 검사 도구 [`tools/necto-contract/`](tools/necto-contract/) |
| network-interceptor (계약, 패널 manifest, KMP 라이브러리) | [`plugins/network-interceptor/CLAUDE.md`](plugins/network-interceptor/CLAUDE.md) |
| Kotlin·KMP 코드 규칙 | [`.claude/rules/`](.claude/rules/). `paths`에 맞는 파일을 다룰 때 자동으로 붙으므로 따로 읽지 않아도 된다 |

## 설계 판단 기준

설계안을 고르거나 추천할 때 기준은 **확장성과 안정성**이다. 구현 난이도나 작업량은 기준으로 쓰지 않는다.

- 안정성: 플러그인을 업데이트해도 사용자가 설치한 플러그인이 같은 플러그인으로 이어지고, 저장된 승인과 동작이 깨지지 않는가. `id`를 바꾸면 업데이트가 아니라 다른 플러그인이 되어, 권한 승인이 이어지지 않는다.
- 확장성: 나중에 기능·브리지·설정을 더할 때 기존 것의 뜻이나 형식을 바꾸지 않고 더하기만 하면 되는가.
- 추천할 때는 이 두 기준으로 이유를 댄다. "구현이 쉽다", "작업이 적다"는 추천 이유가 아니다.

예: `operations`에는 실제로 호출하는 브리지만 넣는다. 브리지가 곧 플러그인이 요청하는 권한이라, 쓰지 않는 브리지를 넣으면 설치 승인 범위가 불필요하게 넓어진다.

## 금지 사항

- ktlint·detekt 정적 검사를 우회하지 않는다. `@Suppress`로 규칙을 끄는 것, detekt baseline, ktlint 규칙 비활성화가 모두 우회다.
- 컴파일러 경고 억제(`@Suppress("UNCHECKED_CAST")` 등)는 꼭 필요한 선언에만 좁게 두고 이유를 주석으로 남긴다.
- Konsist 규칙(테스트)을 약화하거나 지우지 않는다.
- 규칙이 막으면 코드 구조를 고친다. 규칙이 틀렸다고 보면 우회하지 말고 이슈로 올린다.

## 커밋

- `main`이나 `develop`에 직접 커밋·푸시하지 않는다. 모든 변경은 작업 브랜치에서 PR로 들어간다.
- Conventional Commits 형식: `feat:`, `fix:`, `docs:`, `chore:`, `refactor:`, `test:`.
- 푸시, PR 생성, 머지, 태그 푸시는 다른 사람에게 보이고 되돌리기 어렵다. 사용자가 요청한 범위까지만 한다.

<!-- team-plugin v1.1.0 -->
## Review team
platforms: android, ios
ui: false
- superpowers 스펙 리뷰가 끝난 뒤 /team:review-spec <경로> 를 추가로 실행한다.
- superpowers 플랜 리뷰가 끝난 뒤 /team:review-plan <경로> 를 추가로 실행한다.
- 구현이 끝나고 superpowers 최종 코드리뷰가 끝난 뒤 /team:review-code <base> 를 추가로 실행한다.
- 판정이 Block 또는 Incomplete면 고친 뒤(Incomplete면 원인 확인 후) 패널을 1회 다시 실행한다. 그래도 Block 또는 Incomplete면 멈추고 결과를 사용자에게 보여준다.
<!-- /team-plugin -->
