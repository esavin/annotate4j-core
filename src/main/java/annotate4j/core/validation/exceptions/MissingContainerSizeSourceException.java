package annotate4j.core.validation.exceptions;

import java.lang.reflect.Field;

/**
 * Raised when a container field carries a {@code ContainerSize} annotation that names no
 * size source: no fixed {@code value()}, no counter {@code fieldName()} and
 * {@code untilEof()} is false. The annotation says the container is sized, but not by what,
 * so the structure is not loadable. Before this check such a field was reported as a
 * missing counter field with an empty name (the validator) or as an absent getter named
 * {@code "get"} (the loader and the dumper).
 *
 * @author Eugene Savin
 */
public class MissingContainerSizeSourceException extends ValidationException {

    private static final long serialVersionUID = 1L;

    private final Class clazz;
    private final Field field;

    public MissingContainerSizeSourceException(Class clazz, Field field) {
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
        return "@ContainerSize on field " + field.getName() + " in class " + clazz.getName()
                + " declares no size source: set value() (a fixed size), fieldName() (a counter"
                + " field) or untilEof = true";
    }
}
