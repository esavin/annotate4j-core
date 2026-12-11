# Binary Loading Architecture Design

## Overview

The library maps binary layouts onto ordinary Java classes. Format knowledge lives entirely in
annotations on the target classes; the runtime (`annotate4j.core.bin`) contains only generic
reflection code. Loading is a depth-first walk over the ordered fields of the target class,
performed by self-cloning loader instances that share one `DataInput` and one byte counter.

## Architecture / Components

### Structural interfaces (`annotate4j.core`)
**File:** src/main/java/annotate4j/core/Loader.java, src/main/java/annotate4j/core/DumpBuilder.java
**Purpose:** minimal contracts the load/dump implementations fulfil, and the plug-in points via
which a concrete format project can supply its own loader/dumper.
**API / Interface:**
```java
public interface Loader {
    Object load() throws FieldReadException;
}
```
```java
public interface DumpBuilder {
    void dump(Object obj) throws FieldWriteException;
}
```

`StructureDescriptor` (src/main/java/annotate4j/core/StructureDescriptor.java) describes a user
structure: `getStructureClass()`, `getShortDescription()`, and optional `getLoader(InputStream)`
/ `getDumpBuilder(OutputStream)` returning `null` when the standard implementations suffice.
`HasSubclass<T>` returns the concrete subclass (`getSubclass()`, `getSubclasses()`; the
deprecated predecessor `HasInheritor` with `getInheritor()`/`getInheritors()` still works
through default bridges),
`Converter<F, T>` converts between representations
(`T convert(F from, T to) throws UnsupportedGenericClassesException, ConvertationException` —
both checked exceptions live in `annotate4j.core.exceptions`,
src/main/java/annotate4j/core/exceptions/). Exception compatibility is deliberately split:
`ConversionException` (the correctly spelled name) extends the deprecated misspelled
`ConvertationException`, so old catch blocks keep working when new implementations throw
`ConversionException` (binary and behavioral compatibility); the interface itself keeps
declaring the old supertype because narrowing the throws clause would break SOURCE
compatibility — an overriding method may not widen its throws clause, so legacy
implementations declaring `throws ConvertationException` would no longer compile. New
implementations may narrow to `throws ConversionException`. The throws clause may only be
narrowed to `ConversionException` in a major release. `StringResolver`
maps an index to a
`String`. At this commit the core module only declares these interfaces — it contains no
registry of descriptors and no default loader factory.

### Annotation metadata
**File:** src/main/java/annotate4j/core/bin/annotation/ (order, byte order, containers),
src/main/java/annotate4j/core/annotation/ (prefix/postfix)
**Purpose:** the only place where layout is expressed.
- `FieldOrder` (`int index()`, `@Target(FIELD)`) — position of the field in the byte stream.
- `LittleEndian` (`@Target(FIELD)`) — reverse `short`/`int`/`long` byte order. One uniform
  rule on both the load and the dump side (issue 09): scalar fields, primitive and boxed
  numeric arrays, numeric `List` elements and numeric `Map` keys/values, sized and
  until-EOF containers alike; `byte` and non-numeric positions have no byte order, so the
  annotation is a no-op there.
- `ContainerSize` (`String fieldName()`, `long corrector()`, `long value()`,
  `boolean untilEof()`). Exactly one size source must be declared: `value()` (fixed count;
  every value of 0 or greater — including zero — is valid, `value() == -1` is the reserved
  "not set" marker, a value below -1 is a configuration error), `fieldName()` (a counter
  field read as an unsigned value of the width of its type — u1 for `byte`, u2 for `short`
  — and optionally adjusted by `corrector()`, which is only allowed in this
  mode), or `untilEof() = true` (read until the end of the
  stream, issue 14 — it must be the last thing a structure reads, the validator rejects
  every other placement with `MisplacedUntilEofException`); a container field without the
  annotation is rejected by the validator
  (`MissingContainerSizeException`) and fails fast at load time. Exactly one of the three
  sources must be set — an annotation naming none of them is
  `DeclarationProblem.NO_SIZE_SOURCE` — and a `String` field can not combine
  `ContainerSize` with `StringTerminator` (the validator rejects the pair with
  `AmbiguousStringSizeException`: the loader honours the terminator, the dumper the size).
  The declaration rules are shared by the validator, the loader and the dumper through
  `ContainerSizeHelper.checkDeclaration` (issue 16).
- `StringTerminator` (`byte value()`, default `0`, `@Target({ElementType.FIELD})`,
  `@Retention(RetentionPolicy.RUNTIME)`) — the byte that ends a `String` field value.
- `SkipBytes` (`String fieldName()`, `int value()`, `@Target({ElementType.FIELD})`,
  `@Retention(RetentionPolicy.RUNTIME)`) — skip bytes of the stream before a field value is read;
  `value()` gives a literal count, `fieldName()` names a getter that supplies a dynamic count.
- `Inject` (`String fieldName()`, `@Repeatable(InjectContainer.class)`) — copy a value from
  another field's getter into nested structures. `InjectContainer` (`Inject[] value()`,
  `@Target({ElementType.FIELD})`, `@Retention(RetentionPolicy.RUNTIME)`) is the container that
  lets one field carry several `@Inject` annotations.
- `FieldPrefix` / `FieldPostfix` (`String value()`, `boolean skipIfFieldNull()`) — ISO-8859-1
  literal bytes around a dumped string, container element or nested object; the loader
  consumes and verifies the same literals (issue 30), so prefixed fields round-trip. On
  numeric scalar fields and primitive numeric arrays the annotations are inert on both
  sides.

Annotations are resolved by `AnnotationHelper.getAnnotationOrNull(Field, Class)`, which
only inspects the field itself, so field-level placement is
what matters.

