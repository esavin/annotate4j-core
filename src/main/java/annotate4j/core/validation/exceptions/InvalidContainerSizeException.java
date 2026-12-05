package annotate4j.core.validation.exceptions;

import annotate4j.core.bin.annotation.ContainerSize;

import java.lang.reflect.Field;

/**
 * Raised when {@code @ContainerSize(value = ...)} declares a value below -1 (issue 16):
 * -1 is the reserved "not set" marker and every value of 0 or greater — including zero —
 * is a valid fixed size, so a value below -1 is a configuration error.
 *
 * @author Eugene Savin
 */
public class InvalidContainerSizeException extends ValidationException {

    private Class clazz;
    private Field field;
    private long value;

    public InvalidContainerSizeException(Class clazz, Field field, ContainerSize cs) {
        this.clazz = clazz;
        this.field = field;
        this.value = cs.value();
    }

    public Class getClazz() {
        return clazz;
    }

    public Field getField() {
        return field;
    }

    public long getValue() {
        return value;
    }

    @Override
    public String getMessage() {
        return "Container field " + field.getName() + " in class " + clazz.getName()
                + " declares an invalid fixed size value()=" + value
                + ": the fixed size must be 0 or greater (-1 is the reserved 'not set' marker"
                + " that selects the counter-based fieldName() or untilEof() mode)";
    }
}
