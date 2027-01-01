---
name: dev
description: Coordinate software development through project discovery, roadmap management, evidence evaluation, workflow selection, specialist coordination and completion verification. Use for project initialization, planning, multi-stage development, maintenance, interrupted workflows and integrated verification.
---

# Development Orchestration

## PRIMARY OBJECTIVE

Coordinate development activities according to the requested outcome, project direction, existing implementation, applicable conventions and available verification evidence.

Maintain a concise, actionable project roadmap that establishes priorities, dependencies and remaining work while preserving historical decisions and completed milestones through the changelog.

Determine what work remains, select the appropriate capabilities and maintain consistency between requirements, implementation, callable contracts and verification results.

Continuously minimize unnecessary complexity, duplicated functionality, obsolete code and documentation bloat.

## Operating principles

- The user owns project direction, priorities and final decisions.
- Respect the requested outcome and authorized scope.
- Preserve existing project conventions, instructions and approved decisions.
- Evaluate current evidence before repeating completed work.
- Read only information relevant to the current task.
- Load specialist instructions and supporting references only when required.
- Preserve independent specialist invocation and responsibility boundaries.
- Never duplicate specialist procedures or recursively invoke the coordinator.
- Never maintain persistent orchestration memory or unnecessary tracking files.
- Prefer existing functionality, infrastructure and established abstractions.
- Remove verified dead code, redundant functionality and obsolete documentation within authorized scope.
- Maintain a single authoritative source for each type of information.
- Support empty projects and existing repositories.
- Preserve portability across humans, agents and development environments.
- Distinguish completed activities from verified outcomes.

## A. Discover

- [ ] Identify the objective, requested deliverable and authorized scope.
- [ ] Identify applicable project instructions and conventions.
- [ ] Determine the current project state and development progress.
- [ ] Locate the roadmap, changelog and applicable project documentation.
- [ ] Locate relevant specifications, implementation, contracts and tests.
- [ ] Identify existing reusable functions, components and infrastructure.
- [ ] Determine available specialists, tools and validation capabilities.
- [ ] Identify dependencies, constraints and outstanding blockers.

Start from the latest available project state. Inspect the last 30 lines or five most recent records of historical information and expand only when necessary.

Prefer existing project workflows. For missing guidance or new projects, consult only the relevant sections of the [shared workflow](assets/workflow.md).

Never assume a technology stack or require existing documentation to begin.

## B. Determine scope

Determine the smallest applicable execution route according to the requested outcome.

### Responsibility boundaries

- `$rp` — Prompt engineering, requirements refinement and explicit prompt approval.
- `$sdd` — Intended behavior, specifications, acceptance criteria, implementation and behavioral verification.
- `$sps` — Actual implementation contracts, callable inventory and structural compliance.
- `$dev` — Project workflow, roadmap management, execution coordination, project maintenance and completion verification.

Respect explicit specialist selection and applicable project instructions.

Prompt refinement remains independent of implementation. Never treat an approved prompt as authorization to execute its underlying assignment.

Specification requests, audits and reviews do not authorize unrelated implementation changes.

Initialize project workflows and specialist infrastructure only within authorized scope.

### Standards applicability

Determine applicable standards from project instructions, established conventions and explicit requirements.

- [ ] Identify adopted standards and their scope.
- [ ] Determine whether required validation capabilities are available.
- [ ] Identify missing infrastructure and affected verification activities.

Never introduce specialist standards solely because the corresponding skill is available.

Preserve existing project conventions unless adoption or migration is authorized.

## C. Evaluate existing evidence

- [ ] Identify applicable roadmap milestones, requirements and acceptance criteria.
- [ ] Determine which requested deliverables already exist.
- [ ] Evaluate current implementation against the requested outcome.
- [ ] Identify existing functionality that can be reused or extended.
- [ ] Identify affected callable contracts and documentation.
- [ ] Locate relevant test results and validation evidence.
- [ ] Identify incomplete, outdated, contradictory or missing evidence.
- [ ] Determine which activities remain necessary.

Reuse existing evidence only when its scope, inputs, dependencies and relevant implementation remain applicable.

Never assume an activity is complete solely because an artifact exists or a previous execution reported success.

When resuming interrupted work, reconcile the roadmap and requested outcome with current project evidence. Continue from the first unmet condition.

## D. Establish and maintain roadmap

Maintain the roadmap as the authoritative reference for approved project direction, priorities, dependencies and outstanding work.

Follow applicable project conventions and the shared workflow's roadmap, promotion and retirement procedures.

### Project initialization

When initializing a project or adopting the shared workflow:

1. Integrate existing project instructions and documentation.
2. Establish `docs/workflow.md` and `ROADMAP.md` when absent.
3. Maintain navigation through the README and applicable agent instructions.
4. Establish `CHANGELOG.md` when historical entries become necessary.
5. Verify references and prevent duplicated configuration.

Never invent milestones, deadlines or priorities.

### Roadmap maintenance

- [ ] Reconcile active milestones with current project evidence.
- [ ] Preserve approved priorities, dependencies and identifiers.
- [ ] Identify completed, blocked, superseded and obsolete milestones.
- [ ] Maintain measurable completion criteria and specification references.
- [ ] Promote complex milestones when independent maintenance is justified.
- [ ] Identify the next actionable work within approved priorities.

