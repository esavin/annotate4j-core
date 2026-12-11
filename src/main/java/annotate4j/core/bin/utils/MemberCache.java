package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.ResolveException;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * The reflection caches of the loader and of the dumper (loader performance plan): a
 * result that depends on classes alone — the ordered field array of a class pair, the
 * setter of a field, the setter that accepts an injected value, the no-argument
 * constructor of a class, the getter of a field — is resolved once and reused by every
 * further call, for the life of the classes; "once" is one cached value, and for the
 * no-argument constructor — the one cache without a map — it is one value per class,
 * with at most one computation per racing thread (see "Thread safety" below). One policy
 * serves every cache: the key is a {@link Class} object, the entries live in a
 * {@link ClassValue} and die together with the class, a value is created only by
 * {@link ConcurrentHashMap#computeIfAbsent} or, where there is no map, by the
 * {@link ClassValue} itself, a stored value is never modified, a failure records no
 * entry — and no lookup of this class pins a class or its classloader.
 *
 * <p><b>The ordered fields of a structure class.</b> The array of the {@link Field}s
 * that carry {@link FieldOrder}, ordered by index, of one instance class and its
 * superclasses below one parent class — the array
 * {@code FieldsBuilder.buildFields(Object, Object)} hands to the loader and the dumper.
 * It is computed once per (instance class, parent class) pair and reused by every
 * further call: a load asks for it once per nested object (about a thousand times per
 * class file of a non-trivial format), so without the cache the same class hierarchy is
 * walked and the same declared fields are examined over and over again.
 *
 * <p><b>The setter of a field.</b> The public method the loader invokes to store the
 * value of a field: named after the field ({@code setX}), with one parameter of the type
 * of the field, resolved against the runtime class of the instance. It is looked up once
 * per (runtime class, field) pair and reused by every further read — the next value in
 * the same load tree, a later load, another thread. Every read of the loader asks the
 * cache for it: {@code readField} for each field before the value is read, the readers of
 * a {@code String}, a nested structure, an array and a map the loader creates for the
 * value they store, and the field copy of a class switch for the setter of the inheritor.
 * Without the cache the lookup ran on every read of an array field, of a nested structure
 * field and of a map the loader created, and once per load tree for every other field.
 * Not every lookup of a setter goes through the cache: the setter of a list the loader
 * creates is looked up by {@code readList} itself — by the type {@code List}, not by the
 * type of the field — on every read that creates the list, and the validators look their
 * setters up on their own. The runtime class is part of the key (issue 11): sibling
 * subclasses may declare their own setter for a field inherited from a common parent.
 * The cache returns the {@link Method}; it never invokes it — the access check of
 * {@code Method.invoke} is made against the caller, so the invocation stays in the class
 * that makes it today. The {@link Method} is shared by every caller of the cache:
 * nobody modifies it — no {@code setAccessible}, no other change of its state.
 *
 * <p><b>The setter of an injected value.</b> The public method
 * {@code InputStreamLoader.injectVariable} invokes to hand an injected value to an
 * instance: named after the injected field, with one parameter the runtime class of the
 * value is assignable to — the exact type first, then the most specific assignable type
 * (issue 13). It is resolved once per (receiver class, field name, value class) key —
 * for a value class that may die before the receiver, see "For how long" below, on
 * every call instead.
 * Most structure classes have no setter for a given injected value: without the cache
 * every nested instance of every such class threw and caught a
 * {@code NoSuchMethodException} for its first lookup. "No suitable setter" is an answer
 * of the cache like any other; an ambiguous one — several incomparable overloads accept
 * the value — is not (issue 27, see "Failures are not cached" below).
 *
 * <p><b>The no-argument constructor of a class.</b> The constructor the loader invokes to
 * create a nested instance — for a nested structure field or a structure-typed container
 * element — and the one {@code ClassSwitcherImpl.switchClass} invokes to create the
 * inheritor of a class switch: the constructor the class itself declares that takes no
 * parameter, whatever its accessibility. It is looked up when a class is met for the
 * first time — with {@code Class.getDeclaredConstructor()} —; a class has one value,
 * computed at most once per racing thread, and the answer is reused by every further
 * nested instance, of the same load tree, of a later load, from any thread. Without the
 * cache the lookup ran for every nested instance of every load and for every instance
 * of an inheritor.
 * "The class has no no-argument constructor" is an answer of the cache like any other
 * and never a failure of the cache: the load and the switch still fail on every
 * instance, with the exception of the lookup the caller repeats on that path (see
 * {@link #noArgConstructor}).
 * The cache returns the {@link Constructor}; it never instantiates — the access check of
 * {@code Constructor.newInstance} is made against the caller, so the instantiation stays
 * in the class that makes it today. The {@link Constructor} is shared by every caller of
 * the cache: nobody modifies it — no {@code setAccessible}, no other change of its
 * state.
 *
 * <p><b>The getter of a field.</b> The public method the dumper invokes to read the
 * value of a field: named after the field ({@code getX}), without parameters, resolved
 * against the runtime class of the instance. It is looked up once per (runtime class,
 * field) pair and reused by every further dump. Every site of the dumper that reads a
 * value through the getter of a field asks the cache for it: the writers of a number, of
 * a {@code String}, of an array, of a list and of a map and of a nested structure, and
 * the size check of a sized container, which asks for the same pair again before the
 * writer does. Without the cache the fifteen sites ran the lookup — and built the name
 * {@code getX} — for every value. Not every lookup of a getter goes through the cache:
 * the getter of a counter field ({@code ContainerSize.fieldName()},
 * {@code SkipBytes.fieldName()}) is looked up by its name, with no {@code Field} in
 * hand, by the dumper and by the loader alike; and so are the getters of a map and of a
 * list the loader fills, of an injected value, of the field copy of a class switch and
 * those of the validators. The cache returns the {@link Method}; it never invokes it —
 * the access check of {@code Method.invoke} is made against the caller, so the
 * invocation stays in the class that makes it today. The {@link Method} is shared by
 * every caller of the cache: nobody modifies it — no {@code setAccessible}, no other
 * change of its state.
 *
 * <p><b>For how long, and what keeps no class alive.</b> For the life of the class. The
 * entries of the ordered fields live in a {@link ClassValue}: one map per instance
 * class, keyed by the parent class. An entry dies together with its class, and it lives
 * in the map of a class and refers only to classes that the class itself extends or
 * implements, {@link Object} included — its key and the classes that declare its fields —
 * so it keeps nothing alive that the class does not keep alive anyway.
 * Three rules of that cache make that true, one for each way a parent class could reach
 * a class that does not extend or implement it:
 * <ul>
 * <li><b>The parent class is checked before anything is touched.</b> A class that is no
 * ancestor at all is no legal parent: it is rejected with the exception
 * {@code FieldsBuilder.buildFields} has always thrown, and no map, no entry and no
 * computation exist for it. Kept as a key by a class that never dies — {@code Object}, or
 * a primitive — such a foreign class would keep its classloader alive forever.</li>
 * <li><b>The walk up the hierarchy ends at {@link Object}.</b> {@code Object} never dies
 * and extends or implements nothing but itself, so nothing but {@code Object} itself is
 * ever brought to it: an entry keyed by any other class would live there for the life
 * of the JVM. {@code Object} declares no field, so ending the walk there costs
 * nothing.</li>
 * <li><b>An entry is stored only in the map of a class that extends or implements the
 * parent class that keys it</b> — {@link Object} always qualifies as a key, it is
 * immortal. Such a class sees the parent class through its own classloader or an
 * ancestor of it, so the key never belongs to a younger classloader. Without the rule an
 * interface asked as the parent class would be stored — and kept alive, with its
 * classloader when younger — by every class of the chain above the one that implements
 * it.</li>
 * </ul>
 * The setter cache and the getter cache keep the same guarantee by two rules of their
 * own, one for each class an entry refers to:
 * <ul>
 * <li><b>A field belongs to the class it is asked for.</b> {@link #setter} and
 * {@link #getter} reject a {@link Field} whose declaring class is neither a superclass
 * nor an interface of the target class, before anything is touched. On every path of
 * the library the field comes from the ordered fields of the very instance, so the
 * check never fires there. It keeps a foreign field out of the map of a class that
 * never dies — {@code String}, {@code Object}, a primitive — where it would keep the
 * class that declares it, and that class's classloader, alive forever. A way to
 * make it fire — replacing {@code instance} in the middle of a load or a dump, in
 * practice by a subclass that re-enters {@code load} on one loader or {@code dump}
 * on one builder, so that a site asks for the field of another instance — is answered
 * at the sites, with the lookup by name they ran before the cache: nothing of such a
 * pair reaches the cache.</li>
 * <li><b>A method belongs to the same hierarchy as its field.</b> The setter is declared
 * by the target class or by one of its ancestors, like the field, and takes the type of
 * the field as its parameter, which the ordered fields of the same class hold as well;
 * the getter is declared by the target class or by one of its ancestors and takes no
 * parameter. Their remaining types — the return type and the declared exceptions — are
 * those of the declaration itself, resolved through the classloader of the declaring
 * class like every type a class names.</li>
 * </ul>
 * The injection setter cache keeps the same guarantee by two conditions of its own,
 * both decided before anything is stored:
 * <ul>
 * <li><b>The class of the value is not a hidden class.</b> A hidden class (JEP 371)
 * reports the loader of the class that defined it, but that loader does not keep a
 * weak one alive: it is collected as soon as nothing refers to it, while the receiver
 * class lives on. {@link #injectionSetter} therefore stores nothing for a hidden
 * class — weak or strong, {@link Class} does not tell them apart — nor for an array
 * of one: the array class is not hidden itself, reports the same loader and keeps its
 * element class alive.</li>
 * <li><b>The class of the value never outlives the receiver.</b> The entry of
 * {@link #injectionSetter} lives in the map of the receiver class and refers to the
 * class of the value. Every other class is stored only when it is loaded by the
 * bootstrap loader, by the loader of the receiver class or by an ancestor of that
 * loader. The class of a value from a younger or an unrelated loader, stored in the
 * map of a receiver class that lives longer, would be kept alive — with its
 * classloader.</li>
 * </ul>
 * A value class that fails either condition is answered without an entry, by a lookup
 * on every call, and the answer is the same either way: both are rules of lifetime,
 * not errors.
 * The constructor cache needs no rule of its own: the value of a class is the
 * constructor that very class declares, so it refers to nothing but the class — a
 * {@link ClassValue} refers to no class at all, it is the class that holds its values —
 * and it keeps nothing alive that the class does not keep alive anyway. A hidden class
 * (JEP 371) owns its value like any other class: the value dies with it and never kept
 * it.
 *
 * <p><b>Thread safety.</b> The caches may be used from any number of threads at once. An
 * entry is created only by {@link ConcurrentHashMap#computeIfAbsent}, so a key that gets
 * an entry is computed once however many threads ask for it at the same time, and a
 * cached value is never modified after it is stored. The constructor cache has no
 * map: {@link ClassValue} associates one value with a class and returns that value to
 * every caller. It does not promise a single computation under a race: the threads
 * that meet a class before its value is associated may each compute it — up to one
 * computation per racing thread —, and one result is associated and handed to all of
 * them. The computation is a pure lookup, so a duplicated one costs one lookup of that
 * class, once, and changes nothing. A computation that fails stores no entry (see
 * "Failures are not cached" below), so a failing key is computed again on every call
 * for it, by every thread that asks for it.
 *
 * <p><b>Recursion inside {@code computeIfAbsent}.</b> The entry of a class takes the
 * ordered fields of its superclasses from their own entries instead of walking them
 * again. Every class has a map of its own and a class hierarchy has no cycles, so the
 * computation never re-enters the map it is running in (which {@code computeIfAbsent}
 * would reject with "Recursive update"). The levels of a hierarchy are always taken from
 * the subclass to the superclass, so threads asking for entries of different levels can
 * not block each other for good. One part of a chain gets no entries of its own: the
 * superclasses that do not implement an interface asked as the parent class (the third
 * rule of "For how long" above). They are computed inside the entry of the class below,
 * touching no map, every time that entry is computed. The compute functions of the
 * member caches — the two setters, the getter, the constructor — ask for no field list
 * and call no other lookup of this class: the ordered fields are entered by nested
 * {@code computeIfAbsent} calls from a subclass to its superclass, and a lookup of a
 * subclass from inside a member cache — while another thread holds a bin of a
 * superclass — would lock in the reversed order.
 *
 * <p><b>Failures are not cached.</b> A computation that fails — two fields sharing a
 * {@link FieldOrder} index throw an {@link IllegalStateException} — records nothing for
 * its own pair: no entry is stored when the computation throws, so every later call for
 * the pair computes again and throws a newly built exception with the same message,
 * exactly as without the cache. The entries the walk stored before it reached the failing
 * class — those of its superclasses — stay; they are valid on their own. An ambiguous
 * injection fails the same way: the {@link ResolveException} (issue 27) is built by the
 * computation of its key, no entry is stored, and every call resolves the key again and
 * throws a newly built exception with the same message.
 *
 * <p><b>The caller may modify the returned array.</b> Every call of
 * {@link #orderedFields} returns a fresh copy of the cached array; the copy is the
 * caller's own, the cached one stays untouched.
 *
 * @author Eugene Savin
 */
public final class MemberCache {

    /**
     * The ordered fields of one instance class, by parent class: one map per instance
     * class ({@link ClassValue}), one entry per parent class. An entry is created only by
     * {@code computeIfAbsent}, never by a "read — compute — put" sequence.
     */
    private static final ClassValue<ConcurrentHashMap<Class<?>, Field[]>> ORDERED_FIELDS =
            new ClassValue<>() {
                @Override
                protected ConcurrentHashMap<Class<?>, Field[]> computeValue(Class<?> instanceClass) {
                    return new ConcurrentHashMap<>();
                }
            };

    /**
     * The setter of every field of one runtime class, by {@link Field}: one map per
     * runtime class ({@link ClassValue}), one entry per field. An entry is created only
     * by {@code computeIfAbsent}. An {@link Optional} is the value because "this class
     * has no setter for the field" is an answer in its own right, cached like any other.
     */
    private static final ClassValue<ConcurrentHashMap<Field, Optional<Method>>> SETTERS =
            new ClassValue<>() {
                @Override
                protected ConcurrentHashMap<Field, Optional<Method>> computeValue(Class<?> target) {
                    return new ConcurrentHashMap<>();
                }
            };

    /**
     * Key of the injection setter cache: the name of the injected variable and the
     * runtime class of its value decide which setter accepts it.
     */
    private record InjectionKey(String fieldName, Class<?> valueClass) {
    }

    /**
     * The injection setter of one receiver class, by (field name, value class): one map
     * per receiver class ({@link ClassValue}), one entry per key. An entry is created
     * only by {@code computeIfAbsent}. An {@link Optional} is the value because "this
     * class has no suitable setter" is an answer in its own right, cached like any other.
     */
    private static final ClassValue<ConcurrentHashMap<InjectionKey, Optional<Method>>> INJECTION_SETTERS =
            new ClassValue<>() {
                @Override
                protected ConcurrentHashMap<InjectionKey, Optional<Method>> computeValue(Class<?> receiver) {
                    return new ConcurrentHashMap<>();
                }
            };

    /**
     * The no-argument constructor of one class: one value per class ({@link ClassValue}),
     * computed when the class is met for the first time. An {@link Optional} is the
     * value because "this class has no no-argument constructor" is an answer in its own
     * right, cached like any other. There is no map inside this one: the lookup runs in
     * the computation of the value, which records nothing when it throws — and never
     * throws, see {@link #computeConstructor}. The computation is a pure lookup, so it
     * does no harm that several threads which meet a class at the same time may each run
     * it: {@link ClassValue} associates one of the results and returns it to all of them
     * (see "Thread safety" in the class comment).
     */
    private static final ClassValue<Optional<Constructor<?>>> NO_ARG_CONSTRUCTORS =
            new ClassValue<>() {
                @Override
                protected Optional<Constructor<?>> computeValue(Class<?> clazz) {
                    return computeConstructor(clazz);
                }
            };

    /**
     * The getter of every field of one runtime class, by {@link Field}: one map per
     * runtime class ({@link ClassValue}), one entry per field. An entry is created only
     * by {@code computeIfAbsent}. An {@link Optional} is the value because "this class
     * has no getter for the field" is an answer in its own right, cached like any other.
     */
    private static final ClassValue<ConcurrentHashMap<Field, Optional<Method>>> GETTERS =
            new ClassValue<>() {
                @Override
                protected ConcurrentHashMap<Field, Optional<Method>> computeValue(Class<?> target) {
                    return new ConcurrentHashMap<>();
                }
            };

    /**
     * Ordered field arrays computed and stored: one increment per computation that stores
     * an entry, so also the number of distinct class pairs the cache holds. A computation
     * that throws is not counted, nor is the part of a chain that gets no entry (the
     * superclasses that do not implement an interface asked as the parent class).
     */
    static final LongAdder fieldsComputed = new LongAdder();
    /** Declared fields examined while computing the ordered field arrays: one increment per declared field. */
    static final LongAdder declaredFieldsExamined = new LongAdder();
    /** Of the examined declared fields, the ones that carry no {@link FieldOrder}. */
    static final LongAdder unorderedFieldsExamined = new LongAdder();
    /**
     * Field setters computed: one increment per computation of {@link #setter}, for a
     * setter and for a missing setter alike — a class without the setter is an answer
     * that is cached like any other. A computation that throws is not counted.
     */
    static final LongAdder settersComputed = new LongAdder();
    /**
     * Injection setter keys resolved: one increment per completed resolution of
     * {@link #injectionSetter} — a setter, a missing setter, an answer stored in the
     * cache and one answered without an entry alike. A resolution that throws — an
     * ambiguous injection — is not counted.
     */
    static final LongAdder injectionSettersComputed = new LongAdder();
    /**
     * Requests for the setter of a field: one increment per call of {@link #setter}
     * that passes its argument checks, whatever the answer is — a call that computes
     * the setter, one that returns it from the cache and one that answers
     * {@code null} for a missing setter count alike. A call rejected before the cache
     * — a {@code null} argument, a field that does not belong to the target class —
     * does not.
     *
     * <p>Why a second counter beside {@link #settersComputed}: that one counts the
     * computations, and a pair is computed once, by whoever asks for it first — so it
     * can not tell a caller that asks the cache for every value from one that resolves
     * the setter by itself and never asks; both leave the same number behind. This
     * counter counts the asks: every site of the loader that resolves the setter of a
     * field asks the cache for every value — not the setter of a list the loader
     * creates, which {@code readList} looks up by itself, as the class comment says —,
     * so a warm load computes nothing and asks all the same, and the tests pin that
     * with lower bounds on this counter. The increment is one uncontended
     * {@link LongAdder} increment on the hot path: nothing is locked, nothing is
     * allocated.
     */
    static final LongAdder setterRequests = new LongAdder();
    /**
     * Requests for the setter of an injected value: one increment per call of
     * {@link #injectionSetter} that passes its argument checks, whatever the answer
     * is — a call that resolves the key, one that returns the setter from the cache
     * and one that answers without an entry, for a value class that may outlive the
     * receiver, count alike, and so does one that throws the {@link ResolveException}
     * of an ambiguous injection. A call rejected before the cache — a {@code null}
     * receiver, a {@code null} value class — does not.
     *
     * <p>It exists for the same reason as {@link #setterRequests}, beside
     * {@link #injectionSettersComputed}: the counter of the resolutions can not tell
     * an injection that asks the cache for every key from one that resolves the setter
     * by itself, and the counter of the requests can.
     */
    static final LongAdder injectionSetterRequests = new LongAdder();
    /**
     * No-argument constructors resolved: one increment per lookup of
     * {@link #noArgConstructor} that computes the value of a class — a constructor and
     * a missing constructor alike, since "this class has no no-argument constructor"
     * is an answer that is cached like any other. A class is resolved when it is met
     * for the first time; threads that meet a cold class at the same time may resolve
     * it each, once (see "Thread safety" in the class comment).
     */
    static final LongAdder constructorsComputed = new LongAdder();
    /**
     * Requests for the no-argument constructor of a class: one increment per call of
     * {@link #noArgConstructor} that passes its argument check, whatever the answer is
     * — a call that resolves the constructor, one that returns it from the cache and one
     * that answers {@code null} for a missing constructor count alike. A call rejected
     * before the cache — a {@code null} argument — does not.
     *
     * <p>Why a second counter beside {@link #constructorsComputed}: that one counts the
     * lookups, and a class has one value — computed at most once per racing thread —,
     * so it can not tell a site that instantiates a nested structure by itself and
     * never asks the cache from one that asks; both leave the same number behind. This
     * counter counts the asks: both sites that instantiate ask the cache on every use
     * — the loader for every nested instance, the class switcher for every instance of
     * an inheritor —, so a warm load resolves nothing and asks all the same, and the
     * tests pin that with lower bounds on this counter. The increment is one
     * uncontended {@link LongAdder} increment on the hot path: nothing is locked,
     * nothing is allocated.
     */
    static final LongAdder constructorRequests = new LongAdder();
    /**
     * Getters resolved: one increment per computation of {@link #getter}, for a getter
     * and for a missing getter alike — a class without the getter is an answer that is
     * cached like any other. A computation that throws is not counted.
     */
    static final LongAdder gettersComputed = new LongAdder();
    /**
     * Requests for the getter of a field: one increment per call of {@link #getter}
     * that passes its argument checks, whatever the answer is — a call that computes
     * the getter, one that returns it from the cache and one that answers
     * {@code null} for a missing getter count alike. A call rejected before the cache
     * — a {@code null} argument, a field that does not belong to the target class —
     * does not.
     *
     * <p>It exists for the same reason as {@link #setterRequests}, beside
     * {@link #gettersComputed}: the counter of the computations can not tell a site of
     * the dumper that resolves a getter by itself from one that asks, and the counter
     * of the requests can. Every one of the fifteen sites asks the cache for every
     * value it reads, so a warm dump computes nothing and asks all the same, and the
     * tests pin that with lower bounds on this counter. The increment is one
     * uncontended {@link LongAdder} increment on the hot path: nothing is locked,
     * nothing is allocated.
     */
    static final LongAdder getterRequests = new LongAdder();

    private MemberCache() {
    }

    /**
     * Returns the setter of {@code field} on {@code target}: the public method named after
     * the field — {@code "set"} and the field's name with its first letter in upper case,
     * {@code ReflectionHelper.getSetterName(field.getName())} — with one parameter of the
     * type of the field; {@code null} when {@code target} has no such method.
     *
     * <p>The setter is resolved against {@code target}, the runtime class of the instance,
     * not against the class that declares the field: sibling subclasses may each declare
     * their own setter for a field inherited from a common parent, and the setter of one
     * is not invocable on an instance of the other (issue 11). It is looked up with
     * {@link Class#getMethod} once per (target class, field) pair —
     * {@code FieldsBuilder.buildFields(Object, Object)} answers the same {@code Field}
     * objects for the same class pair — and every further call for the pair returns the
     * same {@link Method}. The cache returns the method, it does not invoke it. Every
     * call that reaches the cache counts in {@link #setterRequests}, the calls that compute and the calls that
     * reuse alike.
     *
     * <p><b>The returned {@link Method} is shared.</b> Every caller of the cache gets
     * the same object for a pair, so a caller must not modify it: no
     * {@code setAccessible}, no other change of its state — a change would reach every
     * other caller of the cache.
     *
     * <p>A missing setter is a cached answer: {@code null} is returned from the second
     * call on without a lookup. A caller for which the missing setter is a failure and
     * not a plain result repeats the reflective lookup itself on that path, so that the
     * exception of the JDK — and not one built from the cached answer — reports it.
     *
     * <p><b>The field must belong to the target.</b> {@code field.getDeclaringClass()}
     * must be {@code target} itself or a superclass or an interface of it; any other field
     * is rejected before anything is touched, with an {@link IllegalArgumentException}.
     * Such a call is not a path of the library. Nothing is stored then: not even the map
     * of the target class is created, no lookup runs, no counter moves. The sites of the
     * loader turn the rejection into the lookup by name they ran before the cache.
     *
     * @param target the runtime class of the instance the setter is invoked on
     * @param field  a field declared by {@code target} or by one of its ancestors
     * @return the public setter of the field on {@code target}, or {@code null} when there
     *         is none
     * @throws NullPointerException if {@code target} or {@code field} is {@code null}
     * @throws IllegalArgumentException if the declaring class of {@code field} is neither
     *         {@code target} nor a superclass or an interface of it; nothing is touched
     *         then
     */
    public static Method setter(Class<?> target, Field field) {
        checkFieldOwner(target, field);
        // the call reached the cache: from here on it is a request, whatever its answer
        setterRequests.increment();
        return SETTERS.get(target)
                .computeIfAbsent(field, key -> computeSetter(target, key))
                .orElse(null);
    }

    /**
     * Checks the arguments of {@link #setter} and {@link #getter}, before anything is
     * touched: neither is {@code null}, and the field belongs to the target — its
     * declaring class is the target itself or a superclass or an interface of it. That
     * is the first rule of the setter cache ("For how long" in the class comment): the
     * entry of a field lives in the map of the target class, and stored in the map of a
     * class that never dies — {@code String}, {@code Object}, a primitive — a foreign
     * field would keep the class that declares it, and that class's class loader, alive
     * forever. One method, so the exception and its message exist once.
     *
     * @throws NullPointerException if {@code target} or {@code field} is {@code null}
     * @throws IllegalArgumentException if the declaring class of {@code field} is neither
     *         {@code target} nor a superclass or an interface of it; nothing is touched
     *         then
     */
    private static void checkFieldOwner(Class<?> target, Field field) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(field, "field must not be null");
        Class<?> declaringClass = field.getDeclaringClass();
        if (!declaringClass.isAssignableFrom(target)) {
            throw new IllegalArgumentException("declaring class " + declaringClass.getName()
                    + " of field '" + field.getName() + "' is not an ancestor of " + target.getName());
        }
    }

    /**
     * Computes the entry of one (runtime class, field) pair — the lookup the loader ran
     * before the cache, unchanged — and counts it: one increment of
     * {@link #settersComputed}, for a setter and for a missing setter alike. Runs at most
     * once per pair.
     */
    private static Optional<Method> computeSetter(Class<?> target, Field field) {
        Optional<Method> setter;
        try {
            setter = Optional.of(target.getMethod(ReflectionHelper.getSetterName(field.getName()), field.getType()));
        } catch (NoSuchMethodException e) {
            setter = Optional.empty();
        }
        settersComputed.increment();
        return setter;
    }

    /**
     * Returns the setter of {@code receiver} named after {@code fieldName} — {@code "set"}
     * and the name with its first letter in upper case,
     * {@code ReflectionHelper.getSetterName(fieldName)} — that accepts a value of
     * {@code valueClass}: the setter with exactly that parameter type first, then the most
     * specific one-argument setter of that name whose parameter type the value is
     * assignable to (a primitive parameter is compared by its boxed type), so a
     * {@code setX(List)} accepts an {@code ArrayList} or a {@code LinkedList} value;
     * {@code null} when no setter matches. The lookup
     * {@code InputStreamLoader.injectVariable} ran on every injected instance before the
     * cache; it is unchanged and lives here now.
     *
     * <p>The result is resolved once per (receiver class, field name, value class) key
     * and reused by every further call, and "there is no suitable setter" is a cached
     * answer like any other — unless the class of the value may die before the receiver
     * (see below): such a key is resolved on every call. The cache returns the method,
     * it does not invoke it. Every call that reaches the cache counts in
     * {@link #injectionSetterRequests}, whatever it answers.
     *
     * <p><b>The returned {@link Method} is shared.</b> Every caller of the cache gets
     * the same object for a key, so a caller must not modify it: no
     * {@code setAccessible}, no other change of its state.
     *
     * <p><b>An ambiguity is not cached.</b> When several assignable candidates remain and
     * none of them is the most specific — their parameter types are incomparable, e.g.
     * {@code Serializable} and {@code Comparable} both accept a {@code String} — the
     * choice between them would depend on the {@code Class.getMethods()} order, which is
     * not a contract: the same input could reach a different overload on another JDK.
     * Such an ambiguity is rejected with a {@link ResolveException} naming the field and
     * listing the candidate signatures (sorted, so the message itself is deterministic)
     * instead of invoking an arbitrary overload (issue 27). The exception is built by the
     * computation of the key, so nothing is stored and every call resolves the key again
     * and throws a newly built exception with the same message.
     *
     * <p><b>The class of the value must not outlive the receiver, and must not be a
     * hidden class.</b> The entry of a key lives in the map of the receiver class and refers
     * to the class of the value, so two conditions decide whether a key gets an entry:
     * <ul>
     * <li>a hidden class (JEP 371) never gets one, nor does an array of one — a class
     * that is not hidden itself and keeps its element class alive: a hidden class
     * reports the loader of the class that defined it, but a weak one is kept alive
     * by nothing but the references to it;</li>
     * <li>every other class gets one only when {@code valueClass} is loaded by the
     * bootstrap loader, by the loader of {@code receiver} or by an ancestor of that
     * loader.</li>
     * </ul>
     * Any other value class — one of a younger loader, or of an unrelated one, a
     * hidden class or an array of one — is answered without an entry, by a lookup on
     * every call: stored in the map of a receiver class that outlives it, such a class
     * would be kept alive, with its classloader. That is a rule of lifetime, not an
     * error: the answer is the same either way.
     *
     * @param receiver   the class of the instance the value is injected into
     * @param fieldName  the name of the injected variable, as {@code @Inject.fieldName}
     *                   names it; it is used as given, a {@code null} included
     * @param valueClass the runtime class of the value to inject
     * @return the setter of {@code receiver} that accepts the value, or {@code null} when
     *         there is none
     * @throws NullPointerException if {@code receiver} or {@code valueClass} is {@code null}
     * @throws ResolveException if several incomparable setters of {@code receiver} accept
     *         the value; nothing is stored then
     */
    public static Method injectionSetter(Class<?> receiver, String fieldName, Class<?> valueClass)
            throws ResolveException {
        Objects.requireNonNull(receiver, "receiver must not be null");
        Objects.requireNonNull(valueClass, "valueClass must not be null");
        // the call reached the cache: from here on it is a request, whatever its answer
        injectionSetterRequests.increment();
        InjectionKey key = new InjectionKey(fieldName, valueClass);
        if (!valueClassIsStorable(receiver, valueClass)) {
            // the rule of lifetime: answered by a lookup, without an entry
            return countedResolution(receiver, key).orElse(null);
        }
        try {
            return INJECTION_SETTERS.get(receiver)
                    .computeIfAbsent(key, asked -> computeInjectionSetter(receiver, asked))
                    .orElse(null);
        } catch (AmbiguousInjection ambiguous) {
            // nothing was stored: the next call resolves the key again and throws anew
            throw ambiguous.resolveException;
        }
    }

    /**
     * Whether an entry that refers to {@code valueClass} may live in the map of
     * {@code receiver}: the class of the value must never die before the receiver. That
     * is never certain for a hidden class (JEP 371), or for an array of one: a weak
     * hidden class reports the loader of the class that defined it, but that loader
     * does not keep it alive, so its loader can not tell whether it outlives the
     * receiver — nothing is stored for it. The check is kept cheap because it runs
     * once per injected value per nested instance: an array class is unwrapped to its
     * element class only when the value class is an array.
     * <p>For every other class the answer comes from its loader: the class never dies
     * before the receiver when the bootstrap loader defined it — it never dies — or
     * when its loader is the loader of the receiver class or an ancestor of that
     * loader.
     */
    private static boolean valueClassIsStorable(Class<?> receiver, Class<?> valueClass) {
        // an array class is never hidden itself; what it keeps alive is its element
        // class, so that is the class to ask
        Class<?> elementClass = valueClass;
        while (elementClass.isArray()) {
            elementClass = elementClass.getComponentType();
        }
        if (elementClass.isHidden()) {
            return false;
        }
        ClassLoader valueLoader = valueClass.getClassLoader();
        if (valueLoader == null) {
            return true;
        }
        for (ClassLoader loader = receiver.getClassLoader(); loader != null; loader = loader.getParent()) {
            if (loader == valueLoader) {
                return true;
            }
        }
        return false;
    }

    /**
     * The computation of one key, run at most once per key that gets an entry. The
     * {@link ResolveException} of an ambiguous injection is built inside this function; a
     * mapping function of {@code computeIfAbsent} can throw no checked exception, so the
     * function throws it in its carrier and {@link #injectionSetter} throws it to the
     * caller — nothing is stored then, and the key is resolved again on every call.
     */
    private static Optional<Method> computeInjectionSetter(Class<?> receiver, InjectionKey key) {
        try {
            return countedResolution(receiver, key);
        } catch (ResolveException e) {
            throw new AmbiguousInjection(e);
        }
    }

    /**
     * Resolves one key and counts the completed resolution: one increment of
     * {@link #injectionSettersComputed}, for a setter and for "no suitable setter" alike,
     * whether the answer becomes an entry or not. A resolution that throws is not counted.
     */
    private static Optional<Method> countedResolution(Class<?> receiver, InjectionKey key)
            throws ResolveException {
        Optional<Method> setter = resolveInjectionSetter(receiver, key);
        injectionSettersComputed.increment();
        return setter;
    }

    /**
     * Finds the setter of {@code receiver} named after the field of {@code key} that can
     * accept a value of the value class of {@code key}: the exact type first, then the
     * most specific one-argument setter whose parameter type the value is assignable to
     * (primitive parameters are compared by their boxed types). An empty {@link Optional}
     * when no setter matches.
     *
     * @throws ResolveException when several assignable candidates remain and none of them
     *         is the most specific (issue 27); see {@link #injectionSetter}
     */
    private static Optional<Method> resolveInjectionSetter(Class<?> receiver, InjectionKey key)
            throws ResolveException {
        String fieldName = key.fieldName();
        Class<?> valueClass = key.valueClass();
        String setterName = ReflectionHelper.getSetterName(fieldName);
        try {
            return Optional.of(receiver.getMethod(setterName, valueClass));
        } catch (NoSuchMethodException e) {
            // no exact match: scan the setters by name below
        }
        List<Method> candidates = new ArrayList<>();
        for (Method method : receiver.getMethods()) {
            if (!method.getName().equals(setterName) || method.getParameterCount() != 1) {
                continue;
            }
            if (wrap(method.getParameterTypes()[0]).isAssignableFrom(wrap(valueClass))) {
                candidates.add(method);
            }
        }
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        // the most specific candidates: a candidate is dropped when another candidate's
        // parameter type is a strict subtype of its own; two candidates with equal (boxed)
        // parameter types count once (see the branch below for when the JDK reports two)
        List<Method> mostSpecific = new ArrayList<>();
        for (Method candidate : candidates) {
            Class<?> candidateType = wrap(candidate.getParameterTypes()[0]);
            boolean lessSpecific = false;
            boolean duplicate = false;
            for (Method other : candidates) {
                if (other == candidate) {
                    continue;
                }
                Class<?> otherType = wrap(other.getParameterTypes()[0]);
                if (candidateType.isAssignableFrom(otherType)) {
                    if (!candidateType.equals(otherType)) {
                        lessSpecific = true;
                        break;
                    }
                    // the same (boxed) parameter type reported twice: keep the first only.
                    // Class.getMethods() reports two such methods when a setter is overridden
                    // with a covariant return type — the override and the bridge the compiler
                    // generates for it, e.g. a fluent setX of a subclass that returns the
                    // subclass. The bridge of a generic setter does not get here: it takes the
                    // erased type, a strict supertype of the override's parameter, and is dropped
                    // above as less specific. Nor do two overloads of a primitive and its box,
                    // equal once wrapped: a value of the box is answered by the exact lookup
                    // above.
                    if (candidates.indexOf(other) < candidates.indexOf(candidate)) {
                        duplicate = true;
                        break;
                    }
                }
            }
            if (!lessSpecific && !duplicate) {
                mostSpecific.add(candidate);
            }
        }
        if (mostSpecific.size() == 1) {
            return Optional.of(mostSpecific.get(0));
        }
        List<String> signatures = new ArrayList<>();
        for (Method method : mostSpecific) {
            signatures.add(method.toString());
        }
        Collections.sort(signatures);
        throw new ResolveException("Ambiguous injection of field '" + fieldName + "' into class "
                + receiver.getName() + ": value of type " + valueClass.getName() + " is assignable to "
                + "several setters and none of them is the most specific: " + signatures);
    }

    /**
     * The boxed type of a primitive parameter type, for the comparison with the class of
     * a value: an injected value is always an object, so a {@code setCount(int)} setter
     * accepts an {@code Integer} value. Every other type is returned as it is.
     */
    private static Class<?> wrap(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        if (type == int.class) {
            return Integer.class;
        }
        if (type == long.class) {
            return Long.class;
        }
        if (type == short.class) {
            return Short.class;
        }
        if (type == byte.class) {
            return Byte.class;
        }
        if (type == char.class) {
            return Character.class;
        }
        if (type == boolean.class) {
            return Boolean.class;
        }
        if (type == float.class) {
            return Float.class;
        }
        if (type == double.class) {
            return Double.class;
        }
        return Void.class;
    }

    /**
     * Carries the {@link ResolveException} of an ambiguous injection out of the mapping
     * function of {@code computeIfAbsent}, which can throw no checked exception. The
     * exception it carries is the one built for the call; it is thrown to the caller as
     * it is, and nothing is stored.
     */
    private static final class AmbiguousInjection extends RuntimeException {
        private static final long serialVersionUID = 1L;
        /** The exception built by the computation of the key. */
        private final ResolveException resolveException;

        AmbiguousInjection(ResolveException resolveException) {
            // no stack trace of its own: the carried exception has the one that matters
            super(resolveException.getMessage(), null, false, false);
            this.resolveException = resolveException;
        }
    }

    /**
     * Returns the no-argument constructor of {@code clazz}: the constructor the class
     * itself declares that takes no parameter, whatever its accessibility — public,
     * protected, package-private or private — which is exactly what
     * {@code clazz.getDeclaredConstructor()} answers; {@code null} when the class declares
     * none. The lookup that {@code GenericLoader.readNestedClassInstance} ran for every
     * nested instance and {@code ClassSwitcherImpl.switchClass} for every instance of
     * an inheritor before the cache is unchanged and lives here now.
     *
     * <p>The constructor is looked up when the class is met for the first time: one value
     * per class, at most one computation per racing thread (see "Thread safety" in the
     * class comment), and the answer is reused by every further nested instance — the
     * next instance in the same load tree, a later load, another thread. The cache
     * returns the constructor, it does not instantiate: the access check of
     * {@code Constructor.newInstance} is made against the caller, so the instantiation
     * stays in the class that makes it today. Every call that reaches the cache counts in
     * {@link #constructorRequests}, the calls that resolve and the calls that reuse
     * alike.
     *
     * <p><b>The returned {@link Constructor} is shared.</b> Every caller of the cache
     * gets the same object for a class, so a caller must not modify it: no
     * {@code setAccessible}, no other change of its state — a change would reach every
     * other caller of the cache.
     *
     * <p>A missing constructor is a cached answer: {@code null} is returned from the
     * second call on without a lookup. A caller for which the missing constructor is a
     * failure repeats the reflective lookup itself on that path, so that the exception
     * of the JDK — and not one built from the cached answer — reports it.
     *
     * <p><b>Nothing fails here.</b> A class without a no-argument constructor is a value
     * of the cache, not a failure: the computation catches the
     * {@code NoSuchMethodException} of the lookup and answers an empty {@link Optional},
     * so the {@link ClassValue} never sees a computation that throws.
     *
     * @param clazz the class whose no-argument constructor is returned
     * @return the no-argument constructor of {@code clazz}, or {@code null} when the
     *         class declares none
     * @throws NullPointerException if {@code clazz} is {@code null}; nothing is touched
     *         then
     */
    public static Constructor<?> noArgConstructor(Class<?> clazz) {
        Objects.requireNonNull(clazz, "clazz must not be null");
        // the call reached the cache: from here on it is a request, whatever its answer
        constructorRequests.increment();
        return NO_ARG_CONSTRUCTORS.get(clazz).orElse(null);
    }

    /**
     * Computes the value of one class — the lookup the call sites ran before the
     * cache, unchanged — and counts it: one increment of
     * {@link #constructorsComputed}, for a constructor and for a missing constructor
     * alike. Runs when the class is met for the first time; threads that meet a cold
     * class at the same time may each run it once.
     */
    private static Optional<Constructor<?>> computeConstructor(Class<?> clazz) {
        Optional<Constructor<?>> constructor;
        try {
            constructor = Optional.of(clazz.getDeclaredConstructor());
        } catch (NoSuchMethodException e) {
            constructor = Optional.empty();
        }
        constructorsComputed.increment();
        return constructor;
    }

    /**
     * Returns the getter of {@code field} on {@code target}: the public method named after
     * the field — {@code "get"} and the field's name with its first letter in upper case,
     * {@code ReflectionHelper.getGetterName(field.getName())} — without parameters;
     * {@code null} when {@code target} has no such method. The lookup the fifteen call
     * sites of {@code OutputStreamBuilder} ran for every value before the cache is
     * unchanged and lives here now.
     *
     * <p>The getter is resolved against {@code target}, the runtime class of the
     * instance, not against the class that declares the field, and looked up with
     * {@link Class#getMethod} once per (target class, field) pair; every further call
     * for the pair returns the same {@link Method}. The cache returns the method, it
     * does not invoke it. Every call that reaches the cache counts in {@link #getterRequests}, the calls that
     * compute and the calls that reuse alike.
     *
     * <p><b>The returned {@link Method} is shared.</b> Every caller of the cache gets
     * the same object for a pair, so a caller must not modify it: no
     * {@code setAccessible}, no other change of its state — a change would reach every
     * other caller of the cache.
     *
     * <p>A missing getter is a cached answer: {@code null} is returned from the second
     * call on without a lookup. A caller for which the missing getter is a failure
     * repeats the reflective lookup itself on that path, so that the exception of the
     * JDK — and not one built from the cached answer — reports it.
     *
     * <p><b>The field must belong to the target.</b> {@code field.getDeclaringClass()}
     * must be {@code target} itself or a superclass or an interface of it; any other field
     * is rejected before anything is touched, with an {@link IllegalArgumentException}.
     * Such a call is not a path of the library. Nothing is stored then: not even the map
     * of the target class is created, no lookup runs, no counter moves. The one site of
     * the dumper turns the rejection into the lookup by name it ran before the cache.
     *
     * @param target the runtime class of the instance the getter is invoked on
     * @param field  a field declared by {@code target} or by one of its ancestors
     * @return the public getter of the field on {@code target}, or {@code null} when there
     *         is none
     * @throws NullPointerException if {@code target} or {@code field} is {@code null}
     * @throws IllegalArgumentException if the declaring class of {@code field} is neither
     *         {@code target} nor a superclass or an interface of it; nothing is touched
     *         then
     */
    public static Method getter(Class<?> target, Field field) {
        checkFieldOwner(target, field);
        // the call reached the cache: from here on it is a request, whatever its answer
        getterRequests.increment();
        return GETTERS.get(target)
                .computeIfAbsent(field, key -> computeGetter(target, key))
                .orElse(null);
    }

    /**
     * Computes the entry of one (runtime class, field) pair — the lookup the dumper ran
     * before the cache, unchanged — and counts it: one increment of
     * {@link #gettersComputed}, for a getter and for a missing getter alike. Runs at most
     * once per pair.
     */
    private static Optional<Method> computeGetter(Class<?> target, Field field) {
        Optional<Method> getter;
        try {
            getter = Optional.of(target.getMethod(ReflectionHelper.getGetterName(field.getName())));
        } catch (NoSuchMethodException e) {
            getter = Optional.empty();
        }
        gettersComputed.increment();
        return getter;
    }

    /**
     * Returns the fields carrying {@link FieldOrder} that are declared by
     * {@code instanceClass} and its superclasses strictly below {@code parentClass}, ordered
     * by index — the array {@code FieldsBuilder.buildFields(Object, Object)} returns.
     *
     * <p>The array comes from the cache described in the class comment: it is computed
     * only when the pair is met for the first time. The entry of the class takes the
     * ordered fields of a superclass from the entry of that superclass for the same
     * parent class wherever there is one (the class comment says when there is none);
     * the fields of the class itself are examined in the order of
     * {@link Class#getDeclaredFields()}, after the inherited ones. The result is a fresh
     * copy of the cached array: the caller may modify it.
     *
     * <p><b>The parent class.</b> {@code parentClass} must be {@link Object} or an
     * ancestor of {@code instanceClass}. An ancestor that is not on the superclass chain
     * is a legal parent — an interface the class implements, an array class for an array
     * class: the walk does not meet it and ends at {@link Object}, so the whole chain is
     * ordered. Whatever the parent class, the call pins no class and no classloader: the
     * class comment states the three rules that keep every entry harmless.
     *
     * <p>The parent class is checked once, here, before anything is touched; the walk up
     * the hierarchy does not check it again. A parent class that is neither
     * {@link Object} nor an ancestor is rejected with the same
     * {@link IllegalArgumentException} that {@code FieldsBuilder.buildFields} throws for a
     * parent object outside the hierarchy (one check for both entry points). Nothing is
     * touched then: not even the map of the instance class is created, no entry is
     * stored, no declared field is examined.
     *
     * <p>A parent class that is the instance class itself ends the walk before anything
     * else: nothing is declared below the class itself (issue 25), so the result is empty
     * and neither the cache nor the declared fields are touched.
     *
     * <p><b>Identity of the fields.</b> A pair the check lets through gets an entry, in
     * the map of the asked class (it extends or implements the parent class, or the
     * parent class is {@link Object}), whenever its computation succeeds; a pair that
     * fails — a duplicate {@link FieldOrder} index — gets none. Two calls for one class
     * pair therefore return two arrays whose elements are the same {@code Field} objects,
     * for as long as the entry lives — the life of the class. No more than that holds: an
     * entry computed for another parent class may hold another {@code Field} object for
     * the same declared field, so a caller that keeps {@code Field} objects may compare
     * them by identity inside one class pair only.
     *
     * @param instanceClass the class whose ordered fields below {@code parentClass} are returned
     * @param parentClass   the class whose own fields and whose ancestors' fields are
     *                      excluded; {@link Object} orders the whole hierarchy
     * @return a new array with the ordered fields, empty when nothing is declared below
     *         {@code parentClass}
     * @throws NullPointerException if {@code instanceClass} or {@code parentClass} is {@code null}
     * @throws IllegalArgumentException if {@code parentClass} is neither {@link Object} nor
     *         an ancestor of {@code instanceClass}; nothing is touched then
     * @throws IllegalStateException if two of the fields share a {@link FieldOrder} index.
     *         The failing pair gets no entry and the next call for it throws again; the
     *         entries of the superclasses of the failing class that the walk stored before
     *         it reached that class stay — they are valid
     */
    public static Field[] orderedFields(Class<?> instanceClass, Class<?> parentClass) {
        Objects.requireNonNull(instanceClass, "instanceClass must not be null");
        Objects.requireNonNull(parentClass, "parentClass must not be null");
        checkParent(instanceClass, parentClass);
        if (instanceClass == parentClass) {
            return new Field[0];
        }
        return entry(instanceClass, parentClass);
    }

    /**
     * Checks the parent class for the two public entry points,
     * {@link #orderedFields} and {@code FieldsBuilder.buildFields}, before either one
     * touches anything (the precondition is stated in the Javadoc of
     * {@link #orderedFields}): one method, so the exception and its message exist once.
     * The walk up the hierarchy inside the cache does not call it. For a parent class on
     * the superclass chain every superclass the walk asks passes it as well; for one
     * outside the chain the walk asks superclasses that would not pass it — and must
     * answer them all the same, or the whole chain would not be ordered.
     *
     * @throws IllegalArgumentException if {@code parentClass} is neither {@link Object} nor
     *         an ancestor of {@code instanceClass}
     */
    static void checkParent(Class<?> instanceClass, Class<?> parentClass) {
        if (parentClass != Object.class && !parentClass.isAssignableFrom(instanceClass)) {
            throw new IllegalArgumentException("parent class " + parentClass.getName()
                    + " is not an ancestor of " + instanceClass.getName());
        }
    }

    /**
     * Returns a copy of the entry of one class pair, computing the entry when the pair is
     * met for the first time.
     *
     * <p>The entry is stored only in the map of a class that extends or implements
     * {@code parentClass} — the third rule of "For how long" in the class comment.
     * {@link Object} is sorted out first: it is the parent class of nearly every call.
     * A superclass that does not extend or implement the parent class — one above the
     * class that implements an interface asked as the parent — is computed for the entry
     * of the class below instead, every time that entry is computed, and stores nothing.
     *
     * <p>Nothing is rejected here: {@link #orderedFields} has checked the pair, and the
     * walk asks superclasses only. The one test below does not reject either — it decides
     * only whether the result is stored.
     */
    private static Field[] entry(Class<?> instanceClass, Class<?> parentClass) {
        if (parentClass != Object.class && !parentClass.isAssignableFrom(instanceClass)) {
            // not stored: the class does not extend or implement the parent class (third
            // rule of the class comment) — computed for the entry of the class below only
            return fieldsBelow(instanceClass, parentClass);
        }
        Field[] cached = ORDERED_FIELDS.get(instanceClass)
                .computeIfAbsent(parentClass, key -> computeOrderedFields(instanceClass, key));
        return cached.clone();
    }

    /**
     * Computes the entry of one class pair, the computation that stores an entry, and
     * counts it: one increment of {@link #fieldsComputed}. Runs at most once per pair
     * that gets an entry; a pair whose computation fails is computed again on every call
     * for it.
     *
     * @throws IllegalStateException if two of the fields share a {@link FieldOrder} index;
     *         the caller ({@code computeIfAbsent}) stores nothing then
     */
    private static Field[] computeOrderedFields(Class<?> instanceClass, Class<?> parentClass) {
        Field[] fields = fieldsBelow(instanceClass, parentClass);
        fieldsComputed.increment();
        return fields;
    }

    /**
     * The ordered fields of one class below a parent class: the declared fields of
     * {@code instanceClass} and the ordered fields of its superclasses below
     * {@code parentClass}, ordered by index — whether the result becomes an entry or is
     * computed for the entry of a class below.
     *
     * <p>The walk ends at the parent class, and at {@link Object} as well: a class whose
     * superclass is {@code Object} has no inherited part, whatever the parent class is.
     * {@code Object} declares no field, so the result is the same as if it was examined;
     * and the walk never asks {@code Object} for a parent class that is an ancestor of
     * the asked class but not of {@code Object}.
     *
     * <p>The union is examined with the inherited ordered fields first and the declared
     * fields of the class after them, in the order of {@link Class#getDeclaredFields()}:
     * when two fields share an index, the exception names the field met earlier first and
     * the class that declares the field met last — the same message for two fields of one
     * class, for a field of the class against an inherited one and for two inherited
     * fields (the last case fails while the fields of the class that declares them are
     * ordered, not in the asked class).
     *
     * @throws IllegalStateException if two of the fields share a {@link FieldOrder} index
     */
    private static Field[] fieldsBelow(Class<?> instanceClass, Class<?> parentClass) {
        Field[] declared = instanceClass.getDeclaredFields();
        Class<?> superClass = instanceClass.getSuperclass();
        // the superclass Object ends the inherited part as the parent class does: it
        // declares no field, and so the walk never asks Object for a parent class that is
        // an ancestor of this class but not of Object (an interface, an array class)
        Field[] inherited = (superClass == null || superClass == Object.class || superClass == parentClass)
                ? new Field[0]
                : entry(superClass, parentClass);

        Map<Integer, Field> byIndex = new TreeMap<>();
        for (Field inheritedField : inherited) {
            // the entry of the superclass is built by this very method: its fields carry
            // @FieldOrder and their indexes are unique
            byIndex.put(inheritedField.getAnnotation(FieldOrder.class).index(), inheritedField);
        }
        for (Field declaredField : declared) {
            declaredFieldsExamined.increment();
            FieldOrder fieldOrder = declaredField.getAnnotation(FieldOrder.class);
            if (fieldOrder == null) {
                // no @FieldOrder on this field: it is not an ordered field, so the loader
                // does not read it
                unorderedFieldsExamined.increment();
                continue;
            }
            int index = fieldOrder.index();
            Field prev = byIndex.put(index, declaredField);
            if (prev != null) {
                throw new IllegalStateException("Duplicate @FieldOrder index " + index
                        + ": fields '" + prev.getName() + "' and '" + declaredField.getName()
                        + "' in class " + declaredField.getDeclaringClass().getName());
            }
        }

        // the values of a TreeMap come in key order: the fields are ordered by index
        Field[] fields = new Field[byIndex.size()];
        int i = 0;
        for (Field field : byIndex.values()) {
            fields[i] = field;
            i++;
        }
        return fields;
    }

    /**
     * Sets the eleven counters back to zero. For tests and audits only: nothing in the
     * library calls it.
     */
    static void resetCounters() {
        fieldsComputed.reset();
        declaredFieldsExamined.reset();
        unorderedFieldsExamined.reset();
        settersComputed.reset();
        injectionSettersComputed.reset();
        setterRequests.reset();
        injectionSetterRequests.reset();
        constructorsComputed.reset();
        constructorRequests.reset();
        gettersComputed.reset();
        getterRequests.reset();
    }
}
