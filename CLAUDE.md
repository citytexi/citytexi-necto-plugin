# citytexi-necto-plugin

[Necto](https://github.com/toss/necto)에 설치해 쓰는 개인 커스텀 플러그인 모음이다.
Necto 플러그인은 `manifest.json`과 웹 에셋으로 이루어진다. 플러그인 형식과 브리지 규칙은 Necto 문서([plugin-manifest](https://github.com/toss/necto/blob/main/docs/plugin-manifest.md), [bridges](https://github.com/toss/necto/blob/main/docs/bridges.md))를 따른다.

- device 플러그인: `necto.device.*`를 쓴다. 앱의 Swift 패키지나 Gradle 모듈에 Panel 리소스로 들어가고, 앱이 연결될 때 Necto에 표시된다.
- desktop 플러그인: 앱 없이 동작한다. GitHub Release, 폴더, ZIP으로 설치한다. `necto.device.*`를 쓰면 설치가 거부된다.

## 브랜치 정책: git flow

- `main`: 배포된 코드. 릴리스·핫픽스 머지와 `vX.Y.Z` 태그만 들어간다.
- `develop`: 통합 브랜치이자 GitHub 기본 브랜치. 새 PR은 기본으로 여기로 간다.
- 모든 변경은 작업 브랜치에서 PR로 들어간다. 그래야 변경마다 리뷰와 CI를 거치고, `main`에는 릴리스 단위로만 코드가 들어간다.
- PR이 머지되면 원격 head 브랜치는 자동 삭제된다(저장소 설정).

작업 이슈가 없으면 `create-issue` 스킬(`.claude/skills/create-issue/SKILL.md`)로 이슈를 먼저 만든다. 브랜치를 만들거나, 커밋·PR·릴리스·핫픽스·태그 작업을 하기 전에 `git-flow` 스킬(`.claude/skills/git-flow/SKILL.md`)을 따른다. PR을 머지하거나 머지 뒤 이슈를 현행화할 때는 `merge-pr` 스킬(`.claude/skills/merge-pr/SKILL.md`)을 따른다.

## 설계 판단 기준

설계안을 고르거나 추천할 때 기준은 **확장성과 안정성**이다. 구현 난이도나 작업량은 기준으로 쓰지 않는다.

- 안정성: 플러그인을 업데이트해도 사용자가 설치한 플러그인이 같은 플러그인으로 이어지고, 저장된 승인과 동작이 깨지지 않는가. `id`를 바꾸면 업데이트가 아니라 다른 플러그인이 되어, 권한 승인이 이어지지 않는다.
- 확장성: 나중에 기능·브리지·설정을 더할 때 기존 것의 뜻이나 형식을 바꾸지 않고 더하기만 하면 되는가.
- 추천할 때는 이 두 기준으로 이유를 댄다. "구현이 쉽다", "작업이 적다"는 추천 이유가 아니다.

예: `operations`에는 실제로 호출하는 브리지만 넣는다. 브리지가 곧 플러그인이 요청하는 권한이라, 쓰지 않는 브리지를 넣으면 설치 승인 범위가 불필요하게 넓어진다.

## 커밋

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
