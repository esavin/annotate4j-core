# How to Update Project Documentation

## Purpose

This document is the methodology for maintaining the hierarchical documentation
database of annotate4j-core. It tells contributors (humans and LLM agents alike) **when**
a code change must be reflected in the docs and **how** to do it.

Everything that is **specific to this project** (language, path conventions, area tags,
framework idioms) lives in a separate file:

→ [`./project-conventions.md`](./project-conventions.md)

When you update the docs, follow this methodology **and** the project conventions together.

The documentation lives in `docs/` and maps the capabilities of the project.

> **The docs folder layout is fixed.** The docs root contains *exactly*:
> `README.md`, `update-documents.md`, `project-conventions.md`, `functions/`, and
> `design/` — nothing else. Do not create any other files or subfolders, and do not
> mirror the source tree's directory names inside `functions/` or `design/`.

## Core Goal

Maintain a **navigable map** of the project: a reader can find, by reading a short
description, the source code that implements a user-facing function or capability, and
understand how the pieces fit together.

This means:
- **Document functions and architecture**, not bug history, not formatting, not every
  refactor. The map must stay small and high-signal.
- Every documented function **traces to source files** with concrete paths.
- The map is **updated together with the code** — in the same commit/PR that changes
  behavior.

---

## Documentation Structure (3 levels)

### Level 1 — `README.md` (the hub)
**Location:** `docs/README.md`
**Purpose:** High-level overview and navigation hub.
**Contents:** project description; repository/module map; links to all function docs;
links to all design docs; key entry-point source references.
**Update when:** a new module/package/area is introduced; project direction changes; a
new function/design doc is added (to keep navigation complete).

### Level 2 — Function Documentation
**Location:** `docs/functions/*.md`
**Naming:** `<number>-<function-name>.md` (e.g. `01-annotated-binary-loader.md`). Numbers
keep the index stable; reuse the lowest free number for new files.
**Purpose:** Describe each **user-facing capability / function** — *what* it does.
**Granularity:** one doc per capability CLUSTER, not per function symbol — related
functions share a doc; only standalone marquee features get their own.
**Template:**
```markdown
# <Function Name> Function

## Description
Brief description of what this function does from the user's perspective.

## Key Features
- Feature 1
- Feature 2

## Related Documentation
### Technical Details
- [Related Design Document](../design/<number>-<name>.md) - Design overview
### Source Files
- src/path/to/file.ext - Main implementation
- src/path/to/other.ext - Supporting code
### Related Functions
- [Related Function](./<number>-<name>.md) - Connection description

## Implementation Notes
Brief implementation details relevant for developers.

---
*Last updated: YYYY-MM-DD*
*Areas: <area>*
```
**Update when:** a new function is implemented; function behavior changes; source files
for this function are added/removed.

### Level 3 — Design Documentation
**Location:** `docs/design/*.md`
**Naming:** `<number>-<topic>.md` (e.g. `01-binary-loading-architecture.md`).
**Purpose:** Technical design — *how* and *why* — with source references.
**Template:**
````markdown
# <Topic> Design

## Overview
Brief overview of the design area.

## Architecture / Components
### Component Name
**File:** src/path/to/file.ext
**Purpose:** What this component does
**Features:**
- Feature 1
**API / Interface:**
```<lang>
// code example / interface shape — copied VERBATIM from the source file
```

## Design Decisions
Key decisions and rationale.

## Source Files
### Category
- src/path/to/file.ext - Description

