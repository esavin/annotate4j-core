package annotate4j.core.bin.utils;

import annotate4j.core.bin.exceptions.AnnotationNotSpecifiedException;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;

/**
 * @author Eugene Savin
 */
public class AnnotationHelper {

    public static <T extends Annotation> T getClassAnnotationOrNull(String className, Class<T> annotationClass) {
        try {
            Class c = Class.forName(className);
            return getClassAnnotationOrNull(c, annotationClass);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    public static <T extends Annotation> T getClassAnnotationOrNull(Class<?> c, Class<T> annotationClass) {
        if (c == null) {
            return null;
        }
        T annotation = c.getAnnotation(annotationClass);
        if (annotation != null) {
            return annotation;
        }
        if (Object.class.equals(c)) {
            return null;
        }
        return getClassAnnotationOrNull(c.getSuperclass(), annotationClass);

    }

    public static <T extends Annotation> T getAnnotation(Class<?> c, Field field, Class<T> annotationClass) throws AnnotationNotSpecifiedException {
        T t = getAnnotationOrNull(field, annotationClass);
        if (t == null) {
            throw new AnnotationNotSpecifiedException(annotationClass.getName(), field.getName(), c.getName());
        }
        return t;
    }

    /**
     * Returns the annotation of type {@code annotationClass} declared on {@code field}
     * itself, or {@code null}. Only field-level annotations are inspected: annotating
     * setters/getters has no effect.
     */
    public static <T extends Annotation> T getAnnotationOrNull(Field field, Class<T> annotationClass) {
        return field.getAnnotation(annotationClass);
    }

}
