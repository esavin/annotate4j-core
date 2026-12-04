package annotate4j.core.validation.exceptions;

import java.lang.reflect.Field;

/**
 * Raised when a container field ({@code List}, {@code Map} or array) carries no
 * {@code ContainerSize} annotation: the number of elements is unknown, so the structure is
 * not loadable. Declare the size with {@code @ContainerSize(value = ...)} or
 * {@code @ContainerSize(fieldName = ...)}, or read until the end of the stream with
 * {@code @ContainerSize(untilEof = true)} (issue 14).
 *
 * @author Eugene Savin
 */
public class MissingContainerSizeException extends ValidationException {

    private Class clazz;
    private Field field;

    public MissingContainerSizeException(Class clazz, Field field) {
        this.clazz = clazz;
        this.field = field;
    }

    public Class getClazz() {
        return clazz;
    }

    public Field getField() {
        return field;
    }

    @Override
    public String getMessage() {
        return "Container field " + field.getName() + " in class " + clazz.getName()
                + " has no @ContainerSize annotation: declare the number of elements with"
                + " @ContainerSize(value = ...) or @ContainerSize(fieldName = ...), or read the"
                + " container until the end of the stream with @ContainerSize(untilEof = true)";
    }
}