---
*Last updated: YYYY-MM-DD*
*Areas: <area>*
```
**Update when:** architecture changes; new components; design patterns change; source
organization changes.

> **Source path style:** cite source files as paths **relative to the repository root**
> — exactly as they appear in the repository (e.g. `src/main/java/...`,
> `src/test/java/...`). Never prefix paths with `docs/` or with the name of the folder
> the repository clone lives in; such paths do not resolve. Every identifier and
> signature must be copied **verbatim** from a source file you have actually read —
> the repository is the only source of truth, not prior knowledge of the project
> (other versions, forks, articles).

---

## When a code change requires a doc update

Apply this classification to your change (a commit or a pull request):

**UPDATE the docs** when the change:
- adds a new user-facing function, API entry point, or capability;
- introduces a new module/package, service, or subsystem worth a design note;
- materially changes the behavior or interface of an existing documented function;
- adds a significant architectural pattern or cross-cutting mechanism;
- renames/moves/deletes source files cited in the docs (path hygiene — see below).

**SKIP** (no doc change) when the change is only:
- a bug fix with no new capability;
- refactoring, formatting, lint, style, build/CI, dependency bumps;
- tests, docs-only changes, chores, typos, perf micro-tweaks.

When in doubt, lean toward **SKIP** — the map must stay high-signal. A real new function
is almost always obvious from the diff.

## How to update

1. **Check existing docs first.** Read `docs/README.md` and the relevant `functions/`
   and `design/` files. Decide whether this is a **new** doc or an **update** to an
   existing one. Never duplicate an already-documented function.
2. **Create or update** the function doc and/or design doc per the templates, citing the
   source files **as they exist now**.
3. **Update `docs/README.md` navigation** — add links for any new doc; refresh the
   module map if a new module/package appeared.
4. **Bump timestamps** (`*Last updated: YYYY-MM-DD*`) in every file you actually modify.
5. **Tag areas** (`*Areas: ...*`) per the conventions file.
6. Be **surgical**: touch only docs that correspond to real code changes. Do not rewrite
   untouched areas. Do not fabricate.

### Renames, moves and deletions (path hygiene)
A change that renames/moves/deletes files cited in docs requires a path-fix pass, even
when it otherwise looks like a pure refactor:
- Search the docs for **every** mention of the old path
  (`grep -rn "old/path/File.java" docs/`) and replace it with the new path, or remove/
  rewrite the reference if the file is gone.
- Fix navigation links in `docs/README.md` that point to renamed docs.
- Rationale: a documentation map that still points at pre-rename paths is worse than
  no map at all — the reader cannot find the code.

### Quality checklist (run before committing doc changes)
1. **layout** — only the fixed docs-root entries exist (`README.md`,
   `update-documents.md`, `project-conventions.md`, `functions/`, `design/`);
2. **naming** — `functions/` and `design/` files match `<number>-<name>.md`, numbers
   unique per directory;
3. **links** — every relative markdown link resolves to an existing doc;
4. **paths** — every cited repository path exists in the current tree
   (`grep -rhoE "src/[a-zA-Z0-9/._-]+" docs/ | sort -u` and check each one);
5. **orphan nav** — every `functions/` and `design/` doc is linked from `docs/README.md`;
6. **hub sections** — `docs/README.md` keeps BOTH fixed navigation sections
   (`## Function Documentation` and `## Technical Design Documents`); never delete or
   rename a section heading.

---

## What counts as a "function" or "capability"

For this library, a Level-2 function doc is warranted by:

- **Public API surface** — entry points an integrating project calls
  (e.g. `InputStreamLoader`, `OutputStreamBuilder`, `ValidatorImpl`);
- **Annotations that change runtime behavior** — the format-description annotations are
  this library's primary user interface;
- **Extension points** — interfaces a format project implements (`HasInheritor`,
  `StructureDescriptor`, `ExternalClassProvider`, `Converter`);
- **Config-gated or annotation-gated features.**

A "function" is something a user or integrator would **name and look up**. An internal
helper class is not a function (it belongs in a design doc, if anywhere).

---

## Documentation Principles

1. **Developer-centric** — include full repository-root-relative source paths, short
   interface/API snippets copied verbatim from the source, and links to authoritative
   convention notes.
2. **Traceability** — every function links to source; every design links to
   implementation; every doc carries an `*Areas:*` tag and a timestamp.
3. **Ground truth** — the repository is the only source; no identifiers from memory,
   no facts from other versions or forks of the project.
4. **Hierarchy** — `README.md` navigates; function docs say *what*; design docs say
   *how/why*. Detail increases top → bottom.
5. **Maintainability** — consistent templates; one topic per file; bump timestamps on
   edit.
6. **High signal / low noise** — document capabilities and architecture, not history.

## File Organization
```
<repository root>/
└── docs/                          # the docs root
    ├── README.md                  # Level 1: navigation hub
    ├── update-documents.md        # this methodology
    ├── project-conventions.md     # project-specific rules (paths, areas, ground truth)
    ├── functions/                 # Level 2: function docs (only <number>-<name>.md)
    └── design/                    # Level 3: technical design docs
```

No other files or subfolders belong under the docs root.

## DO / DON'T
**DO:** update docs in the same commit/PR as the code change; update timestamps; link
related docs; use repository-root-relative source paths; keep docs in sync with code
(including renames and deletions); tag areas; check existing docs before creating new
ones; copy signatures and option keys verbatim from the source.
**DON'T:** duplicate content across docs; put implementation detail in function docs;
leave broken links; cite files that no longer exist; invent identifiers from prior
knowledge of the project; forget `docs/README.md` navigation; use vague filenames;
document bug fixes or formatting; fabricate changes that aren't in the code.

---
*Last updated: 2026-12-04*
*Document: update-documents.md (annotate4j-core)*