### Field ordering
**File:** src/main/java/annotate4j/core/bin/utils/FieldsBuilder.java
**Purpose:** turn a class plus its parent object into the ordered `Field[]` the loader iterates.
`buildFields(Object instance, Object parent)` merges the declared fields of the class with those
of its superclass chain, keeps only fields carrying `FieldOrder` and orders them by index
(`Field.getAnnotation(FieldOrder.class) == null` marks the rest). Two fields sharing the same
`@FieldOrder` index make `buildFields` throw `IllegalStateException` naming both fields and the
class (a duplicate would otherwise silently drop one field and desynchronize the stream).
`buildFields` fails fast with `IllegalArgumentException` when the parent object is
not an ancestor of the instance class (previously a bare `NullPointerException` deep in the
recursion). The method is called with the *parent object* so that, after a class switch, only
the fields not yet read are returned (the walk stops when it reaches the parent
object's class, by class identity). A parent object of the SAME class as the instance —
reachable through a self-switch — yields an empty array (issue 25): nothing is declared
below the class itself, so the already-read fields are never returned twice.
`buildFields(Class clazz)` is the simpler variant used by the validator (a `Set<Field>`).

The ordered field array is cached (loader performance plan, stage A). `buildFields` runs once
per nested object of a load — about a thousand times per class file of a non-trivial format —
so walking the hierarchy and examining every declared field on each call dominated the
profile of a load. The method checks its arguments and answers the same-class case first;
everything else is delegated to `MemberCache.orderedFields(instanceClass, parentClass)`, which
computes the array once per (instance class, parent class) pair (next component).

### Reflection caches (`MemberCache`)
**File:** src/main/java/annotate4j/core/bin/utils/MemberCache.java
**Purpose:** resolve by reflection once what depends on classes alone and reuse it for the
life of the classes; the home of the reflection caches of the loader performance plan
(stage A: the ordered field arrays; stage B: the setters of the fields and of the injected
values, the no-argument constructors and, for the dumper, the getters of the fields).
**API / Interface:**
```java
public static Field[] orderedFields(Class<?> instanceClass, Class<?> parentClass)
public static Method setter(Class<?> target, Field field)
public static Method injectionSetter(Class<?> receiver, String fieldName, Class<?> valueClass)
public static Constructor<?> noArgConstructor(Class<?> clazz)
public static Method getter(Class<?> target, Field field)
```
**Ordered field arrays.** A `ClassValue<ConcurrentHashMap<Class<?>, Field[]>>`: one map per
instance class, keyed by the parent class (`Object` when there is no parent). An entry lives as long
as its class and dies with it, and no call of `MemberCache` pins a class or
its class loader: an entry lives in the map of a class and refers only to classes that the
class itself extends or implements (`Object` included) — its key and the classes that
declare its fields. Three rules of the cache keep that true:
  1. **The parent class is checked at the two public entry points before anything is
     touched.** A class that is no ancestor at all is rejected with the exception
     `buildFields` has always thrown; no map, no entry and no computation exist for it.
     Kept as a key by a class that never dies (`Object`, or a primitive), such a foreign
     class would keep its class loader alive forever.
  2. **The walk up the hierarchy ends at `Object`.** `Object` never dies and extends or
     implements nothing but itself, so nothing but `Object` itself is ever brought to it —
     an entry keyed by any other class would live there for the life of the JVM. `Object`
     declares no field, so ending the walk there costs nothing.
  3. **An entry is stored only in the map of a class that extends or implements the parent
     class that keys it.** `Object` always qualifies as a key, it is immortal. Such a class
     sees the parent class through its own class loader or an ancestor of it, so the key
     never belongs to a younger class loader. Without the rule an interface asked as the
     parent class would be kept alive — with its class loader, when younger — by every
     class of the chain above the one that implements it.
- **One entry per pair, computed once when the computation succeeds.** Every pair the check
  lets through gets an entry, in the map of the asked class, whenever its computation
  succeeds; a pair that fails (a duplicate `@FieldOrder` index) gets none. An entry is
  created only by `ConcurrentHashMap.computeIfAbsent`, never by a "read — compute — put"
  sequence: several threads that meet the same pair at the same time get one computation,
  and each of them its own copy of the array. A pair whose computation fails stores nothing
  and is computed again on every call ("Failures are not cached" below).
- **Superclass levels come from their own entries.** The entry of a class takes the ordered
  fields of a superclass from the entry of that superclass for the same parent class —
  `entry(superClass, parentClass)`, a private method of `MemberCache` that holds
  `computeIfAbsent` and the copy and rejects nothing; its one test decides only whether the
  result is stored — instead of walking the class again. That holds wherever the superclass
  extends or implements the parent class (rule 3 of "Ordered field arrays"): a superclass
  above the one that implements an interface asked as the parent class gets no entry — its
  part of the chain is computed for the entry of the class below, inside that computation,
  touching no map. The walk ends at the parent class and at `Object`. Every class has a map
  of its own and a class hierarchy has no cycles, so the computation never re-enters the map
  it is running in (`computeIfAbsent` would reject that with "Recursive update"). The union
  is examined with the inherited fields first and the declared fields of the class after
  them, so the duplicate-index message is the same as without the cache.
- **No exceptions on the hot path.** A field without `@FieldOrder` is a plain result of
  `Field.getAnnotation`, not a thrown and caught pair of exceptions.
- **The caller may modify the returned array.** Every call returns a fresh copy of the cached
  array, which is never modified after it is stored. The `Field` objects are those of the
  entry: the same class pair answers the same `Field` objects for the life of the class,
  while an entry computed for another parent class may hold other `Field` objects for the
  same declaration. The setter cache relies on none of that: `Field` compares by value —
  declaring class, name and type —, so two `Field` objects of one declaration are one key.
  A read hands the cache the `Field` objects of one class pair, and a (runtime class,
  field) pair is met as the same key again whether the next read brings the same `Field`
  object or another one of the same declaration.
- **Failures are not cached.** A duplicate `@FieldOrder` index throws a newly built
  `IllegalStateException` on every call: a computation that throws records no entry for its
  own pair. The entries of the superclasses of the failing class that the walk stored before
  it reached that class stay — they are valid.
- **Checks stay before the cache.** `FieldsBuilder.buildFields` rejects a `null` instance and a
  parent that is not an ancestor and answers a parent of the same class before the cache is
  touched, with the same exceptions as before the cache. The ancestor check is one
  package-private method (`MemberCache.checkParent`) that both public entry points —
  `FieldsBuilder.buildFields` and `MemberCache.orderedFields` — apply before they touch
  anything, so the exception and its text exist once; the walk up the hierarchy does not
  repeat it. The precondition is `Object` or an ancestor of the instance class: a parent that
  is an ancestor without being on the superclass chain passes it and gets the whole chain,
  exactly as before the cache; a parent that fails it touches nothing.
- **Counters.** The package-private static counters `fieldsComputed`,
  `declaredFieldsExamined`, `unorderedFieldsExamined`, `settersComputed`,
  `injectionSettersComputed`, `constructorsComputed`, `gettersComputed`,
  `setterRequests`, `injectionSetterRequests`, `constructorRequests` and
  `getterRequests` (reset by `resetCounters()`) are
  read by the tests and the audit of the plan; nothing in the library
  resets them. `fieldsComputed` counts the computations that stored an entry — so also the
  distinct class pairs the cache holds; a computation that throws is not counted, nor is the
  part of a chain that gets no entry. `settersComputed` counts the computations of the
  setter cache, for a setter and for a missing setter alike. `injectionSettersComputed`
  counts the resolved keys of the injection setter cache — an answer that becomes an entry
  and one answered without an entry alike; an ambiguous injection is not counted.
  `constructorsComputed` counts the computations of the constructor cache, for a
  constructor and for a missing constructor alike; threads that meet a cold class at the
  same time may compute it each, once (see the constructor cache below).
  `gettersComputed` counts the computations of the getter cache, for a getter and for a
  missing getter alike.
  `setterRequests`, `injectionSetterRequests`, `constructorRequests` and `getterRequests`
  count the calls of the four member lookups: one
  increment per call that passes its argument checks, whatever the answer — computed,
  returned from the cache, answered without an entry or thrown as an ambiguity. The two
  kinds of counters exist because the counters of the computations can not see a caller that
  resolves a member by itself and never asks the cache — the key is still computed once, by
  whoever asks for it first —, while the counters of the requests can: every site that goes
  through a cache asks it on every use, so a warm load or dump computes nothing and asks all
  the same, and the tests pin that by lower bounds on the request counters. Which sites go
  through a cache, each on every use:
  - the setter of a field — `readField` for every field read, and again `readString`,
    `readClassInstance(Field)`, `readArray`, `readMap` when it created the container and the
    field copy of `CastHelperImpl.cast` for the value they store;
  - the setter of an injected value — `InputStreamLoader.injectVariable` for every value it
    injects;
  - the no-argument constructor — `GenericLoader.readNestedClassInstance` for every nested
    instance and `ClassSwitcherImpl.switchClass` for every instance of an inheritor;
  - the getter of a field — the fifteen sites of `OutputStreamBuilder`, all through
    `getterOf(Field)`, for every value they read.
  A cached miss and a rejected pair — described below — are the two cases in which such a site looks the member up itself: it repeats
  the reflective lookup on that path, as the bullets on a cached miss below say. Other
  lookups go through no cache at all, and no request counter counts them: the setter of a
  list the loader creates, which `readList` looks up by `List.class` — not by the type of
  the field — on every read that creates the list; the getters of the loader that are
  looked up by name, with no `Field` in hand — of a `List` and of a `Map` it fills
  (`readList`, `readMap`), of the counter field of `ContainerSize` and of `SkipBytes`
  (`getContainerReadSpec`, `getSkipBytes`) and of the source of an `@Inject`
  (`InputStreamLoader.load`) — and the getter of the field copy of a class switch
  (`CastHelperImpl.cast`); the two getters of a counter field in the dumper
  (`getExpectedContainerSize`, `getSkipBytes`), by name as well; the lookups of
  `ReflectionHelper` itself; and those of the validators, which run on no load or dump
  path: getters and setters by name, and constructors by class, which they instantiate
  themselves. A call rejected before the cache (`null` arguments, a field that does not
  belong to the target class) moves no counter.
- **The setter of a field.** `setter(target, field)` returns the public method named after
  the field (`setX`, built by `ReflectionHelper.getSetterName`) with one parameter of the
  type of the field, resolved against `target` — the runtime class of the instance, not the
  class that declares the field — or `null` when there is none. Before the cache this lookup
  ran on every read of an array field, of a nested structure field and of a container the
  loader creates, and once per load tree for every other field; now `readField`,
  `readString`, `readClassInstance(Field)`, `readArray`, `readMap` and the field copy of
  `CastHelperImpl.cast` only resolve through the cache, and the invocation stays in them.
  It has to: the access check of `Method.invoke` is made against the caller, so a public
  setter declared by a package-private class of the package of the loader is invocable
  from `GenericLoader` and `InputStreamLoader` and is not from `MemberCache` —
  `src/test/java/annotate4j/core/bin/loader/PackagePrivateSetterLoadTest.java` loads such
  a structure through every read that invokes a setter.
  The `Method` a lookup returns is shared by every caller of the cache, so a caller must
  not modify it — no `setAccessible`, no other change of its state.
  Storage: a `ClassValue<ConcurrentHashMap<Field, Optional<Method>>>` — one map per runtime
  class, one entry per `Field`, created only by `computeIfAbsent`.
  - *The runtime class is part of the key* (issue 11): sibling subclasses may each declare
    their own setter for a field inherited from a common parent, and the setter of one is
    not invocable on an instance of the other.
  - *A field belongs to the class it is asked for.* `setter` rejects a `Field` whose
    declaring class is neither a superclass nor an interface of the target class before
    anything is touched (`IllegalArgumentException`; the getter cache below applies the
    same check); on every path of the library the
    field comes from the ordered fields of the very instance. An entry of a foreign field
    in the map of a class that never dies would pin the class that declares it, and that
    class's class loader.
    The pair can be rejected when `instance` is replaced in the middle of a structure
    — in practice by a subclass that re-enters `load` on the same loader, loading an
    element it created with `load(element, null)` from its `readContainerEntry` hook
    instead of leaving it to a clone, or by a subclass calling `setInstance(…)` from a
    hook —: a nested structure and the inheritor of a class
    switch are loaded by clones otherwise. `setterOf` and `readField` answer the
    rejection with the lookup by name, uncached: what the reads did before the cache —
    the `FieldReadException` of a missing setter with the FINE line of issue 12, or a
    setter of the same name of the other class, invoked on the instance. The field copy
    of `CastHelperImpl.cast` can meet no rejected pair: the inheritor is an instance of
    the class of the parent object and the fields are those of the hierarchy of the
    parent.
  - *A cached miss fails exactly as the lookup did.* "No setter" is a cached answer. Where
    it is a failure (`readString`, `readClassInstance(Field)`, `readArray`, `readMap`, the
    field copy of a class switch) the caller repeats the reflective lookup on that path,
    so the genuine `NoSuchMethodException` of the JDK — not an exception built from the
    cached answer — becomes the cause of the same `FieldReadException` or `CastException`.
    Where it is tolerated (`readField` of a container that already holds data, issue 12)
    the FINE line keeps its level, its text and its thrown exception; the lookup is
    repeated only when the logger is enabled for `FINE`.
  - *No nested lookup.* The compute function calls `Class.getMethod` and nothing else of
    the library: it asks for no field list, so it can not lock the bin of a subclass
    while another thread holds the bin of a superclass in the ordered-field cache.
- **The setter of an injected value.** `injectionSetter(receiver, fieldName, valueClass)`
  returns the setter the name of the injected variable selects on `receiver` — the one
  with exactly the runtime class of the value as its parameter type first, then the most
  specific one-argument setter of that name whose parameter type the value is assignable
  to (boxed for primitives) — or `null` when there is none. It is the lookup
  `InputStreamLoader.injectVariable` ran on every injected instance before the cache,
  moved into `MemberCache` unchanged. Storage: a
  `ClassValue<ConcurrentHashMap<InjectionKey, Optional<Method>>>` — one map per receiver
  class, one entry per (field name, value class) key, created only by `computeIfAbsent`.
  - *"No suitable setter" is cached.* Most structure classes have no setter for a given
    injected value; without the cache every nested instance of every such class threw
    and caught a `NoSuchMethodException`. The WARNING that names the missing setter
    (issue 13) is still decided per load tree by `warnedInjections`, not by the cache.
  - *An ambiguity is not cached* (issue 27): the `ResolveException` is built by the
    computation of the key, nothing is stored, and every call resolves the key again and
    throws a newly built exception with the same message. A mapping function of
    `computeIfAbsent` can throw no checked exception, so the computation throws it in a
    private carrier and the lookup throws it to the caller as it is.
  - *The class of the value never outlives the receiver, and is not a hidden class.* The
    entry refers to the class of the value, so two conditions decide whether a key gets
    an entry. A hidden class (JEP 371) never gets one, nor does an array of one — a
    class that is not hidden itself and keeps its element class alive: a hidden class
    reports the loader of the class that defined it, but a weak one is kept alive by
    nothing but the references to it, and an entry in the map of a receiver class that
    lives on would be such a reference. Every other class is stored only when it is
    loaded by the bootstrap loader, by the loader of the receiver class or by an
    ancestor of that loader. A value class that fails either condition — of a younger or
    an unrelated loader, a hidden class, an array of one — is answered without an
    entry, by a lookup on every call, with the same answer: rules of lifetime, not
    errors.
- **The no-argument constructor of a class.** `noArgConstructor(clazz)` returns the
  constructor the class itself declares that takes no parameter, whatever its
  accessibility — exactly what `Class.getDeclaredConstructor()` answers — or `null`
  when the class declares none (an interface, a primitive and an array class included).
  Before the cache `GenericLoader.readNestedClassInstance` ran the lookup for every
  nested instance of every load and `ClassSwitcherImpl.switchClass` for every instance
  of an inheritor; both resolve through the cache only now, and the instantiation
  stays in them.
  It has to: the access check of `Constructor.newInstance` is made against the caller,
  so a package-private constructor, or a constructor of a package-private class, is
  invocable from the package of the loader and is not from `MemberCache` —
  `src/test/java/annotate4j/core/bin/loader/PackagePrivateConstructorLoadTest.java`
  loads a nested structure whose public class has a package-private constructor.
  `ClassSwitcherImpl` is in the package of `MemberCache`, where such a constructor
  tells no caller apart, so the call of the switcher is pinned by name:
  `src/test/java/annotate4j/core/bin/utils/PackagePrivateConstructorSwitchTest.java`
  finds `ClassSwitcherImpl.switchClass` right below `Constructor.newInstance` on the
  stack trace of a constructor that throws, and loads a switch to an inheritor with a
  package-private constructor, which a caller of another package fails.
  The call of the loader is pinned by name as well:
  `src/test/java/annotate4j/core/bin/loader/ConstructorCallerLoadTest.java` finds
  `GenericLoader.readNestedClassInstance` right below `Constructor.newInstance` on the
  stack trace of a constructor that throws.
  Nothing is made accessible (decision K6 of the plan): an abstract class, a
  non-public class, an inaccessible constructor and a constructor that throws fail
  with the same `InstantiationException`, `IllegalAccessException` and
  `InvocationTargetException` causes as before the cache.
  The `Constructor` a lookup returns is shared by every caller of the cache, so a
  caller must not modify it — no `setAccessible`, no other change of its state.
  Storage: a `ClassValue<Optional<Constructor<?>>>` — one value per class, computed
  when the class is met for the first time. There is no map inside it and it needs no
  rule of lifetime of its own: the value is the constructor that the very class
  declares, a `ClassValue` keeps no reference to its class, and a hidden class
  (JEP 371) owns its value like any other class.
  - *"There is no constructor" is cached.* A class without a no-argument constructor
    is a value of the cache, never a failure of it: the computation catches the
    `NoSuchMethodException` of the lookup. On the paths where the missing constructor
    is a failure — the load of a nested structure, the class switch — the caller
    repeats the reflective lookup, so the genuine `NoSuchMethodException` of the JDK,
    not an exception built from the cached answer, becomes the cause of the same
    `FieldReadException` (`Can not instantiate new instance of … class`) or
    `ResolveException`.
  - *One value per class, not necessarily one computation under a race.*
    `ClassValue` associates one value with a class and returns it to every caller; it
    does not promise that the value is computed once. Threads that meet a cold class
    before its value is associated may each compute it — one lookup more per racing
    thread, for that one class —, and one result is kept. The computation is a pure
    lookup, so a duplicated one changes nothing; the concurrency test of the plan pins
    at most one computation per racing thread and none after the race.
- **The getter of a field.** `getter(target, field)` returns the public method named
  after the field (`getX`, built by `ReflectionHelper.getGetterName`) without parameters,
  resolved against `target` — the runtime class of the instance — or `null` when there
  is none. Before the cache the fifteen call sites of `OutputStreamBuilder` ran
  `Class.getMethod` — and built the name — for every value they read; now
  `OutputStreamBuilder.getterOf(Field)` is the one place that resolves a getter by the
  `Field` of the value, and all fifteen sites go through it: the writers of a number, of
  a `String`, of an array of every kind, of a list, of a map and of a nested structure,
  and `checkContainerSize`, which asks for the getter of a sized container again before
  its writer does. The invocation stays in the dumper.
  It has to: the access check of `Method.invoke` is made against the caller, so a public
  getter declared by a package-private class of the package of the dumper is invocable
  from `OutputStreamBuilder` and is not from `MemberCache` —
  `src/test/java/annotate4j/core/bin/dump/PackagePrivateGetterDumpTest.java` dumps such
  a structure through every write that reads a value. The caller is pinned by name as
  well: `src/test/java/annotate4j/core/bin/dump/GetterCallerDumpTest.java` finds
  `OutputStreamBuilder` — in the method of each of the fifteen sites — right below
  `Method.invoke` on the stack trace of a getter that throws.
  The `Method` a lookup returns is shared by every caller of the cache, so a caller must
  not modify it — no `setAccessible`, no other change of its state.
  Storage: a `ClassValue<ConcurrentHashMap<Field, Optional<Method>>>` — one map per
  runtime class, one entry per `Field`, created only by `computeIfAbsent`.
  - *Not every lookup of a getter goes through the cache.* It is a cache of
    `(class, Field)` lookups. The getter of a counter field
    (`ContainerSize.fieldName()`, `SkipBytes.fieldName()`) is looked up by its name,
    with no `Field` in hand, by the dumper and by the loader alike, and so are the
    getters of a map and of a list the loader fills, of an injected value, of the field
    copy of a class switch and those of the validators.
  - *The runtime class is part of the key*, as in the setter cache: a subclass may
    override the getter of an inherited field.
  - *A field belongs to the class it is asked for.* `getter` rejects a `Field` whose
    declaring class is neither a superclass nor an interface of the target class before
    anything is touched (`IllegalArgumentException`) — the same check, in one private
    method, that `setter` applies. An entry of a foreign field in the map of a class
    that never dies would pin the class that declares it, and that class's class loader.
    On every path of the library the field is one of the ordered fields of the very
    instance. The pair can be rejected when `instance` is replaced in the middle of a dump — in
    practice by a subclass that re-enters `dump` on the same builder, calling it from its
    `writeListElement` hook for an element instead of letting the element to a child
    builder — and `getterOf` answers
    the rejection with the lookup by name, uncached: what every site did before the
    cache, the `FieldWriteException` of a missing getter or a getter of the same name
    of the other class.
  - *A cached miss fails exactly as the lookup did.* "No getter" is a cached answer.
    `getterOf` repeats the reflective lookup on that path, so the genuine
    `NoSuchMethodException` of the JDK — not an exception built from the cached answer —
    becomes the cause of the same `FieldWriteException`
    (`Cannot find getter for … in class …`) on every dump.

### Loader (`GenericLoader` / `InputStreamLoader`)
**File:** src/main/java/annotate4j/core/bin/loader/GenericLoader.java
**Purpose:** all reading primitives, container handling and cloning.
**API / Interface:**
```java
public abstract class GenericLoader implements Loader, Cloneable {
    protected DataInput in;
    protected Object instance = null;
    Object parent = null;
    CountingInputStream countingStream;
    protected final long[] readByteCount = {0};
    public static final int DEFAULT_MAX_NESTING_DEPTH = 256;
    public static final int DEFAULT_MAX_FIXED_STRING_BYTES = Integer.MAX_VALUE;
    protected int maxFixedStringBytes = DEFAULT_MAX_FIXED_STRING_BYTES;
    public static final long DEFAULT_MAX_CONTAINER_ELEMENTS = Long.MAX_VALUE;
    protected long maxContainerElements = DEFAULT_MAX_CONTAINER_ELEMENTS;
    protected int maxNestingDepth = DEFAULT_MAX_NESTING_DEPTH;
    protected final int[] nestingDepth = {0};
    Map<String, Object> injectedVariable;
    boolean isNeedInjection = false;
    ClassSwitcher cs = new ClassSwitcherImpl();
```
With the exception of `in` and `instance`, the loader state (`parent`, `countingStream`,
`injectedVariable`, `isNeedInjection`, `cs`) is package-private and the helper read methods
(`readClassInstance`, `readContainer`, `readNumber`, ...) are package-private, `protected`
or `private` — none is public. Callers use the `Loader` interface implemented by
`InputStreamLoader`. A format project subclasses `InputStreamLoader` (or `GenericLoader`)
and overrides the `protected` extension points — the read methods `readList`, `readMap`,
`readContainerEntry`, `verifyPrefix` / `verifyPostfix` and `getContainerReadSpec`, the
end-of-stream helpers `streamPosition`, `isEndOfStream`, `isTruncatedElement` and
`truncatedStreamException`, the list element hook `addListElement` and the deprecated
`getContainerSize` bridge — and the self-cloning keeps the subclass in charge of the whole
load tree. annotate4j-classfile's `EntrySizeSupportLoader` is the one such subclass.
`InputStreamLoader` (src/main/java/annotate4j/core/bin/loader/InputStreamLoader.java) wraps an
`InputStream` in a `DataInputStream`:
```java
public InputStreamLoader(InputStream is, Object instance) {
```
and implements `load()`: iterate `FieldsBuilder.buildFields(instance, parent)` → per field, handle
`Inject` / `InjectContainer` → `readField(f)` → then ask the `ClassSwitcher` whether the instance must be replaced
by an inheritor.

A nested instance is created by `GenericLoader.readNestedClassInstance(Class)`: the
no-argument constructor of the class comes from `MemberCache.noArgConstructor(Class)`
(the "Reflection caches" component above): one value per class — at most one computation
per racing thread —, reused by every nested instance; before the cache the lookup ran for
every nested instance of every load. The instantiation itself stays in the loader, which
the access check of `Constructor.newInstance` requires of the caller.

Setters are resolved once per (runtime class, `Field`) pair by `MemberCache.setter(Class, Field)`
(the "Reflection caches" component above). `InputStreamLoader.readField` asks it for the field
before the field is read, and the reads that store a value through a setter —
`GenericLoader.readString`, `readClassInstance(Field)`, `readArray`, `readMap` when it created
the container, and the field copy of `CastHelperImpl.cast` — ask it for the same pair and get
the same `Method`; before the cache `readString` looked the setter up once per load tree and
the others on every single read.
The per-instance setter map of issue 08 is gone; its two reasons to live in the instance are
met by the cache. The resolved setter depends on the runtime class of the instance
(`instance.getClass()`), and a cache shared by every load could hand a sibling subclass the
setter resolved for another one — so the runtime class is part of the key of the cache. And a
static `HashMap` mutated from `load()` was a thread-safety hazard that pinned every loaded
`Field` forever — the cache is a `ClassValue` with a `ConcurrentHashMap` per class, written
only by `computeIfAbsent`, whose entries die with their class. A missing setter is answered
from the cache as well; the component above says how every path keeps failing — or staying
silent — exactly as the reflective lookup did.

Annotation metadata is memoised in the loader instance for `SkipBytes`: `GenericLoader.getSkipBytes(Field f)`
keeps the resolved holder in a per-instance map (issue 08 — the one lookup cache that still
lives in the loader):
```java
protected final Map<Field, SkipBytes> skipBytesForField = new HashMap<>();
```
The map holds the resolved `SkipBytes` annotation itself; a field without the annotation is
cached as a `null` value and `getSkipBytes` guards the lookup with
`if (!skipBytesForField.containsKey(f))`, so "not looked up yet" and "no annotation" stay
distinguishable and a missing annotation costs one lookup per field. A non-zero `value()` is
returned as-is, otherwise the getter
`ReflectionHelper.getGetter(instance.getClass(), fieldName())` is invoked and its numeric result is
used (a negative counter is read with the unsigned width of its type, see the counter
paragraph below). A broken counter configuration is an error, not a silent zero skip
(issue 10): a missing getter, a non-numeric value and a negative count (literal or
resolved, after the unsigned reinterpretation of the counter) are rejected with a
`FieldReadException`, and a failing getter invocation is
wrapped in one too; `OutputStreamBuilder.getSkipBytes` applies the same rules with a
`FieldWriteException`, so the two sides can never disagree on the padding width.
`InputStreamLoader.readField` applies the result at the very start of the method:
```java
int skipBytes = getSkipBytes(f);
if (skipBytes > 0) {
    skipFully(skipBytes);
}
```
`skipFully(int skipBytes)` (issue 10) guarantees the exact skip: `DataInput.skipBytes()` may
legally return less than requested — including `0` — even when data is available, so the loop
repeats `in.skipBytes(remaining)` until the count is consumed and reads and discards one byte
(`in.readByte()`) when a skip makes no progress; an end of stream inside the padding raises an
`EOFException`, which `readField` wraps into a stream-EOF-marked `FieldReadException` — a
truncated padding is always an error, even in front of an until-EOF or zero-length container
that would otherwise terminate "successfully" on the untouched padding bytes. Every skipped or
discarded byte is counted into `readByteCount`, preserving the issue-01 zero-progress accounting.

`readContainer(Field f)` dispatches on the field type: `java.util.List` → `readList`, array →
`readArray`, `String.class` → `readString`, `java.util.Map` → `readMap`; anything else returns
`false` so the caller falls through to `readClassInstance`. `readList` and `readMap` resolve
the element/key/value types of the field's generic type through the shared
`GenericTypeResolver` rules (issue 18, the same rules the validators apply): only a direct
class type argument is readable, so a raw container, a nested generic, a wildcard or a type
variable fails with a `FieldReadException` naming the class, the field and the actual
unsupported `Type` — never with an unchecked `ClassCastException`. `readString` supports three encodings,
selected with two `AnnotationHelper.getAnnotationOrNull` lookups:
```java
StringTerminator t = AnnotationHelper.getAnnotationOrNull(f, StringTerminator.class);
ContainerSize containerSize = AnnotationHelper.getAnnotationOrNull(f, ContainerSize.class);
```
The local is deliberately not named `cs`: that name would shadow the `ClassSwitcher cs` field
`GenericLoader` itself declares — the collision that caused the original `readString` bug.
With `StringTerminator` present the value is read until `t.value()` is seen by
`readNullTerminatedString(byte terminator)` — a loop on `in.readUnsignedByte()` that decodes the
bytes as ISO-8859-1. Otherwise `ContainerSize` selects a fixed-size read:
`new String(readByteArray(checkedFixedStringLength(f, getContainerReadSpec(f).size())), StandardCharsets.ISO_8859_1)`.
The private `checkedFixedStringLength(Field f, long size)` guard (issue 15) converts the resolved
`long` size into the one checked `int` length that drives both the buffer allocation and the read:
a size outside `0..Integer.MAX_VALUE`, or above the `maxFixedStringBytes` limit configured with
`setMaxFixedStringBytes(int)` (default `DEFAULT_MAX_FIXED_STRING_BYTES` = `Integer.MAX_VALUE`,
lower it for untrusted input), fails with a `FieldReadException` before anything is allocated —
previously the `long` size was narrowed to `int` only for the allocation, so a size of `2^32`
allocated a zero-length buffer and then wrote into it (`ArrayIndexOutOfBoundsException`).
`readByteArray(int)` allocates the buffer and fills it with `DataInput.readFully`, which raises
an `EOFException` when the stream ends early.
Allocation guards: a count taken from the stream drives allocations that happen in full
before the first element is read — every sized array, and the buffer of a fixed-size
`String`. Before anything is allocated, `checkDeclaredContainerSize(Field, Class, long,
boolean)` checks the declared size of every sized container field against the
`maxContainerElements` limit (`setMaxContainerElements(long)`, default
`DEFAULT_MAX_CONTAINER_ELEMENTS` = no limit), and for the containers allocated in full it
applies the two unconditional rules of `checkAllocatable(Field, String, long, int)`: a
length above `MAX_ALLOCATABLE_LENGTH` (`Integer.MAX_VALUE - 2`, the largest array length
the JVM allocates — HotSpot refuses more with "Requested array size exceeds VM limit"
whatever the heap) and a size that does not fit `maxHeapBytes()` (the JVM maximum heap;
`protected`, so a subclass or a test can pin it). A request that could never succeed fails
with a managed `FieldReadException` instead of an `OutOfMemoryError`; the same
`checkAllocatable` call guards `checkedFixedStringLength`. A sized list or map grows
element by element, so only the limit applies there.
`ContainerSize.untilEof()` is rejected for `String` fields with a `FieldReadException` (a
string value needs a terminator or a fixed size, issue 14). With neither
annotation the field defaults to a null-terminated string, terminator `0`; `getContainerReadSpec`
is not called in that branch.
When both annotations are present the terminator branch wins. The terminated branches wrap
`EOFException` in `FieldReadException`; the fixed-size branch propagates the raw `IOException`
from `readByteArray`.

`readMap(Field f)` treats a `Map` field like a list of pairs. It resolves both generic
parameters as
key and value class through the shared `GenericTypeResolver` rules (issue 18 — only a
direct class type argument resolves; a raw, nested, wildcard or type-variable generic
fails with a `FieldReadException` naming the class, the field and the actual unsupported
`Type` instead of an unchecked `ClassCastException`), obtains the target map from the
getter (an existing `Map` is filled in place),
otherwise allocates `new HashMap()` and stores it with the setter of the field — resolved
against the runtime class by the declared type of the field, once per (runtime class,
field) pair by `MemberCache.setter`, through the private `setterOf` of `GenericLoader`. The
setter is resolved before the read loop starts
(issue 28): when the getter returned `null` and there is no setter to install the new
container, the load fails fast with a `FieldReadException` before any pair is read from the
stream. Pairs are read with
`readContainerEntry(keyClass, f)` / `readContainerEntry(valueClass, f)`, i.e. with the
container field, so a `LittleEndian` annotation on the map field applies to numeric keys and
values (issue 09) — the same endianness rule as for lists and arrays, centralized in
`GenericLoader.isBigEndian(Field)`. One pair is one element for the end-of-stream boundary
check: for an until-EOF map an `EOFException` before the key of the next pair terminates the map
normally, while an end of stream after the pair has started (a complete key without its value,
or a cut-off key) fails the load with a truncated-stream `FieldReadException` (issue 14 —
previously the in-flight key was silently put into the map with whatever value or partial
instance was available). `readList` follows
the same shape: fill the list returned by the getter, and only call the setter when the loader
created the list itself (with the same fail-fast setter resolution). Both loops wrap the
container mutation (`addListElement` / `map.put`, issue 28): an immutable container returned by the
getter (`List.of()`, `Map.of()`, `Collections.unmodifiableList`, ...) raises a
`FieldReadException` naming the class, the field and the element/pair index, with the
`UnsupportedOperationException` kept as the cause — never a raw unchecked exception after a
partial read. The list loop stores every element through the protected hook
```java
    protected long addListElement(Field f, List list, Object element) throws FieldReadException {
        list.add(element);
        return 1;
    }
```
and adds the returned number of positions to its counter: a format whose stream entries do
not map one-to-one to list elements overrides the hook instead of copying the loop. The
model is the Java constant pool, where a `CONSTANT_Long_info` occupies two positions but is
kept as one object followed by a `null` placeholder — annotate4j-classfile used to override
`readList` with a copy of the loop and lost every later fix of it. The dump side has the
counterpart `OutputStreamBuilder.writeListElement(Field f, List list, int index)`, which
skips such placeholders before the null contract sees them.

The numeric read helpers (`readLong`, `readInt`, `readShort`, `readByte`) and the array
readers (`readByteArray`, `readShortArray`, `readIntArray`, `readLongArray`) are thin wrappers
over `DataInput` that additionally accumulate the bytes they consume into the shared
`readByteCount` counter (issue 01) — together with `readNullTerminatedString` and the
actually skipped bytes of `SkipBytes` in `InputStreamLoader.readField`, they cover every read
path of the loader tree.

Container and skip counts resolved from a counter field (`ContainerSize.fieldName()` /
`SkipBytes.fieldName()`) are read as unsigned numbers of the width of the counter's type,
through the one rule shared by the loader and the dumper,
`ContainerSizeHelper.unsignedCounterValue(long, Number)`
(src/main/java/annotate4j/core/bin/utils/ContainerSizeHelper.java). A `byte`/`Byte` counter
is a u1: a negative value — the sign-extended form of an unsigned value in 128..255 — is
reinterpreted with `& 0xFF` (so a byte counter holding the unsigned value 200, read as
-56, yields 200). A `short`/`Short` counter is a u2: a negative value is reinterpreted
with `& 0xFFFF` (so a short counter holding the unsigned value 40000, read as -25536,
yields 40000). A counter of any other numeric type (`int`, `long`, ...) is not
reinterpreted, so a negative one stays negative. The type is that of the value the counter
getter returns — a getter declared `byte` or `short` returns a `Byte` or a `Short` — and a
non-negative value is used as is. Previously the value alone decided and every negative
counter in the range -1 to -255 was read as an unsigned byte: a `short` counter in that
range is now read as an unsigned short (-200 is 65336, formerly 56), and a negative
counter of another numeric type in that range is now rejected as negative instead of
being read as an unsigned byte. `getContainerReadSpec` applies
`ContainerSize.corrector()` only after this reinterpretation of the raw value and raises
`FieldReadException("Negative container size ...")` for a negative total; the addition
itself is overflow-safe (`Math.addExact`, issue 17), so a counter + corrector sum that
does not fit in a `long` raises `FieldReadException("Container size overflow ...")`
instead of wrapping around into a small, negative or `Long.MAX_VALUE` size — the same
rule applies to the expected-size computation of the dumper. A counter getter that
returns `null` (a numeric declared type does not guarantee a value: the counter field
may never be read) fails with a `FieldReadException` naming the counter field, the
container field and the null value, and a non-numeric counter value fails with
`WrongContainerSizeFieldTypeException` carrying the container field name, the actual
counter type and the counter field name (issue 26 — previously a null counter died with
an unchecked `NullPointerException` and the exception constructor lost the container
name, so its message ended with "for container null"); the reflective setter invocation
of `readArray` and the getter invocation of `readMap` keep the original
`InvocationTargetException` as the cause of their `FieldReadException` (issue 26).
`getContainerReadSpec` first checks the declaration against the rules shared with the
dumper and the validator (`ContainerSizeHelper.checkDeclaration`, issue 16) and rejects an
invalid or contradictory one with a `FieldReadException` before any allocation or
container loop; for a valid declaration it returns a `ContainerReadSpec` — the read mode
(`ContainerReadMode.SIZED` / `UNTIL_EOF`) plus the numeric size — so the mode comes straight
from the annotation and the numeric size never selects the EOF semantics (issue 04):
`@ContainerSize(untilEof = true)` yields the `UNTIL_EOF` mode, while a fixed or counter size
of `Long.MAX_VALUE` stays a sized container — an end of stream before all elements are read
fails the load, and a sized array with that size is still rejected by the
`> Integer.MAX_VALUE` check. A container field without the annotation fails fast with
a `FieldReadException` naming the field and the annotation alternatives (issue 14 — the
validator rejects such structures up front with `MissingContainerSizeException`).
`getContainerSize(Field f)` is a `@Deprecated` bridge onto `getContainerReadSpec`, kept for
the loader subclass of annotate4j-classfile (`EntrySizeSupportLoader` overrides `readList`
and calls it): it returns the numeric size of a sized container and `Long.MAX_VALUE` for an
until-EOF one — the sentinel of the earlier API. Removing it in issue 04 broke that project
against the current source; new code uses `getContainerReadSpec`.
`readArray` rejects a sized container greater than `Integer.MAX_VALUE` with a
`FieldReadException` before any array is allocated (and, through the allocation guards
above, a length the JVM refuses or an array that can not fit the maximum heap), and handles the `UNTIL_EOF` mode by
collecting elements into a growable buffer that is converted to the array type afterwards, so
until-EOF reading works uniformly for arrays, lists and maps. Before the mode branch
`readArray` rejects a primitive component type other than `byte`/`short`/`int`/`long` with a
`FieldReadException` in both modes (issue 20 — `boolean`/`char`/`float`/`double` arrays have
no stream representation, the same support matrix as the dumper's `writeArray`; previously a
sized array of those types fell through to the generic object-array branch, where the
`(Object[]) Array.newInstance(...)` cast of a primitive array threw an unchecked
`ClassCastException`). A `String[]` array is read
element by element through `readContainerEntry` (each element null-terminated), exactly like
the elements of a `List<String>`; an array of a nested annotated class is read through the
same `readContainerEntry`, which falls through to `readClassInstance` for each element.
`readContainerEntry` itself rejects an array class in the entry position with a
`FieldReadException` ("nested arrays are not supported", issue 20) instead of routing it to
`readClassInstance`, which can not instantiate array classes — so a nested array such as the
`int[]` element of an `int[][]` field or of a `List<int[]>` fails with a managed checked
exception in both the sized and the until-EOF mode.

End-of-stream semantics (issue 14): `InputStreamLoader` wraps the input stream in a
`CountingInputStream` (src/main/java/annotate4j/core/bin/loader/CountingInputStream.java) that
counts every byte read or skipped; all loaders cloned from one root share the wrapper, so
`GenericLoader.streamPosition()` is exact for nested structures and container elements. The
container read loops record the position before each element; when an element read fails with
a stream end-of-file (`isEndOfStream` — the `streamEof` marker of `FieldReadException`, issue
03), an unchanged position means the end of
stream is exactly at the element boundary — the normal termination of an until-EOF container —
while an advanced position means the element is truncated and the load fails with
`FieldReadException("Truncated stream: ...")` naming the container field
(`isTruncatedElement` / `truncatedStreamException`, both protected so format loaders such as
`EntrySizeSupportLoader` in annotate4j-classfile can mirror the behaviour). Over a raw
`DataInput` without byte counting the partial-instance marker is the fallback truncation
evidence. A sized container never treats end of stream as normal termination.

Stream-EOF classification (issue 03): `FieldReadException` carries a `streamEof` marker
(getter/setter) that is set only at the actual `DataInput` read boundaries — the
`GenericLoader.readFailure(String, IOException)` wrapper used by the numeric read helpers,
`readNullTerminatedString` and the `IOException` catch of `InputStreamLoader.readField` marks
the failure when the caught exception is an `EOFException`, and `truncatedStreamException`
keeps the marker because its cause is a genuine stream end. `isEndOfStream` checks only this
marker and never scans the cause chain: an `EOFException` thrown by application code (a
constructor, a setter, an injection callback) therefore fails the load with the original cause
preserved instead of being swallowed as the normal end of an until-EOF container or
misreported as a truncated stream.

Zero-progress guard (issue 01): after every successfully read until-EOF element or map pair
the loops compare `GenericLoader.progressMarker()` with the value recorded before the element
and fail fast with `FieldReadException("Element ... consumed no bytes: ...")` — before the
element is added — when nothing was consumed: a zero-width element never requests the stream,
so the loop would otherwise add elements until the heap is exhausted. `progressMarker()` is
the `CountingInputStream` position when the stream is counted, and the `readByteCount`
counter over a raw `DataInput`: every read operation of the loader tree accumulates the bytes
it consumes into that shared `long[1]` field (`super.clone()` keeps the reference, so all
clones of one load tree update the same counter), and two unknown (-1) positions are never
mistaken for a zero-byte read.

Nesting-depth guard (issue 02): every nested-structure read — a nested field via
`readClassInstance(Field)` and every structure-typed container element via
`readContainerEntry` — passes through `GenericLoader.enterNestedStructure(Class)` /
`exitNestedStructure()` (the latter in a `finally`, so the depth stays exact on failures).
`enterNestedStructure` compares the shared `nestingDepth` counter (a `int[1]` field shared
by `super.clone()`, like `readByteCount`) with `maxNestingDepth` and fails fast with
`FieldReadException("Maximum nesting depth ... exceeded while reading nested structure ...")`
before the nested load starts: a structure that recurses without a base case (a mandatory
field of its own type reads no bytes before recursing) or an input that nests pathologically
deep ends with the declared checked exception instead of a `StackOverflowError`. The limit
is configured with `setMaxNestingDepth(int)` on the root loader before the load (values
below 1 are rejected with `IllegalArgumentException`); clones copy the value at clone time,
so a limit set before the load applies to the whole load tree. The default is
`DEFAULT_MAX_NESTING_DEPTH` (256) — far beyond what real formats nest, yet shallow enough
to fail while the JVM stack is intact. The `InputStreamLoader` class-switch recursion
(`loader.load(inheritor, instance)`) is wrapped in the same enter/exit pair, so a
pathological `ClassSwitcher` that keeps selecting new inheritors without consuming input is
bounded as well. The validator rejects the static part of the problem up front — a type
graph cycle made only of mandatory edges has no base case (see
[Structure Validation Design](./02-structure-validation.md)) — and the depth guard is the
runtime safety net for everything the static check can not see.

### Class switching
**File:** src/main/java/annotate4j/core/bin/utils/ClassSwitcherImpl.java
**Purpose:** after the fields of a class annotated/implemented as `HasSubclass` are read, pick
the concrete subclass and continue reading its own fields.
`switchClass(T object, Map<String, Object> injectedVariable)` returns the object unchanged when
the class does not directly implement `HasSubclass` or its deprecated predecessor
`HasInheritor` (`ReflectionHelper.isDirectImplementsOrExtends`); otherwise it asks
`hs.getSubclass()`, and
if `InheritorNotFoundException` is raised it consults the configured
`List<ExternalClassProvider>` (`setExternalClassProviders`). The inheritor is instantiated
through its no-argument constructor, which comes from `MemberCache.noArgConstructor(Class)`
— one value per class, at most one computation per racing thread; before the cache the
lookup ran for every instance of an inheritor —; the instantiation itself stays in
`ClassSwitcherImpl`, because the access check of `Constructor.newInstance` is made against
the caller —
`src/test/java/annotate4j/core/bin/utils/PackagePrivateConstructorSwitchTest.java` pins
that call to `ClassSwitcherImpl.switchClass`. The injection map arrives as a method
parameter and is used only within the call: `ClassSwitcherImpl` keeps no per-call state
(the map field was removed, issue 13), so one switcher instance can be shared by the whole
loader clone tree — and by concurrent loads — without races on the injected values.
`CastHelperImpl.cast(parent, inheritor)`
copies every field that carries `FieldOrder` in the parent's whole hierarchy
(`FieldsBuilder.buildFields(parent, null)` — the load that preceded the switch read the
fields from the topmost superclass down, and the continuation load reads only the fields
declared below the parent's class, so the upper superclass levels must be copied here,
issue 08) from parent to inheritor through getter/setter
pairs — the setter of the inheritor comes from `MemberCache.setter`, resolved once per
(inheritor class, field) pair — throwing `ClassesNotInSameHierarchyException` if
`parent.getClass().isInstance(inheritor)` is false. A field that can not be copied (no matching getter/setter pair, or an accessor that
fails) aborts the switch with `CastException` — a `FieldReadException` (issue 12) — instead of
being printed to stderr and silently skipped.

### Injection
`InputStreamLoader.injectVariable(Object injectable, Map<String, Object> injectedVariable)` walks
the map and calls the matching setter on the target: the setter is resolved by exact value type
first, then by scanning the one-argument setters of that name for an assignable parameter type
(primitive parameters are compared boxed), preferring the most specific match — so a
`setX(List)` accepts an `ArrayList` or a `LinkedList` value (issue 13). The setter, or the
answer that there is none, is resolved by `MemberCache.injectionSetter(receiver, name,
valueClass)` once per (receiver class, name, value class) and reused by every further
injection of any load (the "Reflection caches" component above) — unless the class of the
value may outlive the receiver: a class of a younger or an unrelated loader, a hidden
class (JEP 371) or an array of one gets no cache entry, which would keep it alive, and is
resolved on every injection instead, with the same answer.
`isNeedInjection` on `GenericLoader` makes every cloned loader re-inject the map into newly
created nested instances, so a value read once at the top is available deep in the tree.
`InputStreamLoader.load()` initializes the flag once per structure from the inherited context
(`injectedVariable != null && !injectedVariable.isEmpty()`) and keeps it set after the first
value is added — it is NOT reset per field, so the context survives fields without their own
`@Inject` and reaches descendants at any depth (issue 22 — previously the per-field reset lost
the flag on the first field of a child structure, and deeper descendants were created without
`injectVariable(...)` being called on them). The map
itself is scoped per loader subtree (issue 13): `GenericLoader.clone()` hands each clone a copy
(`new HashMap<>(injectedVariable)`), so values a nested structure adds while loading stay visible
to its own descendants but do not leak back to the parent loader or sideways into sibling
subtrees, and concurrent loads no longer race on one shared map.

`Inject` is declared `@Repeatable(InjectContainer.class)`, so a field can carry several
injection declarations. `InputStreamLoader.load()` resolves them per field by collecting a
`List<Inject>`: a lone `@Inject` is found with
`AnnotationHelper.getAnnotationOrNull(f, Inject.class)`, and a repeated set
is expanded from the container obtained with
`AnnotationHelper.getAnnotationOrNull(f, InjectContainer.class)` via
`injects.addAll(Arrays.asList(injectContainer.value()))`.
Every collected `Inject` is then resolved the same way: `load()` looks the value up in
`injectedVariable`, then falls back to the getter of `inject.fieldName()`, throws
`FieldReadException("Can not receive field ...")` when neither yields a value, and finally puts
the value into the map under that same `fieldName()` key (setting `isNeedInjection = true`)
before the field itself is read normally. Because the map is keyed by `fieldName()`, several
declarations on one field simply populate several keys.
On the receiving side `InputStreamLoader.injectVariable` treats injection as best-effort: a key
with no matching setter on the target class is skipped with a `WARNING` logged by
`InputStreamLoader` naming the field (issue 13 — previously the `NoSuchMethodException` was
swallowed silently, so a typo in `@Inject.fieldName` was undiscoverable), while
`IllegalAccessException` / `InvocationTargetException` still raise
`ResolveException`. The WARNING is logged once per field name and target class per loader tree
(plan task 5.2): the class, not the instance, decides whether the setter exists, so the
repetitions for further instances of the same class added no information — a `jrt:/java.base`
sweep logged about 1.7 million identical WARNING lines per load before the deduplication.
`GenericLoader.readClassInstance` calls `InputStreamLoader.injectVariable(obj,
injectedVariable, warnedInjections)` on every newly created nested instance while
`isNeedInjection` is set; `warnedInjections` is the warn-once set shared by every clone of the
load tree (like `countingStream`), so the first occurrence of a pair still logs. A direct call
of the public two-argument `injectVariable` uses a fresh set per call and therefore warns once
per pair per call. The `null`-value WARNING is not deduplicated. A
`ResolveException` raised there aborts the load — it is wrapped in
`FieldReadException("Can not inject variables into " + clazz.getName(), e)` (issue 12) instead of
being printed to stderr while the load continued with injection-dependent fields left at their
defaults.

### Error handling
- `FieldReadException` (src/main/java/annotate4j/core/bin/exceptions/FieldReadException.java)
  carries an optional `partialCreatedInstance` (getter/setter) and a `streamEof` marker
  (getter/setter, issue 03 — set only at actual `DataInput` read boundaries; the until-EOF
  loops classify end of stream by this marker, never by a cause-chain scan).
  `InputStreamLoader.load()` sets
  it when the stream ends while a top-level structure is partially read — at least one field
  read (`i > 0`), or an inheritor load after a `ClassSwitcher` switch (`parent != null`): the
  parent fields were read before the switch, so an end of stream on the very first inheritor
  field is still a truncated record (this covers the case the removed `new Object()` parent
  sentinel and its TODO comment were about, issue 14). Container reads use the marker (or the
  exact byte position) to tell a truncated element from the normal end of an until-EOF
  container; a truncated element fails the load instead of being silently added.
- `readNumber` returns `null` for field types it does not handle (numeric `long`/`int`/`short`/
  `byte` and their wrappers are read); callers treat `null` as "not a number" and fall through to
  container/nested-object reading. `NotSupportedTypeException`
  (src/main/java/annotate4j/core/bin/exceptions/NotSupportedTypeException.java) is never raised:
  the dead `catch` for it in `InputStreamLoader.readField` was removed as unreachable (issue 19),
  and the class remains only as part of the public exceptions package.
- `ResolveException`, `ResolvedClassNotFoundException`, `OrderNotSpecifiedException`,
  `AnnotationNotSpecifiedException`, `WrongContainerSizeFieldException`,
  `WrongContainerSizeFieldTypeException`, `UnspecifiedContainerSizeException` and `CastException`
  (a field-copy failure during a class switch, issue 12) complete the
  `annotate4j.core.bin.exceptions` package; `FieldWriteException`
  (src/main/java/annotate4j/core/bin/dump/exceptions/FieldWriteException.java) is the dump-side
  failure type.

## Design Decisions

- **Explicit ordering instead of declaration order** — `FieldOrder` exists because
  `Class.getDeclaredFields()` has no defined order (`FieldOrder` Javadoc references
  `Class#getFields()` / `Class#getDeclaredFields()`).
- **Self-cloning instead of recursive construction** — `GenericLoader` implements `Cloneable`
  and `GenericLoader.clone()` delegates to `super.clone()`, so the copy keeps the runtime class
  of the loader: a subclass with overridden read methods (e.g. `EntrySizeSupportLoader` in
  annotate4j-classfile) stays in charge of nested structures instead of being silently replaced
  by a plain `InputStreamLoader` (issue 11). The clone deliberately shares the `DataInput`, the
  `ClassSwitcher`, the `skipBytesForField` lookup cache and the `warnedInjections` set with
  its creator — one stream position, one switch context and one memoisation scope per load
  tree — while
  `injectedVariable` is copied (`new HashMap<>(injectedVariable)`, issue 13) so injections added
  by a child stay local to its subtree, and `parent` is
  reset to `null` (no parent — issue 14 replaced the `new Object()` marker with an explicit
  null, and `FieldsBuilder.buildFields` treats a null parent as "include the whole hierarchy")
  so the clone's field walk covers the whole hierarchy of the
  new instance (the caller re-sets it when a class switch must truncate the walk).
- **Annotation lookups of a load tree stay in the loader instance; members are cached by
  `Class`** — `skipBytesForField` lives exactly as long as one loader (one load tree) and is
  shared by the clones of the tree. The setter lookups that lived next to it in a per-instance
  map (issue 08) moved to `MemberCache` (loader performance plan, stage B), and so did the
  lookup of the setter that accepts an injected value, which no cache served at all, and
  the other member lookups that no cache served either: of the no-argument constructor
  of a nested structure and of the inheritor of a class switch, and — on the dump side —
  of the getter of a field for every value the dumper reads. A static cache was once
  rejected for three defects: an unsynchronised `HashMap` mutated from `load()`, every
  loaded `Field` — and through it the class and its classloader — pinned forever, and the
  cross-contamination of sibling subclasses, because the key was the `Field` while the cached
  setter was resolved against the instance's runtime class. The member cache meets all three,
  in two shapes. The ordered field arrays and the caches of the setter of a field, of the
  setter of an injected value and of the getter of a field are each a `ClassValue` with a
  `ConcurrentHashMap` per class, written only by `computeIfAbsent`, whose entries die with
  their class; there the runtime class of the instance is the class that owns the map and,
  for the setter and the getter, part of the key (issue 11), so a sibling subclass never
  gets the setter resolved for another one. The cache of the no-argument constructor has
  the other shape: a `ClassValue` whose `computeValue` does the lookup, one value per class
  — at most one computation per racing thread —, with no map and no key, because the
  answer depends on the class alone. The ordered field arrays are cached the first way
  (the decision "Ordered fields cached by `Class`, for the life of the class" below).
- **Ordered fields cached by `Class`, for the life of the class** —
  `buildFields(Object, Object)` runs once per nested object of a load, so its result is computed
  once per (instance class, parent class) pair and kept in `MemberCache`: a `ClassValue` with
  one `ConcurrentHashMap` per instance class, keyed by the parent class. This does not bring
  back the static cache removed for issue 09 — that one was keyed by class-name pairs and
  handed a class loaded by one classloader the `Field[]` of a same-named class
  loaded by another classloader, pinned every loaded class and its classloader forever, and
  threw a bare `NullPointerException` when the parent object was not an ancestor of the
  instance class. The cache is keyed by the `Class` objects themselves and an entry dies together
  with its class. No call pins a class or its classloader: the parent check runs once, at
  each public entry point — `buildFields` and `MemberCache.orderedFields` — before anything
  is touched, and the walk up the hierarchy does not repeat it, so no entry keyed by a
  foreign class can land in the cache; the walk stops below `Object`; and an entry is stored
  only in a class that extends or implements the parent class, so a legal parent class
  outside the superclass chain never puts an entry into the map of a class that does not
  implement it — not even into the map of a class that never dies. An
  entry is created only by `computeIfAbsent`, so a pair is computed once, however many
  threads meet it, when its computation succeeds; every call returns a fresh copy of the
  cached array; and a failed computation (a duplicate `@FieldOrder` index) records no entry
  for its pair, so it throws again on every call with the same message.
- **Optional delegation** — `StructureDescriptor.getLoader` / `getDumpBuilder` return `null` to
  select the standard implementation, keeping format-specific loaders out of the core.
- **Annotation-driven dispatch** — `readField` tries numeric read, then container (`List`, array,
  `String` or `Map`), then nested class; the field's Java type (and, for containers, its generic
  parameters) alone decides the representation, while `StringTerminator` / `ContainerSize` only
  parameterise the length of a `String` value or the number of container entries.
