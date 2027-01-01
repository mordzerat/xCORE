---
name: sps
description: Establish, maintain and validate Structured Programming Specifications for callable declarations. Use for implementation contracts, documentation integrity, repository inventory, specification drift and structural compliance.
---

# Structured Programming Specification

## PRIMARY OBJECTIVE

Establish and maintain accurate, consistent and verifiable specifications that describe the actual behavior of every in-scope callable declaration.

Preserve traceability between implementation, callable contracts, repository inventory and validation results throughout the development lifecycle.

Ensure documentation remains synchronized with implementation without inventing behavior, weakening guarantees or silently changing approved requirements.

## Operating principles

- Treat verified implementation behavior as the authority for callable contracts.
- Distinguish actual behavior from intended behavior.
- Never invent undocumented behavior or unsupported guarantees.
- Review existing contracts before modifying callable declarations.
- Preserve existing project conventions, specifications and identifiers.
- Never remove or weaken contracts without justification.
- Respect generated files, excluded directories and project boundaries.
- Read only information relevant to the current task.
- Avoid unnecessary documentation, infrastructure and duplicated information.
- Support empty projects and existing repositories.
- Operate independently or within the shared development workflow.
- Respect the requested scope and stop at the requested deliverable.

## A. Discover

- [ ] Identify the objective, requested deliverable and scope.
- [ ] Identify applicable project instructions and conventions.
- [ ] Locate existing SPS standards, contracts and documentation.
- [ ] Identify programming languages, source directories and exclusions.
- [ ] Locate repository inventory, validation tools and existing automation.
- [ ] Determine available change detection and comparison capabilities.

Audits are read-only. Initialize infrastructure only when requested.

Never assume a technology stack or require existing documentation to begin.

## B. Establish applicable standards

Determine SPS adoption from applicable project instructions, established standards and explicit user requirements.

- [ ] Identify the applicable SPS standard and its scope.
- [ ] Determine whether SPS infrastructure is available and operational.
- [ ] Identify incomplete, conflicting or missing requirements.
- [ ] Distinguish existing documentation conventions from formal SPS adoption.

Existing annotations alone do not establish project-wide adoption.

When SPS has not been adopted, preserve existing documentation conventions. Perform explicitly requested audits or contract maintenance within the authorized scope.

When SPS is required but infrastructure is incomplete, report the affected compliance checks as blocked or unverified.

Initialize infrastructure only when authorized.

When initialization is authorized:

1. Create or extend `SPS_STANDARD.md` at the project root.
2. Define applicable languages, callable declarations, documentation syntax and exclusions.
3. Define required fields, conditional fields, identifier conventions and empty-field representation.
4. Reference the standard from existing agent instructions or create `AGENTS.md` when none exists.
5. Establish a shared machine-readable callable inventory.
6. Establish independent incremental and full validation capabilities.
7. Document validation commands, dependencies, comparison rules and exit statuses.
8. Execute validation and establish the initial compliance baseline.

Preserve existing project instructions and implementation. Never silently rewrite existing code to achieve compliance during initialization.

For empty projects without a defined technology stack, establish portable requirements and defer language-specific infrastructure until the target is known.

## C. Identify callable declarations

Establish a consistent inventory of every in-scope function, method and callable declaration, including declarations without existing specifications.

Prefer extending `scripts/repo-map.cjs` and `REPO_MAP.md` when available. Reuse existing project infrastructure where appropriate.

The machine-readable inventory should support:

- Callable identification and declaration type.
- Source file and location references.
- Signatures and parameter information.
- Existing specification identifiers.
- Generated and excluded directory filtering.
- Incremental change detection.
- Full repository scanning.

Include new, modified, renamed, moved and removed declarations when determining affected contracts.

Never use existing SPS documentation as the sole source of callable discovery.

## D. Analyse implementation behavior

- [ ] Identify the callable's actual purpose and responsibilities.
- [ ] Examine every parameter, default value and applicable constraint.
- [ ] Determine return values and observable outcomes.
- [ ] Identify mutations, external interactions and side effects.
- [ ] Examine expected exceptions and failure conditions.
- [ ] Identify meaningful preconditions, postconditions and invariants.
- [ ] Review relevant dependencies and indirect behavioral effects.
- [ ] Compare existing specifications against implementation evidence.

Distinguish verified behavior from assumptions and intended requirements.

