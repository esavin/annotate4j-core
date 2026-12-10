# annotate4j-core — Project Documentation

> annotate4j-core — Java library. Navigation hub for the project documentation map.
> The documentation is part of the project and is maintained together with the code:
> a change that adds or alters a capability must update it in the same commit —
> see [Maintaining This Documentation](#maintaining-this-documentation).

- **Default branch:** `master`

## Repository / Module Map

`README.md` describes the project as a small library that maps binary file formats onto Java
classes: a compact set of format-independent annotations describes the layout, and a
generic loader reads such annotated structures from a stream into Java objects.

Build: Maven, single jar module — `pom.xml` declares `groupId` `annotate4j`, `artifactId`
`annotate4j-core`, `version` `1.0`, Java release `21` (`maven.compiler.release`),
TestNG `7.9.0` (test scope). All build plugins are pinned to explicit versions in
`pom.xml`, the Maven version is pinned by the Maven Wrapper (`./mvnw`), and the JAR is
byte-reproducible via `project.build.outputTimestamp` — see
[Reproducible Build and Pinned Toolchain](./build-reproducibility.md) (issue 34).
Tests live under `src/test/java`.

Java packages (all under the `annotate4j.core` root package):

- `annotate4j.core` (root interfaces) — `Loader`, `DumpBuilder`, `Converter`,
  `StructureDescriptor`, `HasSubclass` (`HasInheritor` is its deprecated predecessor),
  `StringResolver`.
  Files: `src/main/java/annotate4j/core/`.
- `annotate4j.core.exceptions` — checked failure types: `ConversionException`
  (`ConvertationException` is its deprecated misspelled predecessor) and
  `UnsupportedGenericClassesException` for the `Converter` contract,
  `InheritorNotFoundException` for the `HasSubclass` subclass lookup.
  Files: `src/main/java/annotate4j/core/exceptions/`.
- `annotate4j.core.annotation` — format-independent prefix/postfix annotations placed on
  fields: `FieldPrefix`, `FieldPostfix`.
  Files: `src/main/java/annotate4j/core/annotation/`.
- `annotate4j.core.bin.annotation` — binary-layout annotations `FieldOrder`, `LittleEndian`,
  `ContainerSize`, `Inject` (repeatable, via `InjectContainer`), `StringTerminator` and
  `SkipBytes`.
  Files: `src/main/java/annotate4j/core/bin/annotation/`.
- `annotate4j.core.bin.loader` — loading machinery: abstract `GenericLoader` and concrete
  `InputStreamLoader` (numeric scalars, arrays, `List` and `Map` containers, `String` fields and
  nested structures). Files: `src/main/java/annotate4j/core/bin/loader/`.
- `annotate4j.core.bin.dump` — `OutputStreamBuilder` (`DumpBuilder` implementation) that
  writes annotated objects back to a binary stream. Files: `src/main/java/annotate4j/core/bin/dump/`.
- `annotate4j.core.bin.utils` — reflection/annotation helpers (`FieldsBuilder`,
  `ReflectionHelper`, `AnnotationHelper`), the reflection caches keyed by `Class` — ordered
  field arrays, field setters, injection setters, no-argument constructors and field
  getters (`MemberCache`) — class switching (`ClassSwitcher`, `ClassSwitcherImpl`,
  `ExternalClassProvider`) and casting (`CastHelper`, `CastHelperImpl`).
  Files: `src/main/java/annotate4j/core/bin/utils/`.
- `annotate4j.core.bin.exceptions` / `annotate4j.core.bin.dump.exceptions` — binary
  read/write exceptions. Files: `src/main/java/annotate4j/core/bin/`.
- `annotate4j.core.validation` — structure validation of annotated classes:
  `Validator`, `ValidatorImpl`, `SupportedTypeValidator`, `DuplicateFieldOrderIndexValidator`,
  `OrderedFieldValidator`, `UntilEofPlacementValidator`, `ContainerValidator`,
  `SetterValidator`, `GetterValidator`, `FieldValidator`, the shared `TypeGraphWalker`,
  plus `annotate4j.core.validation.exceptions`.
  Files: `src/main/java/annotate4j/core/validation/`.
- `annotate4j.core.worker` — generic worker interfaces `Worker`, `IdentityMapWorker`,
  `ToStringWorker`. Files: `src/main/java/annotate4j/core/worker/`.

**Entry points:**

- `annotate4j.core.bin.loader.InputStreamLoader(InputStream is, Object instance)` followed by
  `load()` — read a binary stream into an annotated object graph.
- `annotate4j.core.bin.dump.OutputStreamBuilder(OutputStream out)` followed by `dump(Object obj)`
  — write an annotated object graph back to a stream.
- `annotate4j.core.validation.ValidatorImpl.validate(Class clazz)` — validate an annotated
  structure class (`validateForLoad` / `validateForDump` split the load-only no-arg
  constructor check, issue 21).

## Function Documentation

- [Annotated Binary Loader](./functions/01-annotated-binary-loader.md) - load binary data into annotated Java objects
- [Binary Dumper](./functions/02-binary-dumper.md) - write annotated objects back to a binary stream
- [Structure Validator](./functions/03-structure-validator.md) - validate annotated structure classes

## Technical Design Documents

- [Binary Loading Architecture](./design/01-binary-loading-architecture.md) - how annotations drive field-by-field binary reading
- [Structure Validation Design](./design/02-structure-validation.md) - validator chain and its checks

---

## Maintaining This Documentation

This documentation must evolve with the code. When your change adds a user-facing
capability, materially changes behavior or architecture, or renames/moves/deletes source
files, update the affected documents **in the same commit**. Follow:

- [update-documents.md](./update-documents.md) — when a change requires a doc update,
  templates, quality checklist;
- [project-conventions.md](./project-conventions.md) — project-specific rules: source
  path style, area tags, ground-truth rules.

In short:

- New capability → new or updated doc in `functions/` (+ a navigation link above).
- Architecture/design change → update `design/`.
- Renames/moves/deletions → fix every cited path (search the docs for the old path).
- Bump `*Last updated:*` in every file you touch.

> **Provenance:** the initial map was generated from the project's commit history up to
> `4a4ea10626f2` ("fix import in test") and verified against the tree at that commit on
> 2026-12-04; since then it is maintained manually together with the code.

*Last updated: 2026-12-11*
*Areas: annotate4j-core*