- **Containers are filled, not replaced** — `readList` and `readMap` reuse the collection
  returned by the field's getter and call the setter only when they had to allocate one, so a
  structure class may pre-populate a container (for example for injected data) and keep it.
  The contract of the pre-populated container (issue 28): it must be mutable when the load
  adds elements to it (an immutable one fails with a managed `FieldReadException`, never a
  raw `UnsupportedOperationException`), it needs no setter (the validator exempts
  `List`/`Map` fields from the setter requirement), and the append semantics means a
  `dump(load(...))` round-trip requires an empty pre-populated container — a container grown
  by the append no longer matches the declared `@ContainerSize` and is rejected by the
  dumper's issue-06 size check with a managed `FieldWriteException`.
- **Skipping is per-field metadata, not a field type** — `SkipBytes` advances the stream position
  before a field is read, so padding/reserved bytes need no dummy field; a dynamic count is allowed
  by naming a counter getter (`fieldName()`) instead of hard-coding `value()`.
- **Strings are byte-oriented, not charset-oriented** — a terminated `String` is decoded one
  byte per char (ISO-8859-1), and the fixed-length variant uses the same decoding; the
  terminator byte itself is consumed from the stream but not stored. The dumper applies the
  same contract in the other direction (strict ISO-8859-1 encoding, never
  the platform default charset and never `DataOutput.writeBytes`), so the byte layout of a
  string does not depend on the OS or locale; characters above U+00FF have no ISO-8859-1
  representation and are rejected by the dumper with a `FieldWriteException` (issue 13), as
  is any terminated string whose encoded bytes contain the active terminator byte — the
  round-trip guarantee is scoped to the strings the byte-oriented format can represent.
