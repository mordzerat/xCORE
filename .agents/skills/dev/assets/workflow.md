# Project Development Workflow

## PRIMARY OBJECTIVE

Establish a consistent, portable and maintainable development workflow that connects project direction, requirements, specifications, implementation, callable contracts and verification evidence.

Provide humans and agents with a shared reference for understanding the project, determining remaining work, executing authorized changes and maintaining project integrity.

Minimize unnecessary complexity, duplicated functionality, documentation bloat and repeated work.

## Operating principles

- Respect approved project objectives, priorities and decisions.
- Preserve existing project conventions unless explicitly changed.
- Read only information relevant to the current task.
- Evaluate current evidence before repeating completed work.
- Maintain one authoritative source for each type of information.
- Prefer references over duplicated content.
- Reuse existing functionality and infrastructure whenever appropriate.
- Remove verified dead code and obsolete documentation within authorized scope.
- Keep project information accessible without specialized tools or installed skills.
- Use portable, project-relative paths.
- Never introduce unapproved requirements, milestones or implementation changes.
- Distinguish completed work from verified compliance.

## A. First use

An empty directory is sufficient to begin. Existing repositories retain their established structure and conventions.

When initializing a project or adopting this workflow:

1. Identify existing project instructions, documentation and development conventions.
2. Create or integrate `docs/workflow.md`.
3. Create or update `README.md` with essential project information and navigation.
4. Create or integrate `ROADMAP.md` with approved project direction and outstanding work.
5. Reference the workflow and roadmap from applicable agent instructions.
6. Create `AGENTS.md` when no equivalent agent instruction file exists.
7. Create additional documents and directories only when required.
8. Verify navigation, references and consistency.

Preserve existing content and prevent duplicated instructions during subsequent initialization.

Include the following guidance in applicable agent instruction files, adjusting paths to existing conventions.

> Follow `docs/workflow.md` for project development conventions. Consult Task routing first and load only relevant sections. Use `ROADMAP.md` for approved project direction and outstanding work. Follow documented procedures when specialist skills are unavailable.

Drafts, questions, reviews and read-only audits do not require project initialization.

Never assume a technology stack, version control system or testing framework.

## B. Task routing

Identify the requested outcome and select the smallest applicable execution route.

| Objective | Primary reference | Optional skill |
|---|---|---|
| Initialize project workflow | First use | `$dev` |
| Refine an idea or prompt | Requirements refinement | `$rp` |
| Determine the next task | Roadmap and milestones | `$dev` |
| Define expected behavior | Specifications and acceptance criteria | `$sdd` |
| Derive tests | Specifications and acceptance criteria | `$sdd` |
| Implement a feature | Implementation and code reuse | `$sdd` |
| Fix a regression | Implementation and code reuse, Validation and verification | `$sdd` |
| Initialize callable standards | Callable contracts | `$sps` |
| Audit contract compliance | Callable contracts | `$sps` |
| Coordinate multiple activities | Execution coordination | `$dev` |
| Resume interrupted work | Execution coordination | `$dev` |
| Maintain project documentation | Documentation and cleanup | `$dev` |
| Retire milestones | Completion and changelog | `$dev` |

### Independent operation

The workflow must remain usable by humans and agents without installed specialist skills.

| Unavailable capability | Fallback |
|---|---|
| Specialist skill | Follow applicable project procedures |
| Existing project documentation | Start from the supplied requirements |
| Testing framework | Use available native capabilities or reproducible manual checks |
| SPS validator | Perform manual review and disclose unverified structural compliance |
| Repository inventory | Inspect applicable source declarations within authorized scope |
| Reliable change baseline | Perform full validation where applicable |
| Version control | Use available project evidence and local comparison capabilities |

Never initialize missing infrastructure during read-only activities.

Preserve applicable approval requirements regardless of available tooling.

### Requirements refinement

Refine unclear objectives through focused questions, critical analysis and meaningful alternatives.

When constructing a prompt:

1. Discover and refine the requirements.
2. Obtain explicit approval of the consolidated requirements.
3. Construct and evaluate the candidate prompt.
4. Obtain explicit approval of the complete prompt.
5. Deliver the approved prompt unchanged.

Prompt refinement remains conversational. Never create project files, maintain persistent refinement records or execute the underlying assignment during prompt refinement.

### Execution coordination

1. Determine the requested outcome and authorized scope.
2. Evaluate current project state and applicable evidence.
3. Identify unmet requirements and dependencies.
4. Select the next necessary activity.
5. Execute and verify the authorized work.
6. Reassess remaining requirements and affected evidence.
7. Continue until completion or an unresolved blocker prevents progress.

