package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.OrderNotSpecifiedException;

import java.lang.reflect.Field;
import java.util.*;

/**
 * @author Eugene Savin
 */
public class FieldsBuilder {

    /**
     * Builds the array of fields of {@code instance}, ordered by {@link FieldOrder},
     * walking the superclass chain up to (but not including) the class of {@code parent}.
     *
     * <p>The result is not cached (issue 09): the method runs once per structure per load,
     * so the reflection cost is small next to the stream I/O, while the old static cache
     * keyed by class-name strings handed a class loaded by one classloader the fields of a
     * same-named class loaded by another classloader, pinned every loaded class (and its
     * classloader) forever, and died with a bare {@code NullPointerException} when the
     * parent was not an ancestor of the instance class.
     *
     * @param instance the structure instance (or a {@code Class}) to build the fields for
     * @param parent   the object whose class ends the walk: fields declared by that class
     *                 and its ancestors are not included; pass {@code null} (no parent —
     *                 issue 14 replaced the {@code new Object()} marker with an explicit
     *                 null) or an {@code Object} instance to include the whole hierarchy
     * @return the ordered fields of {@code instance} declared below {@code parent}'s
     *         class; empty when {@code parent}'s class IS the instance class (nothing
     *         is declared below the class itself — issue 25)
     * @throws IllegalArgumentException if {@code instance} is {@code null}, or {@code parent}
     *         is not an instance of a class in {@code instance}'s hierarchy
     */
    public static Field[] buildFields(Object instance, Object parent) {
        if (instance == null) {
            throw new IllegalArgumentException("instance must not be null");
        }
        Class<?> instanceClass = (instance instanceof Class) ? (Class<?>) instance : instance.getClass();
        Class<?> parentClass = (parent == null) ? Object.class : parent.getClass();
        if (parentClass != Object.class && !parentClass.isAssignableFrom(instanceClass)) {
            throw new IllegalArgumentException("parent class " + parentClass.getName()
                    + " is not an ancestor of " + instanceClass.getName());
        }
        return buildFieldsBelow(instanceClass, parentClass);
    }

    /**
     * Returns the ordered fields declared by {@code instanceClass} and its superclasses
     * strictly below {@code parentClass} (the {@code parentClass} fields themselves are
     * excluded — they were already read by the time the walk reaches the parent object).
     * When {@code instanceClass} IS {@code parentClass} (a parent object of the same
     * class as the instance, e.g. after a self-switch) nothing is below the parent
     * class, so the result is empty (issue 25): without the check the walk never met
     * the boundary and returned the fields of the whole hierarchy again.
     */
    private static Field[] buildFieldsBelow(Class<?> instanceClass, Class<?> parentClass) {
        if (instanceClass == parentClass) {
            return new Field[0];
        }
        Field[] fs = instanceClass.getDeclaredFields();
        // SEAM of the loader performance plan (task A.1): the uncached walk counts what the
        // cache of task A.2 must save
        MemberCache.fieldsComputed.increment();

        Class<?> superClass = instanceClass.getSuperclass();
        Field[] parentFields = (superClass == null || superClass == parentClass)
                ? new Field[0]
                : buildFieldsBelow(superClass, parentClass);

        int fsLength = fs.length;
        Field[] ff = new Field[fsLength + parentFields.length];
        int k;
        for (k = 0; k < parentFields.length; k++) {
            ff[k] = parentFields[k];
        }
        for (int j = 0; j < fsLength; j++) {
            ff[k] = fs[j];
            k++;
        }
        if (ff.length < 1) {
            return new Field[0];
        }
        Map<Integer, Field> m = new TreeMap<Integer, Field>();
        for (int i = 0; i < ff.length; i++) {
            Field f = ff[i];
            if (i >= parentFields.length) {
                // SEAM: a declared field of this class is examined (the inherited ones were
                // examined by the recursive call)
                MemberCache.declaredFieldsExamined.increment();
            }
            try {
                int index = ReflectionHelper.getOrder(instanceClass, f);
                Field prev = m.put(index, f);
                if (prev != null) {
                    throw new IllegalStateException("Duplicate @FieldOrder index " + index
                            + ": fields '" + prev.getName() + "' and '" + f.getName()
                            + "' in class " + f.getDeclaringClass().getName());
                }
            } catch (OrderNotSpecifiedException e) {
                // SEAM: a field without the annotation
                MemberCache.unorderedFieldsExamined.increment();
                // no @FieldOrder on this field: it is not an ordered field, so the loader
                // does not read it
            }
        }
        Field[] fields = new Field[m.size()];
        Set<Integer> keys = m.keySet();
        Iterator<Integer> iter = keys.iterator();
        int i = 0;
        while (iter.hasNext()) {
            Integer key = iter.next();
            Field f = m.get(key);
            fields[i] = f;
            i++;
        }
        return fields;
    }

    public static Set<Field> buildFields(Class clazz) {
        Set<Field> s = new HashSet<Field>();
        if (!clazz.getSuperclass().equals(Object.class)) {
            s.addAll(buildFields(clazz.getSuperclass()));
        }
        for (Field f : clazz.getDeclaredFields()) {
            if (f.getAnnotation(FieldOrder.class) != null)
                s.add(f);
        }
        return s;
    }


}
