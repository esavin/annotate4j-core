package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.FieldOrder;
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
     * Copy all fields value from parent object to inheritor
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

        Field[] fields = parent.getClass().getDeclaredFields();
        for (int i = 0; i < fields.length; i++) {
            if (fields[i].getAnnotation(FieldOrder.class) == null) {
                continue;
            }
            try {
                Method parentGetter = ReflectionHelper.getGetter(parent.getClass(), fields[i].getName());
                Method childSetter = ReflectionHelper.getSetter(inheritor.getClass(), fields[i].getName(), fields[i].getType());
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