Reuse existing evidence only when its inputs, dependencies, scope and relevant implementation remain applicable.

Resume interrupted work from the first unmet condition.

## C. Project structure and ownership

Use existing project conventions where available. The following structure provides portable defaults.

| Artifact | Authoritative purpose | Lifecycle |
|---|---|---|
| `README.md` | Project introduction, setup and navigation | Maintain |
| `AGENTS.md` | Agent-specific instructions | Maintain |
| `ROADMAP.md` | Active and outstanding milestones | Maintain continuously |
| `CHANGELOG.md` | Historical outcomes and retired milestones | Append |
| `SPS_STANDARD.md` | Callable contract requirements | Maintain when adopted |
| `REPO_MAP.md` | Repository structure and inventory | Generate or synchronize |
| `docs/workflow.md` | Shared development conventions | Maintain |
| `docs/architecture/` | Architectural structure and relationships | Create when needed |
| `docs/decisions/` | Significant architectural decisions | Preserve relevant decisions |
| `docs/specs/` | Intended behavior and acceptance criteria | Maintain |
| `docs/roadmap/` | Detailed active milestones | Retire when obsolete |
| `scripts/` | Development and validation tooling | Reuse and maintain |
| `src/` | Implementation | Maintain |
| `tests/` | Executable verification | Maintain |

Create only applicable artifacts. Avoid empty directories, placeholder documents and duplicated sources of information.

### Identifiers and traceability

Preserve existing identifier conventions. Use the following defaults when none exist.

| Identifier | Purpose |
|---|---|
| `M001` | Milestone |
| `SPEC-001` | Behavioral specification |
| `REQ-001` | Requirement |
| `AC-001` | Acceptance criterion |
| `TEST-001` | Verification case when explicit test identifiers are needed |
| `SPS-001` | Callable contract |
| `ADR-001` | Architectural decision |

Establish explicit relationships between applicable artifacts.

`M001` → `SPEC-001` → `REQ-001` → `AC-001` → Test → Implementation → `SPS-001`

Relationships may be one-to-many or many-to-many. Matching numbers alone do not establish traceability.

Preserve identifiers across renames, relocations and restructuring. Never reuse retired identifiers for unrelated artifacts.

## D. Roadmap and milestones

Maintain `ROADMAP.md` as the authoritative reference for approved project direction and outstanding work.

Include applicable information.

- Project objective and current direction.
- Active, upcoming and blocked milestones.
- Stable milestone identifiers.
- Priorities, dependencies and blockers.
- Measurable completion criteria.
- References to applicable specifications and supporting documents.

Never invent milestones, deadlines or priorities to populate a roadmap.

### Milestone lifecycle

| Status | Roadmap | Changelog |
|---|---|---|
| Planned | Retain | No entry required |
| Active | Retain | No entry required |
| Blocked | Retain | No entry required |
| Completed | Remove | Record completion |
| Cancelled | Remove | Record cancellation |
| Superseded | Remove | Record replacement |
| Confirmed obsolete | Remove | Record retirement |

Maintain roadmap progress automatically during authorized development activities.

Determine completion using current verification evidence. Treat inactivity as a reason for review and require evidence before retiring unfinished work.

### Milestone promotion

Start with a single `ROADMAP.md`.

Promote an individual milestone into `docs/roadmap/M001-<slug>.md` when independent maintenance, substantial dependencies or complex delivery requirements justify separation.

Keep the root roadmap concise. Retain the milestone identifier, objective, status, priority, dependencies and link to its detailed document.

Apply the document promotion safeguards defined in this workflow.

## E. Specifications and acceptance criteria

Behavioral specifications define intended software behavior and establish the basis for implementation and verification.

Use existing specification conventions or create `docs/specs/001-<slug>.md` when saving the first authorized specification.

Include applicable elements.

- Specification identifier, title and status.
- Objective, scope and exclusions.
- Functional and non-functional requirements.
- Inputs, outputs, business rules and constraints.
- Dependencies and failure behavior.
- Acceptance criteria and verification references.

### Acceptance criteria

- [ ] Every applicable requirement has measurable acceptance criteria.
- [ ] Each criterion identifies its originating requirement.
- [ ] Expected results are explicit and independently verifiable.
- [ ] Relevant success, failure and boundary conditions are covered.
- [ ] Each criterion has an executable test or reproducible manual check.
- [ ] Approved behavior remains distinguishable from existing implementation behavior.

Derive expected results from agreed requirements. Never weaken tests or acceptance criteria merely to accommodate implementation.

### Specification promotion

Start with a single specification file.

