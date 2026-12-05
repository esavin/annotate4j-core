# Structure Validation Design

## Overview

`annotate4j.core.validation` verifies that a class hierarchy can be loaded/dumped by the
reflection-based engine before any binary data is touched. Validation is read-only, recursive
over field types and `HasSubclass` subclasses, and reports every problem as a subclass of
`ValidationException`.

## Architecture / Components

### Validator contract and composite
**File:** src/main/java/annotate4j/core/validation/Validator.java, src/main/java/annotate4j/core/validation/ValidatorImpl.java
**Purpose:** single method contract and the default chain of validators.
**API / Interface:**
```java
public interface Validator {
    public void validate(Class clazz) throws ValidationException;
}
```
```java
    @Override
    public void validate(Class clazz) throws ValidationException {
        new SupportedTypeValidator().validate(clazz);
        new DuplicateFieldOrderIndexValidator().validate(clazz);
        new OrderedFieldValidator().validate(clazz);
    }
```

### SupportedTypeValidator
**File:** src/main/java/annotate4j/core/validation/SupportedTypeValidator.java
**Purpose:** guarantee that every ordered field of the hierarchy (and of every inheritor) is a
type the engine can read.
**API / Interface:** the base set of supported simple types lives in a static set
`SUPPORTED_SIMPLE_TYPES`, filled once and copied into per-instance state on construction:
```java
    private static final Set<Class> SUPPORTED_SIMPLE_TYPES = new HashSet<Class>();

    static {
        SUPPORTED_SIMPLE_TYPES.add(int.class);
        SUPPORTED_SIMPLE_TYPES.add(Integer.class);
        SUPPORTED_SIMPLE_TYPES.add(short.class);
        SUPPORTED_SIMPLE_TYPES.add(Short.class);
        SUPPORTED_SIMPLE_TYPES.add(long.class);
        SUPPORTED_SIMPLE_TYPES.add(Long.class);
        SUPPORTED_SIMPLE_TYPES.add(byte.class);
        SUPPORTED_SIMPLE_TYPES.add(Byte.class);
        SUPPORTED_SIMPLE_TYPES.add(String.class);
        SUPPORTED_SIMPLE_TYPES.add(int[].class);
        SUPPORTED_SIMPLE_TYPES.add(byte[].class);
        SUPPORTED_SIMPLE_TYPES.add(long[].class);
        SUPPORTED_SIMPLE_TYPES.add(short[].class);
    }
```
```java
    private final Set<Class> processedClasses = new HashSet<Class>();
    private final Set<Class> supportedClasses = new HashSet<Class>(SUPPORTED_SIMPLE_TYPES);
    private final Set<Class> inProgressClasses = new HashSet<Class>();
    private final List<Class> validationPath = new ArrayList<Class>();
    private final List<Boolean> mandatoryEdgePath = new ArrayList<Boolean>();
```
All validation state is per instance (`ValidatorImpl` creates a new `SupportedTypeValidator`
per `validate()` call), so nothing is shared between validations or retained by the JVM. A
class is added to `processedClasses` only after a successful validation, and
`inProgressClasses` (add on enter, remove in `finally`) detects cycles in the type graph.
When a cycle is detected, the parallel stacks `validationPath` / `mandatoryEdgePath` decide
what it means (issue 02): every path entry records whether the class was entered through a
mandatory edge — a nested-structure field (read unconditionally; the annotation model has no
presence marker for nullable/conditional links) or a superclass link (superclass fields are
always read) — or through a container edge (a `List`/`Map`/array element type). A cycle made
only of mandatory edges (`isMandatoryCycle`) has no base case: loading it would recurse
without ever consuming a terminating empty container, so it is rejected with
`MandatoryRecursionException` carrying the cycle path (`describeCycle`, e.g. `A -> B -> A`).
A cycle that crosses at least one container edge is allowed — an empty container is the base
case that terminates the recursion at load time.
For a `List` field the element type is resolved through the shared `GenericTypeResolver`
(issue 18 — only a direct class type argument resolves; a raw, nested, wildcard or
type-variable generic yields `null` and is rejected with `UnsupportedTypeException` naming
the class, the field and the actual unsupported `Type`), for a `Map` field
both key and value types are resolved the same way and each is checked by
`validateContainerEntryType(Class clazz, Field field, Class entryType)` (a supported type passes,
anything else is validated recursively), for an array the
component type; anything else is validated recursively. The container branches match the
exact declared types only (`List.class.equals(fieldType)` / `Map.class.equals(fieldType)`);
a concrete `List`/`Map` subtype is rejected up front by `isUnsupportedContainerSubtype`
with `UnsupportedTypeException` naming the declaring class, the field and the type
(issue 05). A class whose hierarchy has no
`FieldOrder`-annotated field fails with `MissingOrderedFieldsException`. When the class directly
implements `HasSubclass` (or its deprecated predecessor `HasInheritor`), each class from
`getSubclasses()` is instantiated and checked with
`clazz.isInstance(obj)`, failing with `InheritanceException` if it is not in the hierarchy.

