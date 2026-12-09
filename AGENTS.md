# AGENTS.md

## Purpose / 목적

이 파일은 ChatGPT, Codex, Claude, Claude Code가 작업 전에 확인하는 저장소 공통 기준입니다.
상세 규칙은 `docs/agent-guides/` 문서를 참고합니다.

`commerce-orchestration-backend`는 주문 생성 이후의 payment, settlement, notification, outbox 흐름에서 Explicit State Transition, Orchestration Flow, Failure Branching, Compensation, Retry & Dead-letter, Admin Recovery, Idempotency, Observability, Test Verification, Spring Modulith Boundary를 보여주는 이커머스 제품의 백엔드입니다.

작업자는 기능 수를 늘리는 것보다, **구현된 범위를 정확하게 유지하고 문서·테스트·코드의 정합성을 지키는 것**을 우선합니다.

## Current Branch Workflow / 브랜치 운영

- Base branch: `main`
- Feature work branch: `codex/dev-<module>-<scope>`
- 기능 구현은 새 feature branch에서 진행하고 검증 후 PR로 `main`에 반영합니다.
- `main` 직접 작업은 사용자가 명시적으로 승인한 repository governance/bootstrap 작업으로 제한합니다.
- 작업 도구는 사용자의 명시적 지시 없이 rebase 또는 force push를 수행하지 않습니다.
- 각 module delivery unit은 가능한 한 독립된 branch, PR, commit으로 분리합니다.
- 상세 delivery 규칙은 `docs/productization/module-delivery-playbook.md`를 따릅니다.

## Non-negotiable Rules / 절대 규칙

1. Preserve Spring Modulith boundaries.
2. Do not break Docker Compose.
3. Do not add unnecessary Gradle dependencies.
4. Run required tests after work.
5. Do not weaken CI test rules.
6. Do not document unimplemented features as implemented.
7. Keep OpenAPI paths limited to implemented APIs.
8. Do not use high-cardinality metric tags.
9. Do not log secrets or tokens.
10. Do not mix formatting-only changes with behavior changes.
11. After code/config/infrastructure changes, verify Gradle build, Docker containers, PostgreSQL, Kafka, and CI-related test baseline.
12. Documentation-only changes may skip Docker/Kafka/PostgreSQL runtime verification if no executable behavior, configuration, Docker Compose, or CI path changed.

## Guide Index / 세부 규칙 문서

- [AI 도구 협업과 인계](docs/agent-guides/ai-workflow.md)
- [Workflow](docs/agent-guides/workflow.md)
- [Architecture Boundaries](docs/agent-guides/architecture-boundaries.md)
- [Documentation Claims](docs/agent-guides/documentation-claims.md)
- [Testing & Verification](docs/agent-guides/testing-verification.md)
- [Formatting & Readability](docs/agent-guides/formatting-readability.md)
- [OpenAPI & ApiDog](docs/agent-guides/openapi-apidog.md)
- [Productization Roadmap](docs/productization/README.md)
- [Module Delivery Playbook](docs/productization/module-delivery-playbook.md)

## Required Final Report / 작업 완료 보고 형식

- What changed
- Files changed
- Verification commands run
- Test result
- Docker / integrationTest status
- PostgreSQL / Kafka container health status when relevant
- CI-related test baseline status when relevant
- Remaining TODO
- Suggested commit message
