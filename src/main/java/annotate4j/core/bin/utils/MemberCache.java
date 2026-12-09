package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.FieldOrder;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * The cache of the ordered fields of a structure class (loader performance plan): the
 * ordered field array of an (instance class, parent class) pair is computed once and reused
 * by every further call. This class is the home of the reflection caches of the plan; at
 * stage A it holds the ordered field arrays.
 *
 * <p><b>What is cached.</b> The array of the {@link Field}s that carry {@link FieldOrder},
 * ordered by index, of one instance class and its superclasses below one parent class —
 * the array {@code FieldsBuilder.buildFields(Object, Object)} hands to the loader and the
 * dumper. It is computed once per (instance class, parent class) pair and reused by every
 * further call: a load asks for it once per nested object (about a thousand times per
 * class file of a non-trivial format), so without the cache the same class hierarchy is
 * walked and the same declared fields are examined over and over again.
 *
 * <p><b>For how long.</b> For the life of the class. The entries live in a
 * {@link ClassValue}: one map per instance class, keyed by the parent class. An entry
 * therefore dies together with its class, and no static state pins a class or its
 * classloader. One precondition keeps that true for every entry: the parent class is
 * {@link Object} or an ancestor of the instance class. {@link #orderedFields} rejects any
 * other parent before the cache is touched — an entry keyed by a foreign class in the map
 * of a class that never dies ({@code Object} at the top of an endless walk, or a primitive
 * asked for itself) would keep that class and its classloader alive forever.
 *
 * <p><b>Thread safety.</b> The cache may be used from any number of threads at once. An
 * entry is created only by {@link ConcurrentHashMap#computeIfAbsent}, so the computation
 * of a pair runs at most once however many threads ask for the pair at the same time, and
 * a cached array is never modified after it is stored.
 *
 * <p><b>Recursion inside {@code computeIfAbsent}.</b> The entry of a class takes the
 * ordered fields of its superclasses from their own entries instead of walking them
 * again. Every class has a map of its own and a class hierarchy has no cycles, so the
 * computation never re-enters the map it is running in (which {@code computeIfAbsent}
 * would reject with "Recursive update"). The levels of a hierarchy are always taken from
 * the subclass to the superclass, so threads asking for entries of different levels can
 * not block each other for good.
 *
 * <p><b>Failures are not cached.</b> A computation that fails — two fields sharing a
 * {@link FieldOrder} index throw an {@link IllegalStateException} — records nothing: no
 * entry is stored when the computation throws, so every later call computes again and
 * throws a newly built exception with the same message, exactly as without the cache.
 *
 * <p><b>The caller may modify the returned array.</b> Every call returns a fresh copy of
 * the cached array; the copy is the caller's own, the cached one stays untouched.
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
     * Ordered field arrays computed: one increment per computation of the entry of a class
     * pair, so also the number of distinct class pairs computed successfully. A failed
     * computation computes no array and is not counted.
     */
    static final LongAdder fieldsComputed = new LongAdder();
    /** Declared fields examined while computing the ordered field arrays: one increment per declared field. */
    static final LongAdder declaredFieldsExamined = new LongAdder();
    /** Of the examined declared fields, the ones that carry no {@link FieldOrder}. */
    static final LongAdder unorderedFieldsExamined = new LongAdder();

    private MemberCache() {
    }

    /**
     * Returns the fields carrying {@link FieldOrder} that are declared by
     * {@code instanceClass} and its superclasses strictly below {@code parentClass}, ordered
     * by index — the array {@code FieldsBuilder.buildFields(Object, Object)} returns.
     *
     * <p>The array comes from the cache described in the class comment: it is computed
     * only when the pair is met for the first time. The entry of the class takes the
     * ordered fields of the superclasses from their own entries; the fields of the class
     * itself are examined in the order of {@link Class#getDeclaredFields()}, after the
     * inherited ones. The result is a fresh copy of the cached array: the caller may
     * modify it.
     *
     * <p>The parent class must be {@link Object} or an ancestor of {@code instanceClass};
     * any other parent class is rejected before the cache is touched, with the same
     * {@link IllegalArgumentException} that {@code FieldsBuilder.buildFields} throws for a
     * parent object outside the hierarchy (one check for both entry points). The
     * precondition exists for the lifetime promised in the class comment: without it the
     * walk would never meet its boundary and would store an entry keyed by the foreign
     * class in the map of a class that never dies — {@code Object} at the top of the walk,
     * or a primitive asked for itself — keeping the foreign class and its classloader
     * alive forever.
     *
     * <p>A parent class that is the instance class itself ends the walk before anything
     * else: nothing is declared below the class itself (issue 25), so the result is empty
     * and neither the cache nor the declared fields are touched.
     *
     * @param instanceClass the class whose ordered fields below {@code parentClass} are returned
     * @param parentClass   the class whose own fields and whose ancestors' fields are
     *                      excluded; {@link Object} orders the whole hierarchy
     * @return a new array with the ordered fields, empty when nothing is declared below
     *         {@code parentClass}
     * @throws NullPointerException if {@code instanceClass} or {@code parentClass} is {@code null}
     * @throws IllegalArgumentException if {@code parentClass} is neither {@link Object} nor
     *         an ancestor of {@code instanceClass}; nothing is touched then
     * @throws IllegalStateException if two of the fields share a {@link FieldOrder} index;
     *         nothing is cached then, the next call throws again
     */
    public static Field[] orderedFields(Class<?> instanceClass, Class<?> parentClass) {
        Objects.requireNonNull(instanceClass, "instanceClass must not be null");
        Objects.requireNonNull(parentClass, "parentClass must not be null");
        checkParent(instanceClass, parentClass);
        if (instanceClass == parentClass) {
            return new Field[0];
        }
        Field[] cached = ORDERED_FIELDS.get(instanceClass)
                .computeIfAbsent(parentClass, key -> computeOrderedFields(instanceClass, key));
        return cached.clone();
    }

    /**
     * Checks the precondition of both entry points of the cache,
     * {@link #orderedFields} and {@code FieldsBuilder.buildFields}: {@code parentClass}
     * must be {@link Object} or an ancestor of {@code instanceClass}. Each of them calls
     * this method before it touches the cache, so the check and its message exist once.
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
     * Computes the entry of one class pair: the declared fields of {@code instanceClass}
     * and the ordered fields of its superclasses below {@code parentClass}, ordered by
     * index. Runs at most once per pair.
     *
     * <p>The union is examined with the inherited ordered fields first and the declared
     * fields of the class after them, in the order of {@link Class#getDeclaredFields()}:
     * when two fields share an index, the exception names the field met earlier first and
     * the class that declares the field met last — the same message for two fields of one
     * class, for a field of the class against an inherited one and for two inherited
     * fields (the last case fails in the entry of the class that declares them).
     *
     * @throws IllegalStateException if two of the fields share a {@link FieldOrder} index;
     *         the caller ({@code computeIfAbsent}) stores nothing then
     */
    private static Field[] computeOrderedFields(Class<?> instanceClass, Class<?> parentClass) {
        Field[] declared = instanceClass.getDeclaredFields();
        Class<?> superClass = instanceClass.getSuperclass();
        Field[] inherited = (superClass == null || superClass == parentClass)
                ? new Field[0]
                : orderedFields(superClass, parentClass);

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
        fieldsComputed.increment();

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
     * Sets the three counters back to zero. For tests and audits only: nothing in the
     * library calls it.
     */
    static void resetCounters() {
        fieldsComputed.reset();
        declaredFieldsExamined.reset();
        unorderedFieldsExamined.reset();
    }
}