- **Explicit end-of-stream semantics instead of a magic size (issue 14)** — "read until the
  end of the stream" is declared with `@ContainerSize(untilEof = true)` and works uniformly
  for `List`, `Map` and arrays; a container field without `@ContainerSize` is a configuration
  error (validator rejection plus a fail-fast `FieldReadException`), not a silent
  `Long.MAX_VALUE` fallback. An end of stream exactly between two elements terminates an
  until-EOF container normally, while an end of stream in the middle of an element is a
  truncated stream and fails the load — a truncated file can no longer be silently accepted
  with a partial last element. The boundary decision uses exact byte positions from the shared
  `CountingInputStream`, so even a scalar element cut in half is detected; the
  partial-instance marker remains only as the fallback for loaders over a raw `DataInput` and
  as the carrier of a partially read top-level structure. An until-EOF element that consumes
  no bytes at all is rejected with a fail-fast `FieldReadException` before it is added
  (issue 01 — such a zero-width element never reaches the end of stream, so the container
  would otherwise grow until the heap is exhausted); progress over a raw `DataInput` is
  measured by the shared `readByteCount` counter of the loader tree. Because such a
  container consumes everything up to the end of the stream, it can only be the last thing
  a structure reads — the validator rejects any other placement (see
  [Structure Validation Design](./02-structure-validation.md)).
