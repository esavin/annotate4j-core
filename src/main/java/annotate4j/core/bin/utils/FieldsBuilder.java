package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.FieldOrder;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;

/**
 * @author Eugene Savin
 */
public class FieldsBuilder {

    /**
     * Builds the array of fields of {@code instance}, ordered by {@link FieldOrder},
     * walking the superclass chain up to (but not including) the class of {@code parent}.
     *
     * <p>The array is cached (loader performance plan, stage A). The method runs once per
     * nested object of a load — about a thousand times per class file of a non-trivial
     * format — so the ordered fields are computed once per (instance class, parent class)
     * pair and every further call reuses them; {@link MemberCache} describes for how long
     * an entry lives, the thread safety and why a failure is never cached. Every call
     * still returns a fresh array: the caller may modify it.
     *
     * <p>The cache avoids the three defects that removed its predecessor (issue 09). It is
     * keyed by the {@link Class} objects themselves, not by class-name strings, so a class
     * loaded by one classloader is never handed the fields of a same-named class loaded
     * by another classloader. It keeps the classes in a {@link ClassValue}, so an entry
     * dies together with its class instead of pinning the class and its classloader
     * forever. And the parent is checked below before the cache is touched, so a parent
     * that is not an ancestor of the instance class fails with the
     * {@code IllegalArgumentException} documented here, not with a bare
     * {@code NullPointerException} deep in the recursion.
     *
     * <p>A duplicate {@link FieldOrder} index stays an error on every call: the
     * {@code IllegalStateException} is built anew each time (a duplicate would otherwise
     * silently drop one field and desynchronize the stream, issue 07).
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
     * @throws IllegalStateException if two of the fields below {@code parent}'s class share
     *         a {@link FieldOrder} index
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
        // a parent object of the SAME class as the instance (e.g. after a self-switch):
        // nothing is declared below the class itself, so the walk ends here without
        // touching the cache or the declared fields (issue 25)
        if (instanceClass == parentClass) {
            return new Field[0];
        }
        return MemberCache.orderedFields(instanceClass, parentClass);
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