Consider promotion when at least one structural trigger or two complexity indicators are present.

#### Structural triggers

- Separate diagrams, schemas or supporting assets are required.
- A section requires independent maintenance, review or versioning.
- Multiple implementation phases require separate tracking.

#### Complexity indicators

| Indicator | Default threshold |
|---|---|
| Specification length | More than 250 lines |
| Functional requirements | More than 10 |
| Acceptance criteria | More than 15 |
| Distinct workflows | At least 3 |
| Affected modules | At least 3 |
| Technical decisions | At least 3 |
| Implementation tasks | More than 15 |

Project-specific thresholds take precedence.

Promote only when navigation or maintainability improves.

Move the specification entry point to `docs/specs/001-<slug>/README.md` and create only necessary supporting documents.

- `requirements.md`
- `design.md`
- `acceptance.md`
- `tasks.md`
- `assets/`

Keep executable tests within the project's testing infrastructure.

### Document promotion safeguards

1. Preserve identifiers, approved content, decisions and relevant history.
2. Separate independently maintained information.
3. Remove duplicated content.
4. Update affected indexes and references.
5. Verify links, anchors, identifiers and content coverage.
6. Report the restructuring and its justification.

Promote automatically within authorized scope when content and references can be preserved safely.

Request approval when restructuring requires interpretation, changing requirements, splitting independent features or resolving uncertain references.

Never automatically demote promoted specifications.

## F. Implementation and code reuse

Implement changes only within authorized scope.

1. Identify the applicable requirements and acceptance criteria.
2. Review affected implementation, dependencies and existing contracts.
3. Search for reusable functionality and established abstractions.
4. Establish current behavior through relevant verification methods.
5. Implement the smallest sufficient change.
6. Execute focused tests and investigate discrepancies.
7. Maintain applicable contracts, documentation and references.
8. Verify affected behavior and regressions.

### Code reuse

- [ ] Existing functions, utilities and components have been evaluated.
- [ ] Compatible functionality is reused or extended where appropriate.
- [ ] New abstractions have a justified purpose.
- [ ] Duplicated logic and unnecessary dependencies are avoided.
- [ ] Existing public interfaces and unrelated behavior are preserved.

Prefer simple, maintainable solutions. Avoid premature abstraction and forced reuse of incompatible functionality.

### Dead code removal

Identify obsolete functions, imports, dependencies, unreachable code and superseded implementations during applicable development activities.

Before deletion:

- [ ] Verify direct and indirect references.
- [ ] Check public interfaces, dynamic usage and external consumers.
- [ ] Examine applicable configuration, registration and dependency mechanisms.
- [ ] Confirm the implementation is no longer required.
- [ ] Reconcile affected tests, contracts, documentation and inventory.
- [ ] Verify that removal preserves required behavior.

Remove verified dead code within authorized scope. Missing direct references alone are insufficient evidence of safe removal.

## G. Callable contracts

Structured Programming Specifications document actual implementation behavior for in-scope callable declarations.

Follow `SPS_STANDARD.md` when adopted by the project.

### SPS adoption

| Project state | Required behavior |
|---|---|
| SPS not adopted | Follow existing documentation conventions |
| SPS explicitly requested for a limited scope | Apply within the requested scope |
| SPS adopted | Enforce applicable contract requirements |
| SPS required but infrastructure incomplete | Report affected verification gaps |
| SPS initialization authorized | Establish standards, inventory and validation |
| SPS audit requested | Inspect existing evidence without modifying project files |

The presence of this workflow, an installed specialist or isolated SPS annotations does not establish project-wide SPS adoption.

### Contract requirements

| Field | Requirement |
|---|---|
| `@sps` | Required stable identifier |
| `@what` | Required responsibility |
| `@params` | Required parameter documentation |
| `@sideEffects` | Required mutations and external effects |
| `@returns` | When returning values |
| `@throws` | When expected errors exist |
| `@pre` | When meaningful preconditions exist |
| `@post` | When meaningful postconditions exist |
| `@invariants` | When applicable invariants exist |

Review existing contracts before modifying declarations. Maintain contracts whenever signatures, responsibilities or implementation behavior change.

Preserve identifiers across renames and relocations when callable identity remains unchanged.

Never invent behavior or silently weaken existing guarantees.

### Repository inventory

Reuse existing repository mapping infrastructure where available.

Maintain a shared machine-readable inventory supporting callable identification, source locations, signatures, specification identifiers, exclusions and change detection.

Include declarations without existing contracts.

Initialize SPS infrastructure only when authorized. Preserve existing code and report historical compliance gaps separately.

## H. Validation and verification