- **Bounded nesting instead of an unbounded Java recursion (issue 02)** — every
  nested-structure read is depth-counted against a configurable `maxNestingDepth`
  (default 256), and exceeding it raises the declared checked `FieldReadException` instead
  of a `StackOverflowError`. There is no presence marker for nullable/conditional nested
  links in the annotation model, so a direct nested-structure field is always read
  unconditionally — a recursion through such a field has no base case and is additionally
  rejected statically by the validator; recursion through a container stays legal because an
  empty container terminates it, and the depth limit bounds it dynamically.
- **Bounded allocation instead of an `OutOfMemoryError`** — a container count comes from the
  stream, and every sized array (plus the buffer of a fixed-size `String`) is allocated in
  full. An allocation that could never succeed — a length the JVM refuses or one that does
  not fit the maximum heap — is rejected with the declared checked `FieldReadException`
  before it is attempted, so a hostile or corrupted count can not end the load with an
  `Error`; the check needs no configuration and never rejects an allocation that could have
  succeeded. `setMaxContainerElements(long)` adds an optional hard cap on top for untrusted
  input; it is off by default, so every previously readable size stays readable.
- **Loader ↔ dumper symmetry (issue 10)** — `load(dump(x))` must reproduce `x` for every
  supported field type. The dumper therefore writes the terminator the loader expects
  (`StringTerminator.value()`, the default `0`, none for a `ContainerSize` string, always `0`
  for container string elements, which `readContainerEntry` reads null-terminated), supports
  `Map` (key/value written like list elements), `long[]` and arrays of nested annotated
  classes (each element written like a list element, mirroring `readContainerEntry` /
  `readClassInstance`), and mirrors `SkipBytes` by
  writing the configured number of zero bytes before the field. Null has no stream
  representation (the loader has no presence encoding), so since issue 12 every null — the
  root object, a field value of any supported kind, a container itself, a list/map/array
  element, a map key or value — is rejected by the dumper with a `FieldWriteException`
  naming the full field path, before any byte of the value is written (the contract is
  documented on `DumpBuilder` and `OutputStreamBuilder`; the previous silent skip of null
  elements and zero-byte writes of null fields desynchronized the load). Since issue 06 the dumper additionally
  verifies a sized `List`/`Map`/array field before writing it: the actual element count
  (counting null elements) must equal the size `getContainerReadSpec` resolves for the
  loader, otherwise the dump fails with a `FieldWriteException` before the field's first
  byte, so an oversized or undersized container can not desynchronize the load. Since
  issue 14 a sized `String` field goes through the same check with the same size
  algorithm: its encoded ISO-8859-1 byte length must equal the byte count the loader reads
  (`readString` reads exactly `getContainerReadSpec(f).size()` bytes), otherwise the dump
  fails with a `FieldWriteException` naming the field path and the expected/actual byte
  count — the value is never padded or truncated. Array shapes with no stream
  representation — `boolean`/`char`/`float`/`double` arrays and arrays as container
  elements (nested arrays, which `readClassInstance` can not instantiate) — are rejected
  by the dumper with a `FieldWriteException` instead of being silently written as zero
  bytes. `@LittleEndian` is part of the symmetry (issue 09): the dumper reverses the bytes
  of every numeric element (primitive and boxed arrays, lists, map keys/values, sized and
  until-EOF alike) and the loader reads them reversed — previously the loader always read
  arrays big-endian and the dumper wrote boxed-array/list/map elements big-endian for lack
  of the field context. `FieldPrefix`/`FieldPostfix` are part of the symmetry too
  (issue 30): the loader consumes and verifies the same ISO-8859-1 literals the dumper
  writes around every string value, nested object and container element, so
  prefixed/postfixed fields round-trip; a mismatching or truncated literal fails the load
  with a `FieldReadException`. On numeric scalar fields and primitive numeric arrays the
  annotations stay inert on both sides. The two list element hooks are symmetric as well:
  a loader subclass that stores multi-slot entries through `addListElement` is paired with
  a dumper subclass that skips their placeholders through `writeListElement`.
