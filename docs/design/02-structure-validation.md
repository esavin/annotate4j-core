# Structure Validation Design

## Overview

`annotate4j.core.validation` verifies that a class hierarchy can be loaded/dumped by the
reflection-based engine before any binary data is touched. Validation is read-only, recursive
over field types and `HasSubclass` subclasses, and reports every problem as a subclass of
`ValidationException`.

## Architecture / Components

### Validator contract and composite
**File:** src/main/java/annotate4j/core/validation/Validator.java, src/main/java/annotate4j/core/validation/ValidatorImpl.java
**Purpose:** single method contract and the default chain of validators. The contract is
split into load and dump validation (issue 21): the loader instantiates every nested type,
the dumper never does, so the no-arg constructor check is a load-only requirement; the
until-EOF placement check runs in both flavours, because a misplaced container can be
written but never read back. The
interface provides `validateForLoad` / `validateForDump` as default methods delegating to
`validate`, keeping third-party `Validator` implementations source-compatible.
**API / Interface:**
```java
public interface Validator {

    public void validate(Class clazz) throws ValidationException;

    default void validateForLoad(Class clazz) throws ValidationException {
        validate(clazz);
    }

    default void validateForDump(Class clazz) throws ValidationException {
        validate(clazz);
    }

}
```
```java
    @Override
    public void validate(Class clazz) throws ValidationException {
        // validate() keeps the strictest, load-oriented contract (issue 21)
        validateForLoad(clazz);
    }

    @Override
    public void validateForLoad(Class clazz) throws ValidationException {
        new SupportedTypeValidator(true).validate(clazz);
        new DuplicateFieldOrderIndexValidator().validate(clazz);
        new OrderedFieldValidator().validate(clazz);
        // an until-EOF container that is not the last thing on the stream can be written
        // but never read back: rejected for load and dump alike
        new UntilEofPlacementValidator().validate(clazz);
    }

    @Override
    public void validateForDump(Class clazz) throws ValidationException {
        // the dumper writes from an existing instance and never instantiates nested
        // types, so the no-arg constructor check (issue 21) does not apply
        new SupportedTypeValidator(false).validate(clazz);
        new DuplicateFieldOrderIndexValidator().validate(clazz);
        new OrderedFieldValidator().validate(clazz);
        new UntilEofPlacementValidator().validate(clazz);
    }
```

### TypeGraphWalker
**File:** src/main/java/annotate4j/core/validation/TypeGraphWalker.java
**Purpose:** the shared recursive walker over the type graph of a structure (issue 19). Before
issue 19 every validator unwrapped container fields on its own and the traversals diverged
(`DuplicateFieldOrderIndexValidator` skipped `Map`, `OrderedFieldValidator` unwrapped only
`List`), so a nested structure reachable only through a `Map` or an array escaped the accessor
and duplicate-index checks. The walker resolves the nested types of a field — the component
type of an array, the element type of a `List`, the key and value types of a `Map`, or the
declared type of an ordinary field — and traverses the graph reachable from a root class
(field nested types, superclass links and `HasSubclass` subclasses), calling the visitor once
per class node with a visited-set cycle guard.
Only the `FieldOrder`-annotated fields of a node are unwrapped into the walk: they are the
fields the loader reads and the dumper writes (`FieldsBuilder.buildFields`), so every other
field — a helper, static or transient field such as a `Logger`, a `Date` or a cache — is
skipped entirely and is not part of the validated type graph. The walker used to descend
into the type of every declared field, which dragged JDK classes into the checks and failed
the validation of a structure carrying such a helper field with an
`UnsupportedTypeException` naming a JDK internal member.
**API / Interface:**
```java
    public enum EdgeKind {
        /** the declared type of an ordinary (non-container) field — a nested structure */
        STRUCTURE,
        /** the component type of an array, the element type of a {@code List}, or a key/value type of a {@code Map} */
        CONTAINER
    }
```
```java
    public interface Visitor {
        boolean visit(Class<?> node) throws ValidationException;
    }
```
```java
    public void walk(Class<?> root) throws ValidationException
    public static List<Node> nestedTypes(Field field) throws UnsupportedTypeException
    static Collection<Class<?>> subclassesOf(Class<?> node) throws ValidationException
```
`nestedTypes` resolves `List`/`Map` type arguments through the shared `GenericTypeResolver`
rules (issue 18) and rejects a raw, nested, wildcard or type-variable generic with
`UnsupportedTypeException` naming the declaring class, the field and the actual unsupported
`Type`. `walk` visits the superclass chain before the node itself, so a visitor that keeps
per-hierarchy state (the `FieldOrder` index scopes of `DuplicateFieldOrderIndexValidator`)
can derive a node's scope from its superclass; the visitor returns `false` to prune the
traversal below a node. `HasSubclass` subclasses are enumerated by instantiating the
implementation, reporting a missing/inaccessible/throwing no-arg constructor as
`ValidationInstantiationException` / `ValidationIllegalAccessException`. The enumeration is
the shared `TypeGraphWalker.subclassesOf(Class)`, which `SupportedTypeValidator` and
`UntilEofPlacementValidator` use as well: it keeps that failure reporting and treats a
`null` collection from `getSubclasses()` as "no subclasses" — it used to surface as a
`NullPointerException`.

