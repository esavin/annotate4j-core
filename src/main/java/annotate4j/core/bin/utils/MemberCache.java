package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.FieldOrder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * The reflection caches of the loader (loader performance plan): a result that depends on
 * classes alone — the ordered field array of a class pair, the setter of a field — is
 * resolved once and reused by every further call, for the life of the classes. One policy
 * serves every cache: the key is a {@link Class} object, the entries live in a
 * {@link ClassValue} and die together with the class, an entry is created only by
 * {@link ConcurrentHashMap#computeIfAbsent}, a stored value is never modified, a failure
 * records no entry — and no lookup of this class pins a class or its classloader.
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
 * the same load tree, a later load, another thread. Without the cache the lookup ran on
 * every read of an array field and of a nested structure field and once per load tree
 * for every other field. The runtime class is part of the key (issue 11): sibling
 * subclasses may declare their own setter for a field inherited from a common parent.
 * The cache returns the {@link Method}; it never invokes it — the access check of
 * {@code Method.invoke} is made against the caller, so the invocation stays in the class
 * that makes it today.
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
 * The setter cache keeps the same guarantee by two rules of its own, one for each class
 * an entry refers to:
 * <ul>
 * <li><b>A field belongs to the class it is asked for.</b> {@link #setter} rejects a
 * {@link Field} whose declaring class is neither a superclass nor an interface of the
 * target class, before anything is touched. On every path of the library the field comes
 * from the ordered fields of the very instance, so the check never fires there. It keeps
 * a foreign field out of the map of a class that never dies — {@code String},
 * {@code Object}, a primitive — where it would keep the class that declares it, and that
 * class's classloader, alive forever.</li>
 * <li><b>A method belongs to the same hierarchy as its field.</b> The setter is declared
 * by the target class or by one of its ancestors, like the field, and takes the type of
 * the field as its parameter; the ordered fields of the same class hold that type as
 * well. Its remaining types — the return type and the declared exceptions — are those of
 * the declaration itself, resolved through the classloader of the declaring class like
 * every type a class names.</li>
 * </ul>
 *
 * <p><b>Thread safety.</b> The caches may be used from any number of threads at once. An
 * entry is created only by {@link ConcurrentHashMap#computeIfAbsent}, so a key that gets
 * an entry is computed once however many threads ask for it at the same time, and a
 * cached value is never modified after it is stored. A computation that fails stores no
 * entry (see "Failures are not cached" below), so a failing key is computed again on
 * every call for it, by every thread that asks for it.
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
 * touching no map, every time that entry is computed. The compute function of the setter
 * cache asks for no field list and calls no other lookup of this class: the ordered
 * fields are entered by nested {@code computeIfAbsent} calls from a subclass to its
 * superclass, and a lookup of a subclass from inside the setter cache — while another
 * thread holds a bin of a superclass — would lock in the reversed order.
 *
 * <p><b>Failures are not cached.</b> A computation that fails — two fields sharing a
 * {@link FieldOrder} index throw an {@link IllegalStateException} — records nothing for
 * its own pair: no entry is stored when the computation throws, so every later call for
 * the pair computes again and throws a newly built exception with the same message,
 * exactly as without the cache. The entries the walk stored before it reached the failing
 * class — those of its superclasses — stay; they are valid on their own.
 *
 * <p><b>The caller may modify the returned array.</b> Every call of
 * {@link #orderedFields} returns a fresh copy of the
 * cached array; the copy is the caller's own, the cached one stays untouched.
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
     * Injection setters resolved by reflection (loader performance plan, task B.2). The
     * seam of the tests of the task: while there is no cache it counts the lookups of the
     * loader — one per completed lookup, through
     * {@link #countInjectionSetterLookup()}; the cache of the task counts its computations
     * instead, one per (receiver class, field name, value class) key. A lookup that throws
     * — an ambiguous injection — is not counted either way.
     */
    static final LongAdder injectionSettersComputed = new LongAdder();

    private MemberCache() {
    }

    /**
     * Counts one completed injection setter lookup of the uncached loader: the seam of the
     * tests of task B.2 of the loader performance plan. The counter is package-private
     * and the lookup runs in the loader package, so this is its one way in; the cache of
     * the task counts inside the cache and this method goes.
     */
    public static void countInjectionSetterLookup() {
        injectionSettersComputed.increment();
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
     * same {@link Method}. The cache returns the method, it does not invoke it.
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
     * of the target class is created, no lookup runs, no counter moves.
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
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(field, "field must not be null");
        // the first rule of the setter cache ("For how long" in the class comment),
        // before anything is touched
        Class<?> declaringClass = field.getDeclaringClass();
        if (!declaringClass.isAssignableFrom(target)) {
            throw new IllegalArgumentException("declaring class " + declaringClass.getName()
                    + " of field '" + field.getName() + "' is not an ancestor of " + target.getName());
        }
        return SETTERS.get(target)
                .computeIfAbsent(field, key -> computeSetter(target, key))
                .orElse(null);
    }

    /**
     * Computes the entry of one (runtime class, field) pair — the lookup the loader ran
     * on every read before the cache, unchanged — and counts it: one increment of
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
     * Sets the five counters back to zero. For tests and audits only: nothing in the
     * library calls it.
     */
    static void resetCounters() {
        fieldsComputed.reset();
        declaredFieldsExamined.reset();
        unorderedFieldsExamined.reset();
        settersComputed.reset();
        injectionSettersComputed.reset();
    }
}
