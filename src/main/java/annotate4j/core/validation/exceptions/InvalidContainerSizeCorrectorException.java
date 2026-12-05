package annotate4j.core.validation.exceptions;

import annotate4j.core.bin.annotation.ContainerSize;

import java.lang.reflect.Field;

/**
 * Raised when {@code @ContainerSize(corrector = ...)} is combined with a fixed
 * {@code value()} (issue 16): the corrector adjusts a counter-field value, so it is only
 * meaningful in the counter-based mode ({@code @ContainerSize(fieldName = ...)}); with a
 * fixed size it would be silently ignored.
 *
 * @author Eugene Savin
 */
public class InvalidContainerSizeCorrectorException extends ValidationException {

    private Class clazz;
    private Field field;
    private long value;
    private long corrector;

    public InvalidContainerSizeCorrectorException(Class clazz, Field field, ContainerSize cs) {
        this.clazz = clazz;
        this.field = field;
        this.value = cs.value();
        this.corrector = cs.corrector();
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
                + " declares corrector()=" + corrector + " together with the fixed size value()="
                + value + ": the corrector applies only to the counter-based mode"
                + " (@ContainerSize(fieldName = ...))";
    }
}
