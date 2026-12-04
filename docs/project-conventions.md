# Project Conventions — annotate4j-core

> Per-project rules for maintaining the documentation in `docs/`. The generic methodology
> (when to update, templates, quality checklist) lives in
> [`./update-documents.md`](./update-documents.md). Read both files before updating the docs.

## Identity
- **Project name:** annotate4j-core
- **Default branch:** master
- **Language:** Java
- **Layout:** single-module Maven project (`pom.xml`)

## Stack / language conventions
- **Language:** Java (sources under `src/main/java`, tests under `src/test/java`, `.java` files).
- **Build:** Maven (`pom.xml`), single-module jar `annotate4j:annotate4j-core`; tests use TestNG.
- **What the library is:** a small library that maps binary file formats onto Java class
  hierarchies via a compact set of format-independent annotations, plus a generic loader
  that reads such annotated structures from binary streams into Java objects.
- **Module / package shape:** single package tree `annotate4j.core`:
  - `annotate4j.core.annotation` — the user-facing annotations placed on Java fields/classes;
  - `annotate4j.core.bin` — binary stream readers/writers and the loading machinery;
  - `annotate4j.core.validation` — structure/size validation of annotated classes.
- **Authoritative rules:** none beyond this file; the repo has only a short `README.md`.

## Source path style (IMPORTANT)
- Cite source files as paths **relative to the repository root** — exactly as they
  appear in the repository (e.g. `src/main/java/...`, `src/test/java/...`).
- Never prefix paths with `docs/` or with the name of the folder the repository clone
  lives in: such paths do not resolve.

## Ground truth rules (IMPORTANT)
- The **only** source of truth is the current repository content.
  Do not use prior knowledge about this project — other releases, older versions,
  forks, upstream articles or public documentation — for package names, class/method
  names, option keys, entry points or file paths.
- Every identifier (class, method, field, constant, option key) you mention must have
  been **read from the repository in the current session**; copy signatures and option
  keys **verbatim** (copy-paste, never retype from memory).
- If you cannot verify something in the repository, do not write it — omit it or mark
  it explicitly as unverified in the doc footer.

## Area tags
Documents are tagged `*Areas: ...*` by **package / subsystem**. Examples:
`*Areas: annotate4j.core.annotation*`, `*Areas: annotate4j.core.bin*`,
`*Areas: annotate4j.core.validation*`.

## Notes for contributors
- Include short interface/API snippets in design docs where helpful — copied verbatim
  from the source file you read.
- When files are renamed or deleted, search the docs for every citation of the old path
  (`grep -rn "old/path/File.java" docs/`) and fix them all; remove references to deleted
  files.

---
*Last updated: 2026-12-04*