### DuplicateFieldOrderIndexValidator
**File:** src/main/java/annotate4j/core/validation/DuplicateFieldOrderIndexValidator.java
**Purpose:** a byte stream can contain each position only once, so two ordered fields of the
same hierarchy must not share an index.
**API / Interface:** `private void validate(Class clazz, Set<Integer> set)` recurses into the
superclass first, then
```java
            if (order != null) {
                if (set.contains(order.index())) {
                    throw new DuplicateFieldOrderIndexException(clazz.getName(), field.getName(), order.index());
                } else {
                    set.add(order.index());
                }
            }
```
The two-argument constructor `DuplicateFieldOrderIndexValidator(Set<Class> processedSwitches, Set<Class> processedTypes)`
propagates traversal state to child validators so each nested type is visited once but gets its
own index set.

### OrderedFieldValidator
**File:** src/main/java/annotate4j/core/validation/OrderedFieldValidator.java
**Purpose:** visitor over every `FieldOrder`-annotated field; also follows nested field
types and `HasSubclass.getSubclasses()`. `List` is the only supported collection
container, and only with the exact declared type `java.util.List` (issue 05 — the loader
and the dumper dispatch containers on the exact `List`/`Map` classes, so a concrete
subtype such as `ArrayList`, `LinkedList` or `HashMap` would be silently read/written as
zero bytes): a field whose type is a `Collection` but not exactly `List`, or a `Map`
subtype that is not exactly `Map`, is rejected with `UnsupportedTypeException`, and the
element type of a `List` field is resolved from the
field's generic type by `getListElementType(Class clazz, Field field)` through the shared
`GenericTypeResolver` (issue 18) — a raw
`List`, a nested generic such as `List<List<String>>`, a wildcard and a type variable are
rejected with
`UnsupportedTypeException` instead of being parsed out of the generic type string.
**API / Interface:**
```java
    private void internalValidate(Class clazz, Field field) throws ValidationException {
        new SetterValidator(field).validate(clazz);
        new GetterValidator(field).validate(clazz);
        new ContainerValidator(field).validate(clazz);
    }
```
This method is documented in the class Javadoc as the extension point for custom validators.
`systemTypes` (`String`, `Short`, `Integer`, `Byte`, `Long`) are not recursed into.

### Field validators
**File:** src/main/java/annotate4j/core/validation/FieldValidator.java and its subclasses
**Purpose:** per-field checks; `FieldValidator` is `abstract` and holds `protected Field field`.
- `SetterValidator` — `ReflectionHelper.getSetter(clazz, field.getName(), field.getType())` must
  exist and be public (`(mod | 1) != mod` ⇒ `SetterNotFoundException`).
- `GetterValidator` — a public no-argument getter must exist and its return type must equal the
  field type (`GetterNotFoundException`).
- `ContainerValidator` — validates `ContainerSize`:
  a container field (`List`, `Map` or array) without the annotation raises
  `MissingContainerSizeException` (issue 14 — the element count is unknown, so the structure
  is not loadable). The declaration rules themselves come from the shared
  `ContainerSizeHelper.checkDeclaration` (issue 16 — the same checks drive the loader and
  the dumper): the mode is resolved by the fact a source is set — `value() == -1` is the
  reserved "not set" marker, every `value() >= 0` (including zero) is a valid fixed size,
  `value() < -1` raises `InvalidContainerSizeException`; `untilEof() = true` must not be
  combined with `value()`, `fieldName()` or `corrector()` (`AmbiguousUntilEofException`)
  and is only allowed on container fields (`UnsupportedTypeException` otherwise); any
  fixed value combined with `fieldName()` raises `AmbiguousContainerSizeValueException`;
  a non-zero `corrector()` with a fixed `value()` raises
  `InvalidContainerSizeCorrectorException` (the corrector applies only to the
  counter-based mode). Otherwise (the counter-based mode) it looks the named counter up in
  `FieldsBuilder.buildFields(clazz)`.
  When a field with that name exists, its type must be numeric
  (`checkForNumberType`) and its `FieldOrder.index()` must not be greater than the container
  field's (`CounterFieldNotInitializedException`). When no such field exists, the validator
  falls back to a getter — `ReflectionHelper.getGetter(clazz, cs.fieldName())` — and checks its
  return type instead; only if that getter is also absent does it raise
  `MissingContainerSizeFieldException`. The numeric check accepts `Number`, `int`, `long`,
  `byte` or `short` and otherwise raises `WrongContainerSizeTypeException`.

