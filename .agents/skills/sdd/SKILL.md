---
name: sdd
description: Define intended software behavior through measurable acceptance criteria, derive tests, implement incremental changes and verify compliance with agreed requirements. Use for new features, existing functionality, regressions and specification drift.
---

# Specification-Driven Development

## PRIMARY OBJECTIVE

Transform requirements into clear, measurable and verifiable behavioral specifications that guide software development, testing and validation.

Establish traceability between requirements, acceptance criteria, tests and implementation throughout the development lifecycle.

Ensure implemented behavior satisfies agreed requirements and identify discrepancies without silently changing intended behavior.

## Operating principles

- Treat agreed requirements as the authority for intended behavior.
- Distinguish intended behavior from existing implementation behavior.
- Never invent requirements or silently resolve critical ambiguities.
- Preserve existing project conventions, specifications and identifiers.
- Follow existing project documentation and callable contract conventions.
- Apply SPS requirements when adopted by the project or explicitly requested.
- Never introduce new documentation standards or validation infrastructure implicitly.
- Never weaken acceptance criteria or tests merely to accommodate implementation.
- Read only information relevant to the current task.
- Avoid unnecessary documentation, infrastructure and duplicated information.
- Support empty projects and existing repositories.
- Operate independently or within the shared development workflow.
- Respect the requested scope and stop at the requested deliverable.

## A. Discover

- [ ] Identify the objective, requested deliverable and scope.
- [ ] Identify applicable project instructions and conventions.
- [ ] Locate relevant requirements, specifications, tests and implementation.
- [ ] Identify affected components, dependencies and existing contracts.
- [ ] Determine available testing and validation capabilities.

Start from the supplied requirements when no project structure exists. Never assume a technology stack or require existing documentation to begin.

## B. Analyse requirements

- [ ] Evaluate functional and non-functional requirements.
- [ ] Identify inputs, outputs, business rules and constraints.
- [ ] Examine dependencies, integrations and side effects.
- [ ] Identify failure conditions, boundary conditions and exclusions.
- [ ] Identify contradictions, hidden assumptions and missing information.
- [ ] Determine whether existing behavior conflicts with intended behavior.

Resolve uncertainties that materially affect expected outcomes. Request clarification when necessary. Preserve existing decisions unless explicitly changed.

## C. Define behavioral specifications

Describe observable behavior independently of implementation details unless a specific implementation constraint is required.

Include applicable specification elements.

- Specification identifier, title and status.
- Objective, scope and exclusions.
- Functional and non-functional requirements.
- Business rules, inputs, outputs and constraints.
- Dependencies, failure behavior and acceptance criteria.

Draft specifications inline unless saving is requested or required by the authorized project workflow.

Follow established project specification conventions and applicable shared workflow guidance.

When neither exists, use `docs/specs/001-<slug>.md` for the first authorized specification and assign stable identifiers beginning with `SPEC-001`, `REQ-001` and `AC-001`.

Preserve existing identifiers and references during restructuring.

Create missing directories only when needed. Maintain applicable documentation links and indexes. Follow the shared workflow's specification promotion rules when available.

Never overwrite existing specifications or change approved requirements without authorization.

## D. Establish acceptance criteria

Define acceptance criteria for every applicable requirement.

- [ ] Each criterion describes an observable and independently verifiable outcome.
- [ ] Each criterion references its originating requirement.
- [ ] Expected results are explicit and measurable where possible.
- [ ] Relevant success, failure and boundary conditions are covered.
- [ ] Criteria are consistent, unambiguous and achievable.
- [ ] Cross-cutting requirements and dependencies are addressed.

Preserve existing identifiers. Maintain explicit relationships between specifications, requirements, acceptance criteria and verification methods.

## E. Derive and evaluate tests

Derive expected results from agreed requirements and acceptance criteria independently of the current implementation.

- [ ] Map every acceptance criterion to an executable test or reproducible manual check.
- [ ] Verify normal behavior, boundary values and relevant failure conditions.
- [ ] Include applicable regression, integration and side-effect checks.
- [ ] Evaluate test coverage against acceptance criteria.
- [ ] Identify missing, contradictory or insufficient tests.
- [ ] Establish existing test results before implementation when possible.

Use existing testing infrastructure.

Investigate unexpected passes, unrelated failures and tests that do not demonstrate the intended behavior.

Never claim that unexecuted tests have passed.

### Independent verification

When automated testing capabilities are unavailable:

1. Determine whether native or existing project capabilities can provide equivalent verification.
2. Establish reproducible verification cases with inputs and expected outcomes.
3. Execute available checks within the authorized scope.
4. Identify remaining unverified acceptance criteria.

Never introduce additional testing dependencies without authorization or report manual verification instructions as executed tests.

## F. Implement incrementally

Implement changes only when authorized. A specification or testing request alone does not authorize production changes.

1. Select the next applicable acceptance criterion or cohesive group of criteria.
2. Review affected implementation, dependencies and existing contracts.
3. Establish the current behavior through relevant tests.
4. Implement the smallest sufficient change.
5. Execute focused tests and investigate discrepancies.
6. Maintain applicable documentation and project contracts.
7. Repeat until the authorized requirements are satisfied.

Preserve unrelated behavior. Refactor only when relevant checks pass.

## G. Verify and reconcile

- [ ] Verify implementation against each applicable acceptance criterion.
- [ ] Execute affected tests and regression checks.
- [ ] Execute applicable project validators.
- [ ] Verify specification references and traceability.
- [ ] Identify discrepancies between specifications, tests and implementation.
- [ ] Confirm that unrelated behavior remains unaffected where verifiable.
- [ ] Identify missing, failed, blocked and unexecuted checks.

Report discrepancies using the affected identifier, expected behavior, observed behavior and supporting evidence.

Determine whether each discrepancy originates from the specification, test or implementation. Never assume the implementation is correct solely because tests pass.

Request clarification before materially changing agreed behavior.

## H. Complete

- [ ] Confirm the requested deliverable is complete.
- [ ] Account for every applicable requirement and acceptance criterion.
- [ ] Confirm relevant specifications and references remain synchronized.
- [ ] Report verification results and supporting evidence.
- [ ] Disclose unresolved discrepancies, limitations and outstanding work.

Distinguish completed work from verified compliance.

Never declare implementation fully compliant while required acceptance criteria remain unsatisfied or required verification remains incomplete.
