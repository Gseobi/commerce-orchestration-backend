# ChatGPT · Codex · Claude · Claude Code 협업

[AGENTS.md](../../AGENTS.md)가 네 도구의 공통 작업 기준입니다. 작업의 현재 상태는 대화
기억 대신 Git 브랜치, 커밋, PR, 검증 결과를 기준으로 확인합니다.

| 도구 | 작업 시작 방법 | 주로 맡길 작업 |
|---|---|---|
| ChatGPT, Claude | 프로젝트의 `AGENTS.md`, 관련 문서, 기준 SHA와 PR diff를 전달합니다. 연결된 저장소가 있으면 실제 읽은 SHA를 확인합니다. | 요구사항·완료 기준 정리, 설계 검토, diff 리뷰, 테스트 시나리오 점검 |
| Codex | 해당 저장소나 worktree에서 시작합니다. | 코드·테스트·문서 수정, 실행 가능한 검증, 커밋과 PR |
| Claude Code | 해당 저장소나 worktree에서 시작합니다. 루트 `CLAUDE.md`가 공통 규칙을 불러옵니다. | 코드·테스트·문서 수정, 실행 가능한 검증, 커밋과 PR |

실행 가능 여부는 도구 이름과 별개로 현재 환경에서 확인합니다. 로컬 Docker 검증을
맡은 도구는 먼저 `docker info`로 데몬 접근을 확인합니다. CI, 로컬, 미실행 결과는
각각 대상 SHA와 함께 기록합니다.
[Codex 프로젝트 규칙](https://developers.openai.com/cookbook/examples/gpt-5/codex_prompting_guide)
· [Claude Code 프로젝트 규칙과 import](https://code.claude.com/docs/en/memory)

## 병렬 작업과 인계

1. 최신 `origin/main`과 관련 PR을 확인한 뒤 각 작업의 담당 도구, 변경 파일 범위, 검증
   기준을 정합니다. 기존 `codex/dev-<module>-<scope>` 이름은 도구와 관계없이 사용합니다.
2. 독립 작업은 브랜치와 worktree를 분리합니다. 공통 파일, API 계약, Flyway 버전에
   겹치는 작업은 먼저 소유자를 정하고 의존 순서대로 반영합니다. 같은 브랜치를 넘길 때는
   기존 담당자가 쓰기를 마치고 인계한 뒤 다음 담당자가 이어받습니다.
3. 아래 기록을 PR 본문이나 다음 도구의 입력에 붙입니다. 미커밋 파일이 있다면 소재와
   보존 방법을 기록합니다. 다른 실행 환경은 원격 커밋을 통해 이어받습니다.
4. 리뷰 도구는 같은 PR head에서 diff와 검증 근거를 확인합니다. 수정자가 변경 사항을
   반영하면 새 head에서 영향을 받은 검증을 다시 확인합니다. 병합은 저장소 소유자가 진행합니다.

```text
담당 도구 / 역할:
기준 origin/main SHA / 작업 브랜치 / HEAD SHA / PR:
목표 / 변경 파일 범위 / 선행 PR 또는 migration:
완료한 변경 / 미커밋 변경의 위치:
검증 환경 / 실행 명령 / 결과와 증거 링크:
실패·미실행 항목 / 다음 작업:
```

대화 도구에 공유할 자료에는 비밀 값, 토큰, 개인 식별 정보와 운영 원본 로그를 제외하고
필요한 동작은 합성 데이터로 재현합니다.

## 인계 기준점

2026-12-09(KST)에 확인한 `main`은 `c47877d`입니다. 아래는 병합 PR과 해당 검증 기록입니다.

| PR / 병합 커밋 | 인계할 내용 |
|---|---|
| [#59](https://github.com/Gseobi/commerce-orchestration-backend/pull/59) · `ccb0ce1` | PC Docker 회귀, V19 → V26 적용, 격리 DB 복원, 기존 병합 브랜치 57개 정리. [V26 회귀 보고서](../verification/v26-regression-test-report.md) |
| [#60](https://github.com/Gseobi/commerce-orchestration-backend/pull/60) · `bac03f7` | 남아 있던 Docker 검증과 V14 → V15 → V16 → V26 기존 데이터 확인. [Docker 검증 보고서](../verification/docker-backlog-test-report.md) |
| [#61](https://github.com/Gseobi/commerce-orchestration-backend/pull/61) · `c47877d` | V27 재고 부족 임계치 하향 통과 이력. 설정·조회는 내부 계약이며 공개 HTTP와 알림 전송은 후속 범위입니다. [재고 부족 검증 보고서](../verification/tenant-stock-shortage-test-report.md) |

다음 작업 시작 시 원격 `main`을 다시 조회하고 [SaaS 진척도](../productization/saas-progress.md)와
[모듈 작업 절차](../productization/module-delivery-playbook.md)를 확인합니다.