### SupportedTypeValidator
**File:** src/main/java/annotate4j/core/validation/SupportedTypeValidator.java
**Purpose:** guarantee that every ordered field of the hierarchy (and of every inheritor) is a
type the engine can read.
**API / Interface:** the base set of supported simple types lives in a static set
`SUPPORTED_SIMPLE_TYPES`, filled once and copied into the per-call traversal state on
every `validate()` call:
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
    private final boolean checkNoArgConstructors;

    public SupportedTypeValidator() {
        this(true);
    }

    public SupportedTypeValidator(boolean checkNoArgConstructors) {
        this.checkNoArgConstructors = checkNoArgConstructors;
    }

    @Override
    public void validate(Class clazz) throws ValidationException {
        // the public top-level entry point: every call gets a fresh traversal state
        new ValidationRun().validate(clazz, false);
    }
```
```java
    private class ValidationRun {

        private final Set<Class> processedClasses = new HashSet<Class>();
        private final Set<Class> supportedClasses = new HashSet<Class>(SUPPORTED_SIMPLE_TYPES);
        private final Set<Class> inProgressClasses = new HashSet<Class>();
        private final List<Class> validationPath = new ArrayList<Class>();
        private final List<Boolean> mandatoryEdgePath = new ArrayList<Boolean>();
```
All mutable validation state lives in a fresh `ValidationRun` created by every top-level
`validate()` call (issue 24), so the instance holds only the `checkNoArgConstructors`
configuration and can be reused — sequentially or in parallel — without leaking results
between validations or retaining them in the JVM. A class is added to `processedClasses`
only after a successful validation, and to `supportedClasses` only after the whole class —
fields, superclass chain and the `HasSubclass` switch checks — validated successfully
(before issue 24 the class was added to `supportedClasses` before the switch checks
completed, so a retry after a failure skipped them and passed);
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
The nested types of a field (the `List` element type, the `Map` key and value types, the
array component type, or the declared type of an ordinary field) are resolved through
`TypeGraphWalker.nestedTypes(Field)` (issue 19), which applies the shared
`GenericTypeResolver` rules (issue 18 — only a direct class type argument resolves; a raw,
nested, wildcard or type-variable generic is rejected with `UnsupportedTypeException` naming
the class, the field and the actual unsupported `Type`). A resolved node whose type is
itself an array is rejected up front with `UnsupportedTypeException` (issue 20): an array
can never be a container entry — the loader reads container entries through
`readContainerEntry` / `readClassInstance`, which can not instantiate array classes, and
the dumper rejects the same shapes — so an array whose component is itself an array
(`int[][]`, `Item[][]`) and a `List`/`Map` element, key or value type that is an array
(`List<int[]>`, `Map<String, int[]>`) never reach the supported-set check (where the
primitive array classes would wrongly accept them). Each remaining resolved node is checked
against the supported set and anything else is validated recursively, with the node's
`EdgeKind` deciding whether the edge is a container edge (a base case) or a mandatory
structure edge. The container branches match the
exact declared types only (`List.class.equals(fieldType)` / `Map.class.equals(fieldType)`);
a concrete `List`/`Map` subtype is rejected up front by `isUnsupportedContainerSubtype`
with `UnsupportedTypeException` naming the declaring class, the field and the type
(issue 05). A class whose hierarchy has no
`FieldOrder`-annotated field fails with `MissingOrderedFieldsException`. When the class directly
implements `HasSubclass` (or its deprecated predecessor `HasInheritor`), each class enumerated by
`TypeGraphWalker.subclassesOf(clazz)` is instantiated and checked with
`clazz.isInstance(obj)`, failing with `InheritanceException` if it is not in the hierarchy.
When `checkNoArgConstructors` is set (load validation, issue 21), every resolved nested
type that passes the structure recursion — a nested structure field, a `List`/`Map` entry,
an array component — is additionally checked by `checkNoArgConstructor`: the loader creates
every nested object through the no-argument constructor of its class — what
`getDeclaredConstructor()` answers, kept by `MemberCache.noArgConstructor` as one value per
class — and instantiates it without `setAccessible` (`GenericLoader.readNestedClassInstance`),
so the nested type must be a concrete public class with a public no-arg constructor. A
missing no-arg constructor or an abstract class raises `ValidationInstantiationException`
(the loader would fail with `NoSuchMethodException` / `InstantiationException`); a non-public
constructor or class raises `ValidationIllegalAccessException` (the loader would fail with
`IllegalAccessException`) — both naming the class before any reading starts. The check runs
after the structure recursion, so unsupported types (a `Float` field, a `Collection`-typed
field, an interface) keep their `UnsupportedTypeException` contract, and it also runs for a
nested type already memoised in `supportedClasses`, because a class may have been validated
through a superclass link, which the loader never instantiates. A constructor that itself
throws can not be detected statically and stays a load-time `FieldReadException` with the
`InvocationTargetException` cause. Dump validation (`Validator.validateForDump`) clears the
flag: the dumper writes from an existing instance and never instantiates nested types.

Class accessibility is checked for load and dump validation alike, because both the loader
and the dumper invoke the getters and setters of every class that declares ordered fields
through reflection from the library package — which the JVM rejects for a non-public class,
however public its accessors are. `doValidate` therefore tests
`Modifier.isPublic(clazz.getModifiers())` at the end of a successful validation of a node
(the validated root class, a nested type, a superclass or a `HasSubclass` subclass) and
raises `InaccessibleStructureClassException`, a subclass of
`ValidationIllegalAccessException` (the type load validation always reported for a
non-public nested class, so existing catch blocks keep matching). Running last, the check
never masks a structural problem, and it closes the two cases the issue-21 constructor
check leaves open: the root class, which nobody instantiates, and nested types under dump
validation.

### DuplicateFieldOrderIndexValidator
**File:** src/main/java/annotate4j/core/validation/DuplicateFieldOrderIndexValidator.java
**Purpose:** a byte stream can contain each position only once, so two ordered fields of the
same hierarchy must not share an index.
**API / Interface:** the traversal is driven by the shared `TypeGraphWalker` (issue 19), so
the check covers nested structures reached through `List` elements, `Map` keys/values and
array components as well. The visitor keys one index scope per class hierarchy by the visited
node and checks each ordered field of the node:
```java
                Set<Integer> scope = new HashSet<Integer>();
                Set<Integer> superScope = scopes.get(node.getSuperclass());
                if (superScope != null) {
                    scope.addAll(superScope);
                }
                scopes.put(node, scope);
                for (Field field : node.getDeclaredFields()) {
                    FieldOrder order = AnnotationHelper.getAnnotationOrNull(field, FieldOrder.class);
                    if (order != null && !scope.add(order.index())) {
                        throw new DuplicateFieldOrderIndexException(node.getName(), field.getName(), order.index());
                    }
                }
```
Because the walker visits the superclass chain before the node itself, a node starts with a
copy of its superclass scope — superclass fields share the node's index space — while sibling
classes and unrelated nested types each get their own independent scope. All state is local
to a single `validate()` call, so a validator instance can be reused and a failed validation
does not pollute the next one.

### OrderedFieldValidator
**File:** src/main/java/annotate4j/core/validation/OrderedFieldValidator.java
**Purpose:** visitor over every `FieldOrder`-annotated field; a field without the annotation
is never read or written, so it is skipped and nothing about it is validated. The traversal is driven by the
shared `TypeGraphWalker` (issue 19): nested structures are visited wherever they appear — as
ordinary field types, as `List` elements, as `Map` keys/values, as array components and as
`HasSubclass.getSubclasses()` — so the per-field accessor and container checks cover every
type the loader can reach (before issue 19 only `List` was unwrapped and a `Map` or array
nested type escaped these checks). `List` is the only supported collection
container, and only with the exact declared type `java.util.List` (issue 05 — the loader
and the dumper dispatch containers on the exact `List`/`Map` classes, so a concrete
subtype such as `ArrayList`, `LinkedList` or `HashMap` would be silently read/written as
zero bytes): an ordered field whose type is a `Collection` but not exactly `List`, or a `Map`
subtype that is not exactly `Map`, is rejected with `UnsupportedTypeException`. Container
type arguments are resolved by the walker through the shared
`GenericTypeResolver` (issue 18) — a raw
`List`, a nested generic such as `List<List<String>>`, a wildcard and a type variable are
rejected with
`UnsupportedTypeException` instead of being parsed out of the generic type string.
**API / Interface:**
```java
    private void internalValidate(Class clazz, Field field) throws ValidationException {
        if (!List.class.equals(field.getType()) && !Map.class.equals(field.getType())) {
            // issue 28: a List/Map container field does not require a setter — the loader
            // fills the container returned by the getter in place (append semantics) and
            // never calls a setter for it; a setter is needed only when the getter returns
            // null at load time, which the loader reports with a managed
            // FieldReadException. Every other field type is always stored through a setter.
            new SetterValidator(field).validate(clazz);
        }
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
  exist and be public (`(mod | 1) != mod` ⇒ `SetterNotFoundException`). It runs only for
  non-container fields (issue 28): a `List`/`Map` container field is exempt because the loader
  fills the container returned by the getter in place (append semantics) and never calls a
  setter for it — a setter is needed only when the getter returns `null` at load time, which
  the loader reports with a managed `FieldReadException`. The exemption applies uniformly to
  the load and dump validation contracts.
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
  Two more declarations are rejected as configuration errors. An annotation that names no
  size source at all — `value() == -1`, an empty `fieldName()` and `untilEof() == false` —
  is `DeclarationProblem.NO_SIZE_SOURCE` in the shared `checkDeclaration` rules and raises
  `MissingContainerSizeSourceException` (the loader and the dumper report the same problem
  with the same diagnosis from `ContainerSizeHelper.describeProblem`). A `String` field
  carrying both `ContainerSize` and `StringTerminator` raises
  `AmbiguousStringSizeException`: the loader reads the value up to the terminator and
  ignores the declared size, while the dumper enforces that size, so the pair has no single
  well-defined meaning.

### UntilEofPlacementValidator
**File:** src/main/java/annotate4j/core/validation/UntilEofPlacementValidator.java
**Purpose:** reject an `@ContainerSize(untilEof = true)` container that can not be the last
thing an instance reads from the stream. Such a container has no size and consumes
everything up to the end of the stream, so whatever is read after it always fails with an
unexpected end of stream and `load(dump(x))` can never succeed — although every per-field
and per-class check passes, because the problem lies in the placement. The validator runs
in both `ValidatorImpl` flavours.
**API / Interface:**
```java
    @Override
    public void validate(Class clazz) throws ValidationException {
        new Run().checkMisplaced(clazz, new HashSet<Class<?>>());
    }
```
`checkMisplaced(Class, Set)` walks the ordered fields of a class hierarchy in
`FieldOrder` sequence and the nested structures that end it, and recurses into the
`HasSubclass` subclasses. Three placements are rejected with `MisplacedUntilEofException`:
an until-EOF container that is not the last ordered field of its hierarchy; the same when
the structure is switchable and `continuationReadsFields` finds a listed subclass that
declares ordered fields of its own (they are read after the switch); and a nested structure
that reaches an until-EOF container while not being the last structure-typed field of its
parent — through a container edge or a non-last field. Reachability is decided by
`reachesEof(Class)`: true when the hierarchy of the class declares an until-EOF container or
a nested type of it does. Its memo is written only for a final result — a cycle cut in the
type graph yields a provisional `false` that is not memoized, since the cut edge could have
changed it — so recursive types terminate and a container hidden behind a cycle is still
found. A nested structure ending with an until-EOF container is legal when it is the last
field of its parent, which is the last field of its own parent, and so on up to the
validated root: the chain of last fields is what makes it the last thing on the stream. All
mutable state lives in the per-call `Run`, so a validator instance is reusable.

### Exception hierarchy
**File:** src/main/java/annotate4j/core/validation/exceptions/
`ValidationException` is the base; siblings include `UnsupportedTypeException`,
`MissingOrderedFieldsException`, `DuplicateFieldOrderIndexException`, `SetterNotFoundException`,
`GetterNotFoundException`, `InheritanceException`, `AmbiguousContainerSizeValueException`,
`MissingContainerSizeException`, `AmbiguousUntilEofException`,
`InvalidContainerSizeException`, `InvalidContainerSizeCorrectorException`,
`MissingContainerSizeFieldException`, `WrongContainerSizeTypeException`,
`CounterFieldNotInitializedException`, `MandatoryRecursionException`,
`ValidationInstantiationException`,
`ValidationIllegalAccessException` and its subclass `InaccessibleStructureClassException`
(a non-public structure class whose accessors the loader or the dumper would have to invoke),
`MissingContainerSizeSourceException` (a `@ContainerSize` without any size source) and
`AmbiguousStringSizeException` (a `String` field with both `@ContainerSize` and
`@StringTerminator`) and `MisplacedUntilEofException` (an until-EOF container that is not
the last thing read from the stream).

## Design Decisions

- **Until-EOF containers must be last** — `@ContainerSize(untilEof = true)` consumes
  everything up to the end of the stream, so it has exactly one legal position: the last
  thing a structure reads. Every other placement can be written but never read back, which
  is a property of the placement rather than of any single field, so no per-field check can
  see it; `UntilEofPlacementValidator` decides it with a path-aware walk and a memoized
  reachability query. The rule is checked for load and dump validation alike.
- **Static validation, dynamic runtime** — the loader/dumper assume valid metadata; the
  validators move those mistakes to a pre-flight check with descriptive exceptions.
- **Visitor + composite** — `ValidatorImpl` chains independent validators, while
  `OrderedFieldValidator.internalValidate` composes field-level validators, so both new
  whole-hierarchy checks and new per-field checks can be added without touching the others.
- **Memoisation for cyclic/large hierarchies** — per-call `processedClasses` /
  `supportedClasses` sets in `SupportedTypeValidator`'s `ValidationRun` (a fresh run per
  top-level `validate()` call, issue 24; a class is memoised only after a
  successful validation, so a failed validation fails again on retry) with a separate
  `inProgressClasses` set detecting cycles in the type graph. The other traversals are
  driven by the shared `TypeGraphWalker` (issue 19), whose visited set guards against
  cycles and shared nested types and lives only for one `walk()` call; the per-node state
  of a visitor (the `FieldOrder` index scopes of `DuplicateFieldOrderIndexValidator`) is
  likewise local to a single `validate()` call, so validator instances hold no state
  between validations.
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
- **Access is validated for load and dump alike** — a structure class that declares
  ordered fields must be public, whichever validation flavour is used: both the loader and
  the dumper invoke its accessors through reflection from the library package. The check
  runs last in `doValidate`, after everything else about the class validated fine, so it
  never masks a structural problem; a non-public superclass without ordered fields is
  harmless, because none of its members is ever accessed.
- **Load/dump validation split (issue 21)** — before issue 21 only `HasSubclass`
  implementations and their alternates were checked for an accessible no-arg constructor, so
  an ordinary nested class with an arg-only or private constructor passed validation and
  failed at load time inside `GenericLoader`. Load validation (`Validator.validateForLoad`,
  and `ValidatorImpl.validate`, which keeps the strictest contract) now statically checks
  every nested type the loader would instantiate; dump validation
  (`Validator.validateForDump`) skips the check because the dumper never instantiates nested
  types. The split is expressed as default methods on `Validator`, so third-party validator
  implementations stay source-compatible.

## Source Files

- src/main/java/annotate4j/core/validation/Validator.java - validation contract
- src/main/java/annotate4j/core/validation/ValidatorImpl.java - default validator chain
- src/main/java/annotate4j/core/validation/TypeGraphWalker.java - shared recursive type graph walker (issue 19)
- src/main/java/annotate4j/core/validation/SupportedTypeValidator.java - supported type traversal
- src/main/java/annotate4j/core/validation/DuplicateFieldOrderIndexValidator.java - index uniqueness
- src/main/java/annotate4j/core/validation/OrderedFieldValidator.java - field visitor
- src/main/java/annotate4j/core/validation/UntilEofPlacementValidator.java - until-EOF placement checks (load and dump validation)
- src/main/java/annotate4j/core/validation/FieldValidator.java - abstract field validator base
- src/main/java/annotate4j/core/validation/SetterValidator.java - setter presence/visibility
- src/main/java/annotate4j/core/validation/GetterValidator.java - getter presence/visibility/type
- src/main/java/annotate4j/core/validation/ContainerValidator.java - container size metadata
- src/main/java/annotate4j/core/validation/exceptions/WrongContainerSizeTypeException.java - non-numeric container size type/getter
- src/main/java/annotate4j/core/validation/exceptions/MandatoryRecursionException.java - mandatory type-graph cycle without a base case
- src/main/java/annotate4j/core/validation/exceptions/MisplacedUntilEofException.java - an until-EOF container that is not the last thing read from the stream
- src/main/java/annotate4j/core/validation/exceptions/ValidationException.java - base exception
- src/main/java/annotate4j/core/validation/exceptions/ValidationInstantiationException.java - instantiation failure
- src/main/java/annotate4j/core/validation/exceptions/ValidationIllegalAccessException.java - access failure
- src/main/java/annotate4j/core/validation/exceptions/InaccessibleStructureClassException.java - non-public structure class whose accessors the loader or the dumper would have to invoke
- src/main/java/annotate4j/core/bin/utils/FieldsBuilder.java - field enumeration used by the validators
- src/main/java/annotate4j/core/bin/utils/GenericTypeResolver.java - shared generic container type argument resolution rules (issue 18)
- src/main/java/annotate4j/core/bin/utils/MemberCache.java - the cache the loader takes the no-argument constructor of a nested type from (one value per class)
- src/test/java/annotate4j/core/tests/validation/ValidatorTest.java - TestNG validation test
- src/test/java/annotate4j/core/tests/validation/NestedContainerTraversalValidationTest.java - TestNG test: nested `Map`/array types are traversed by every validator (issue 19)
- src/test/java/annotate4j/core/tests/validation/NestedConstructorValidationTest.java - TestNG test: nested types without an accessible no-arg constructor are rejected before load; dump validation skips the check (issue 21)
- src/test/java/annotate4j/core/tests/utils/CauseException.java - expected-exception annotation for test data

---
*Last updated: 2026-12-11*
*Areas: annotate4j-core, annotate4j.core.validation*