- **A counter is unsigned with the width of its type** — the loader stores a `u1`/`u2` of
  the stream in the signed Java type of the same width, so a counter of 128..255 is a
  negative `byte` and one of 32768..65535 a negative `short`. The unsigned
  reinterpretation keys on the type of the counter value (`Byte` → `& 0xFF`,
  `Short` → `& 0xFFFF`), not on the value range: a `short` counter thereby covers the
  whole range 0..65535, and a negative `int`/`long` counter — which can not be the
  sign-extended form of a `u1` or a `u2` — is an error, never a silently accepted small
  unsigned count. One shared rule (`ContainerSizeHelper.unsignedCounterValue`) serves the
  loader and the dumper for the counters of `@ContainerSize` and `@SkipBytes` alike, so
  the two sides can never disagree on what a counter declares.

## Source Files

- src/main/java/annotate4j/core/Loader.java - load contract
- src/main/java/annotate4j/core/DumpBuilder.java - dump contract
- src/main/java/annotate4j/core/Converter.java - representation conversion contract
- src/main/java/annotate4j/core/exceptions/ConversionException.java - conversion failure
  (extends the deprecated misspelled `ConvertationException`)
- src/main/java/annotate4j/core/exceptions/UnsupportedGenericClassesException.java - unsupported converter generics
- src/main/java/annotate4j/core/StructureDescriptor.java - user structure description
- src/main/java/annotate4j/core/HasSubclass.java - dynamic subclass contract
  (`HasInheritor.java` is its deprecated predecessor, kept with default bridges)
