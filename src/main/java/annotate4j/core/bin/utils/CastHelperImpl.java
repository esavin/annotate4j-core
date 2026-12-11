package annotate4j.core.bin.utils;

import annotate4j.core.bin.exceptions.CastException;
import annotate4j.core.bin.exceptions.ClassesNotInSameHierarchyException;
import annotate4j.core.bin.exceptions.FieldReadException;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * @author Eugene Savin
 */
public class CastHelperImpl implements CastHelper {

    /**
     * Copy all ordered field values from parent object to inheritor
     *
     * <p>The walk covers the whole hierarchy of {@code parent}, not only the
     * fields its own class declares (issue 08): the load that preceded the
     * class switch read every ordered field from the topmost superclass down,
     * and the continuation load reads only the fields declared below
     * {@code parent}'s class, so a field of an upper superclass level would be
     * silently lost if it were not copied here.
     *
     * <p>The setter of the inheritor a value is copied through comes from the cache
     * of {@link MemberCache#setter(Class, Field)}: it is looked up by reflection once
     * per (inheritor class, field) pair, for the life of the class. A field the
     * inheritor has no setter for fails the copy every time with the same
     * {@code CastException}, caused by the {@code NoSuchMethodException} of the
     * reflective lookup.
     *
     * <p>The rejection of the cache can not be met here. {@link MemberCache#setter}
     * refuses a {@link Field} whose declaring class is not an ancestor of the class it
     * is asked for, but the inheritor is an instance of the class of {@code parent} —
     * checked above, before anything is looked up — or of a subclass of it, and the
     * fields are those of the hierarchy of {@code parent}: every one of them is declared
     * by the class of the inheritor or by an ancestor of it. The other sites of the
     * lookup, {@code GenericLoader.setterOf} and {@code InputStreamLoader.readField},
     * answer a rejected pair with the lookup by name; this copy needs no such answer.
     *
     * @param parent    parent object
     * @param inheritor inherit object
     * @return inheritor type instance
     * @throws ClassesNotInSameHierarchyException
     *          if the objects not in same hierarchy
     * @throws CastException
     *          if a field value can not be copied to the inheritor
     */
    public Object cast(Object parent, Object inheritor) throws FieldReadException {
        if (parent == inheritor) {
            return parent;
        }
        if (!parent.getClass().isInstance(inheritor)) {
            throw new ClassesNotInSameHierarchyException(parent.getClass().getName(),
                    inheritor.getClass().getName());
        }

        Field[] fields = FieldsBuilder.buildFields(parent, null);
        for (int i = 0; i < fields.length; i++) {
            try {
                Method parentGetter = ReflectionHelper.getGetter(parent.getClass(), fields[i].getName());
                Method childSetter = MemberCache.setter(inheritor.getClass(), fields[i]);
                if (childSetter == null) {
                    // a cached miss: the cache answers null only when this lookup throws,
                    // so the NoSuchMethodException of the JDK itself reaches the catch
                    childSetter = ReflectionHelper.getSetter(inheritor.getClass(), fields[i].getName(), fields[i].getType());
                }
                Object obj = parentGetter.invoke(parent);
                childSetter.invoke(inheritor, obj);
            } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
                throw new CastException("Can not copy field " + fields[i].getName() + " from "
                        + parent.getClass().getName() + " to " + inheritor.getClass().getName(), e);
            }
        }


        return inheritor;
    }
}