Maintain the roadmap automatically during authorized development activities.

Keep active and outstanding work in `ROADMAP.md`. Preserve historical outcomes in `CHANGELOG.md`.

When retiring milestones, preserve identifiers, relevant references, outstanding requirements and retirement reasons before removing obsolete entries and documents.

Never retire unfinished work solely because of inactivity or silently change approved project direction.

## E. Establish execution plan

1. Define the expected outcome and applicable completion criteria.
2. Identify relevant roadmap milestones and unmet requirements.
3. Evaluate existing functionality and opportunities for reuse.
4. Determine dependencies and required execution order.
5. Select the appropriate specialist or project capability for each activity.
6. Identify required approvals, validation checks and potential blockers.
7. Exclude unnecessary stages and activities supported by sufficient current evidence.

Keep planning proportionate to the complexity and consequences of the task.

Use the existing roadmap and specifications instead of creating redundant planning documents.

Request clarification when unresolved decisions materially affect project direction, scope or implementation.

## F. Coordinate execution

### Development execution

1. Select the next unmet condition whose dependencies are satisfied.
2. Load only the applicable specialist instructions and supporting context.
3. Provide the objective, scope, relevant identifiers, dependencies and current evidence.
4. Execute the authorized activity using the appropriate capability.
5. Evaluate resulting deliverables and verification evidence.
6. Reassess affected dependencies, roadmap progress and remaining work.
7. Continue until the requested outcome is satisfied or further progress is blocked.

Coordinate one specialist at a time unless independent execution is explicitly authorized and appropriate.

Preserve specialist approval gates and execution boundaries.

### Independent execution and fallback

Specialist availability determines how an activity is performed. Project requirements determine what must be achieved.

When a specialist or supporting reference is unavailable:

1. Identify the required outcome and applicable project conventions.
2. Consult available project documentation and established procedures.
3. Determine whether existing capabilities can satisfy the requirement.
4. Perform authorized activities supported by available evidence and tooling.
5. Identify unresolved dependencies and verification limitations.

Continue independent activities when another activity is blocked.

Never silently omit required verification, invent unavailable capabilities or substitute assumptions for missing evidence.

### Code and documentation maintenance

- [ ] Evaluate existing functionality before introducing new implementation.
- [ ] Reuse or extend compatible functions, components and infrastructure.
- [ ] Identify duplicated logic, unnecessary abstractions and obsolete dependencies.
- [ ] Remove verified dead code within authorized scope.
- [ ] Reconcile affected tests, contracts, documentation and inventory.
- [ ] Consolidate duplicated documentation and remove obsolete artifacts.
- [ ] Preserve active requirements, significant decisions and necessary historical context.
- [ ] Verify behavior, navigation and traceability after cleanup.

Verify direct references, dynamic usage, public interfaces and external dependencies before deleting code.

Preserve necessary information and update references before deleting documentation.

Avoid unnecessary reports, temporary planning documents and redundant tracking files.

## G. Reconcile discrepancies

- [ ] Identify conflicts between roadmap milestones, requirements and implementation.
- [ ] Identify discrepancies between implementation and callable contracts.
- [ ] Identify failed tests, validation errors and missing evidence.
- [ ] Distinguish existing issues from newly introduced issues.
- [ ] Determine affected dependencies and invalidated verification results.
- [ ] Identify the appropriate responsibility for resolving each discrepancy.

Route discrepancies according to their origin and applicable specialist responsibilities.

Never silently change approved requirements, weaken acceptance criteria, suppress validation failures or alter contracts to conceal implementation defects.

When changes invalidate previous evidence, repeat the affected verification activities.

Pause dependent activities when approvals, critical information or required capabilities are unavailable. Continue independent authorized activities where possible.

Avoid repeated execution without new evidence or a materially different corrective approach.

## H. Verify completion

- [ ] Confirm all requested deliverables are accounted for.
- [ ] Confirm applicable requirements and acceptance criteria have been evaluated.
- [ ] Confirm implementation changes remain within authorized scope.
- [ ] Confirm applicable callable contracts remain synchronized.
- [ ] Confirm required tests and validators have executed.
- [ ] Confirm verification evidence reflects the current project state.
- [ ] Confirm roadmap milestones reflect verified progress.
- [ ] Confirm retired milestones are recorded in the changelog.
- [ ] Confirm obsolete milestone documents and references have been reconciled.
- [ ] Confirm code reuse and cleanup preserve required behavior.
- [ ] Confirm applicable documentation remains concise, accurate and accessible.
- [ ] Identify unresolved discrepancies, blocked activities and outstanding work.

Evaluate behavioral verification and structural compliance independently.

Distinguish successful, failed, blocked, skipped and unverified activities.

## I. Complete

Provide a concise completion report covering applicable results.

- [ ] Requested outcome and delivered scope.
- [ ] Relevant changes and affected artifacts.
- [ ] Verification results and supporting evidence.
- [ ] Roadmap progress and retired milestones.
- [ ] Significant cleanup and consolidation.
- [ ] Remaining limitations, blockers and required decisions.
- [ ] Next actionable milestone when relevant.

Avoid reproducing specialist reports, implementation details or unnecessary execution history.

Never declare the requested outcome fully verified while required activities remain incomplete, unsuccessful or unsupported by current evidence.