Use project-native testing and validation capabilities. Document applicable commands in their authoritative project references.

### Behavioral verification

- [ ] Verify applicable acceptance criteria.
- [ ] Execute relevant tests and regression checks.
- [ ] Examine failure and boundary conditions.
- [ ] Compare expected results against observed behavior.
- [ ] Identify discrepancies and unsupported assumptions.

### Contract verification

- [ ] Verify callable inventory coverage.
- [ ] Verify specification presence and identifier uniqueness.
- [ ] Verify required fields and signature alignment.
- [ ] Evaluate documented behavior against implementation evidence.
- [ ] Identify missing, obsolete or contradictory contracts.

### SPS validation

| Validation | Scope |
|---|---|
| Incremental — Mode A | New and modified callable declarations |
| Full — Mode B | Every in-scope callable declaration |

Use incremental validation during applicable development activities and full validation for initialization, audits, CI and release verification where required.

When no reliable comparison base exists, perform full validation and disclose the fallback.

Independent validators determine structural compliance. Semantic accuracy requires separate evaluation against implementation evidence.

### Verification outcomes

| Status | Meaning |
|---|---|
| Passed | Applicable checks executed successfully |
| Failed | Executed checks identified violations |
| Blocked | A dependency prevents execution |
| Skipped | An applicable check was deliberately omitted |
| Unverified | Sufficient evidence is unavailable |
| Not applicable | The check falls outside the requested scope |

Never report missing, incomplete or unexecuted validation as successful.

Distinguish existing violations from newly introduced violations whenever reliable evidence permits.

## I. Documentation and cleanup

Maintain concise, accurate and discoverable project documentation.

### Formatting conventions

- Use LF line endings in text files unless existing project requirements dictate otherwise.
- Keep each Markdown paragraph and list item on one physical line.
- Allow editors to handle text wrapping.
- Use blank lines only between logical sections.
- Remove trailing whitespace.
- Preserve intentional formatting in code blocks and structured data.
- Use Markdown checkboxes (`- [ ]`) for verifiable activities.
- Use ordinary bullets for descriptive items.
- Use numbered lists for sequential actions.
- Use tables for structured mappings and comparisons.
- Avoid machine-specific paths and attribution lines.

### Documentation maintenance

- [ ] Update existing documentation before creating additional documents.
- [ ] Remove duplicated, contradictory and obsolete information.
- [ ] Consolidate overlapping content where appropriate.
- [ ] Preserve active requirements, significant decisions and necessary historical context.
- [ ] Update references before deleting superseded documents.
- [ ] Verify documentation navigation and traceability.

Avoid unnecessary reports, duplicated summaries, agent memory files, temporary planning documents and redundant progress records.

### Context management

Start with the requested objective and latest project evidence.

Inspect the last 30 lines or five most recent records of historical information first. Expand only when necessary to resolve a specific uncertainty.

Read only relevant milestones, specifications, tests, source ranges and documentation sections.

Pass objectives, identifiers, paths, evidence and unresolved decisions between activities. Reference authoritative information instead of copying it.

## J. Completion and changelog

### Completion verification

- [ ] Requested deliverables are accounted for.
- [ ] Applicable requirements and acceptance criteria have been evaluated.
- [ ] Relevant tests and validators have executed.
- [ ] Implementation and applicable contracts remain synchronized.
- [ ] Roadmap progress reflects verified outcomes.
- [ ] Documentation and references remain consistent.
- [ ] Obsolete artifacts have been reconciled within authorized scope.
- [ ] Outstanding issues and limitations are disclosed.

### Milestone retirement

When a milestone is completed or confirmed stale:

1. Verify completion or establish the retirement reason.
2. Create or update `CHANGELOG.md` using existing project conventions.
3. Record the date, milestone identifier, outcome, relevant references and retirement reason.
4. Transfer outstanding actionable requirements to the appropriate active milestone.
5. Update affected dependencies, indexes and references.
6. Remove the retired milestone from `ROADMAP.md`.
7. Delete obsolete milestone documents after preserving required information.
8. Verify changelog integrity and remaining references.

Preserve historical identifiers. Avoid duplicate entries and copying entire milestone documents into the changelog.

### Completion reporting

Provide a concise report covering applicable information.

- Delivered outcomes and significant changes.
- Verification results and supporting evidence.
- Roadmap progress and retired milestones.
- Significant cleanup and consolidation.
- Outstanding issues, limitations and blockers.
- Next actionable milestone when relevant.

Maintain historical outcomes in the changelog and outstanding work in the roadmap.

Never declare full compliance while applicable requirements remain unsatisfied or required verification remains incomplete.