### Exception hierarchy
**File:** src/main/java/annotate4j/core/validation/exceptions/
`ValidationException` is the base; siblings include `UnsupportedTypeException`,
`MissingOrderedFieldsException`, `DuplicateFieldOrderIndexException`, `SetterNotFoundException`,
`GetterNotFoundException`, `InheritanceException`, `AmbiguousContainerSizeValueException`,
`MissingContainerSizeException`, `AmbiguousUntilEofException`,
`InvalidContainerSizeException`, `InvalidContainerSizeCorrectorException`,
`MissingContainerSizeFieldException`, `WrongContainerSizeTypeException`,
`CounterFieldNotInitializedException`, `MandatoryRecursionException`,
`ValidationInstantiationException` and
`ValidationIllegalAccessException`.

## Design Decisions

- **Static validation, dynamic runtime** — the loader/dumper assume valid metadata; the
  validators move those mistakes to a pre-flight check with descriptive exceptions.
- **Visitor + composite** — `ValidatorImpl` chains independent validators, while
  `OrderedFieldValidator.internalValidate` composes field-level validators, so both new
  whole-hierarchy checks and new per-field checks can be added without touching the others.
- **Memoisation for cyclic/large hierarchies** — per-instance `processedClasses` /
  `supportedClasses` sets in `SupportedTypeValidator` (a class is memoised only after a
  successful validation, so a failed validation fails again on retry) with a separate
  `inProgressClasses` set detecting cycles in the type graph; instance
  sets in `OrderedFieldValidator` / `DuplicateFieldOrderIndexValidator` do the same for the
  other traversals.
- **Mandatory cycles rejected, container cycles allowed (issue 02)** — before issue 02 any
  detected cycle simply broke the validation recursion, so a structure like
  `class SelfOnly { @FieldOrder(index = 1) SelfOnly next; }` validated successfully and then
  recursed until `StackOverflowError` at load time. The loader reads a nested-structure
  field unconditionally (there is no presence marker for nullable links), so a cycle made
  only of such mandatory edges (plus superclass links, whose fields are always read) can
  never terminate and is rejected with `MandatoryRecursionException`; a cycle crossing a
  container edge keeps a base case — an empty container — and stays legal. The static check
  is paired with the loader's runtime `maxNestingDepth` guard (see
  [Binary Loading Architecture Design](./01-binary-loading-architecture.md)), which bounds
  the recursions static analysis can not see.
- **Reflection-only, instantiate-to-inspect** — `HasSubclass` implementations are instantiated
  to enumerate alternates, which is why validation requires accessible no-argument constructors
  (`ValidationInstantiationException`, `ValidationIllegalAccessException` otherwise).

## Source Files

- src/main/java/annotate4j/core/validation/Validator.java - validation contract
- src/main/java/annotate4j/core/validation/ValidatorImpl.java - default validator chain
- src/main/java/annotate4j/core/validation/SupportedTypeValidator.java - supported type traversal
- src/main/java/annotate4j/core/validation/DuplicateFieldOrderIndexValidator.java - index uniqueness
- src/main/java/annotate4j/core/validation/OrderedFieldValidator.java - field visitor
- src/main/java/annotate4j/core/validation/FieldValidator.java - abstract field validator base
- src/main/java/annotate4j/core/validation/SetterValidator.java - setter presence/visibility
- src/main/java/annotate4j/core/validation/GetterValidator.java - getter presence/visibility/type
- src/main/java/annotate4j/core/validation/ContainerValidator.java - container size metadata
- src/main/java/annotate4j/core/validation/exceptions/WrongContainerSizeTypeException.java - non-numeric container size type/getter
- src/main/java/annotate4j/core/validation/exceptions/MandatoryRecursionException.java - mandatory type-graph cycle without a base case
- src/main/java/annotate4j/core/validation/exceptions/ValidationException.java - base exception
- src/main/java/annotate4j/core/validation/exceptions/ValidationInstantiationException.java - instantiation failure
- src/main/java/annotate4j/core/validation/exceptions/ValidationIllegalAccessException.java - access failure
- src/main/java/annotate4j/core/bin/utils/FieldsBuilder.java - field enumeration used by the validators
- src/main/java/annotate4j/core/bin/utils/GenericTypeResolver.java - shared generic container type argument resolution rules (issue 18)
- src/test/java/annotate4j/core/tests/validation/ValidatorTest.java - TestNG validation test
- src/test/java/annotate4j/core/tests/utils/CauseException.java - expected-exception annotation for test data

---
*Last updated: 2026-12-05*
*Areas: annotate4j-core, annotate4j.core.validation*