Report uncertain behavior and discrepancies rather than inventing contract information.

## E. Define and maintain contracts

Every in-scope callable declaration must have an SPS contract following the applicable project standard.

### Required fields

- `@sps` — Stable and unique specification identifier.
- `@what` — Actual purpose and responsibility.
- `@params` — Every parameter and its meaning.
- `@sideEffects` — Mutations, I/O, network, database and other external effects.

### Conditional fields

- `@returns` — Returned values and their meaning.
- `@throws` — Expected exceptions and error conditions.
- `@pre` — Meaningful preconditions.
- `@post` — Meaningful postconditions.
- `@invariants` — Conditions that must remain true.

Explicitly represent absent parameters and side effects according to the project standard.

When contract maintenance is authorized:

1. Review the existing implementation and specification.
2. Determine which contract elements are affected.
3. Create missing contracts for new in-scope declarations.
4. Update affected fields to reflect verified implementation behavior.
5. Preserve stable identifiers and unaffected contract information.
6. Reconcile obsolete references and inventory entries.
7. Validate the resulting contracts.

Preserve identifiers across renames and relocations when callable identity remains unchanged.

Never change implementation behavior solely to satisfy documentation requirements.

## F. Verify contract integrity

- [ ] Every affected declaration has an applicable specification.
- [ ] Specification identifiers are unique and stable.
- [ ] Required and applicable conditional fields are present.
- [ ] Documented parameters match the implementation signature.
- [ ] Return values and failure conditions are accurate.
- [ ] Side effects and external interactions are documented.
- [ ] Preconditions, postconditions and invariants remain accurate.
- [ ] Existing guarantees have not been silently removed or weakened.
- [ ] Obsolete, contradictory and duplicated contract information is identified.
- [ ] Applicable inventory entries and references remain synchronized.

Identify specification drift even when implementation signatures remain unchanged.

Report discrepancies between actual implementation behavior and approved behavioral requirements without silently changing either.

## G. Validate compliance

Use an independent validator as the authority for structural SPS compliance.

### Validation availability

- [ ] Determine whether applicable validation tooling exists.
- [ ] Verify that the validator supports the relevant languages and declarations.
- [ ] Identify incomplete scans, unsupported constructs and unavailable comparison data.
- [ ] Distinguish manual contract review from independent structural validation.

When validation tooling is unavailable, perform applicable manual review and disclose its limitations.

Manual review cannot establish independently validated structural compliance.

Audits remain read-only regardless of missing infrastructure.

### Incremental validation — Mode A

Check newly created and modified callable declarations, including signature, implementation and contract changes.

Compare against a known revision or saved inventory containing relevant content hashes. Include newly created files.

When no reliable comparison base exists, perform full validation and disclose the fallback. Never misclassify historical violations as newly introduced violations.

### Full validation — Mode B

Check every in-scope callable declaration across the repository.

Use full validation for initialization, repository audits, baseline establishment, CI and release verification where applicable.

### Validation requirements

- [ ] Verify inventory completeness and applicable exclusions.
- [ ] Verify specification coverage and required fields.
- [ ] Verify identifier uniqueness and signature alignment.
- [ ] Verify applicable structural and formatting rules.
- [ ] Distinguish existing violations from newly introduced violations.
- [ ] Report unsupported languages, parsing failures and incomplete scans.
- [ ] Record validation scope, results and affected locations.

During initialization, exercise the validator against compliant and non-compliant examples and execute both validation modes.

Report zero matching declarations explicitly. Never interpret missing tooling, incomplete scans or skipped checks as successful validation.

Structural validation does not establish semantic accuracy. Evaluate contract accuracy against implementation evidence independently.

## H. Complete

- [ ] Confirm the requested deliverable is complete.
- [ ] Account for affected callable declarations and specifications.
- [ ] Confirm applicable inventory entries and references remain synchronized.
- [ ] Report validation results and supporting evidence.
- [ ] Separate existing compliance debt from newly introduced violations.
- [ ] Disclose unresolved discrepancies, limitations and outstanding work.

Distinguish successful initialization, completed maintenance, structural compliance and semantic accuracy.

Initialization may establish an explicitly documented baseline of existing violations. Outstanding baseline violations do not constitute full compliance.

Never declare full compliance while applicable violations remain unresolved or required validation remains incomplete.
