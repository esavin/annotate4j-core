package annotate4j.core.validation.exceptions;

import java.lang.reflect.Field;

/**
 * Raised when a {@code String} field carries both a {@code ContainerSize} and a
 * {@code StringTerminator} annotation. The two declarations disagree on how the value is
 * delimited: the loader reads the value up to the terminator and ignores the declared
 * size, while the dumper enforces the size before it writes. Such a field can not have one
 * well-defined meaning, so exactly one of the two must be declared.
 *
 * @author Eugene Savin
 */
public class AmbiguousStringSizeException extends ValidationException {

    private static final long serialVersionUID = 1L;

    private final Class clazz;
    private final Field field;

    public AmbiguousStringSizeException(Class clazz, Field field) {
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
        return "String field " + field.getName() + " in class " + clazz.getName()
                + " declares both @ContainerSize and @StringTerminator: the loader reads the"
                + " value up to the terminator and ignores the declared size, while the dumper"
                + " enforces the size before it writes; declare exactly one of them - a fixed"
                + " byte length (@ContainerSize) or a terminator (@StringTerminator)";
    }
}