- src/main/java/annotate4j/core/bin/loader/GenericLoader.java - abstract loading primitives
- src/main/java/annotate4j/core/bin/loader/InputStreamLoader.java - `InputStream`-backed loader
- src/main/java/annotate4j/core/bin/loader/CountingInputStream.java - byte counter for the EOF boundary decision
- src/main/java/annotate4j/core/bin/utils/FieldsBuilder.java - ordered field construction
- src/main/java/annotate4j/core/bin/utils/MemberCache.java - reflection caches keyed by `Class`: ordered field arrays per (instance class, parent class) pair, field setters per (runtime class, field) pair, injection setters per (receiver class, field name, value class) key, no-argument constructors per class, field getters per (runtime class, field) pair
- src/main/java/annotate4j/core/bin/utils/ClassSwitcherImpl.java - inheritor resolution
- src/main/java/annotate4j/core/bin/utils/CastHelperImpl.java - parent-to-inheritor field copy
- src/main/java/annotate4j/core/bin/utils/ExternalClassProvider.java - pluggable inheritor lookup
- src/main/java/annotate4j/core/bin/utils/AnnotationHelper.java - annotation lookup on fields
- src/main/java/annotate4j/core/bin/utils/ReflectionHelper.java - JavaBean getter/setter naming
- src/main/java/annotate4j/core/bin/utils/GenericTypeResolver.java - shared generic container type argument resolution rules (issue 18)
- src/main/java/annotate4j/core/bin/utils/ContainerSizeHelper.java - `@ContainerSize` declaration rules shared by the loader, the dumper and the validator (issue 16), and the unsigned reading of counter values shared by the loader and the dumper
- src/main/java/annotate4j/core/bin/annotation/ContainerSize.java - container length metadata
- src/main/java/annotate4j/core/bin/annotation/Inject.java - value injection metadata (repeatable)
- src/main/java/annotate4j/core/bin/annotation/InjectContainer.java - container for repeated `Inject` annotations
- src/main/java/annotate4j/core/bin/annotation/StringTerminator.java - terminator byte for `String` fields
- src/main/java/annotate4j/core/bin/annotation/SkipBytes.java - bytes to skip before a field
- src/main/java/annotate4j/core/bin/annotation/FieldOrder.java - field ordering metadata
- src/main/java/annotate4j/core/bin/annotation/LittleEndian.java - byte order metadata
- src/main/java/annotate4j/core/bin/exceptions/FieldReadException.java - read failure with partial instance and stream-EOF marker

---
*Last updated: 2026-12-11*
*Areas: annotate4j-core, annotate4j.core.bin*
