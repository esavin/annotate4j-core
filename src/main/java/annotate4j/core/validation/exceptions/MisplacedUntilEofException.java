package annotate4j.core.validation.exceptions;

import java.lang.reflect.Field;

/**
 * Raised when a {@code @ContainerSize(untilEof = true)} container can not be the last thing
 * an instance reads from the stream. An until-EOF container consumes everything up to the
 * end of the stream, so whatever is read after it - the next field of the same structure,
 * a nested structure that ends with it but is followed by other fields, or the fields a
 * class switch reads afterwards - always fails with an unexpected end of stream:
 * {@code load(dump(x))} can never succeed for such a structure, although the rest of the
 * validation used to pass.
 *
 * @author Eugene Savin
 */
public class MisplacedUntilEofException extends ValidationException {

    private static final long serialVersionUID = 1L;

    private final Class clazz;
    private final Field field;
    private final String reason;

    public MisplacedUntilEofException(Class clazz, Field field, String reason) {
        this.clazz = clazz;
        this.field = field;
        this.reason = reason;
    }

    public Class getClazz() {
        return clazz;
    }

    public Field getField() {
        return field;
    }

    public String getReason() {
        return reason;
    }

    @Override
    public String getMessage() {
        return "@ContainerSize(untilEof = true) on field " + field.getName() + " of class "
                + clazz.getName() + " can not be the last thing read from the stream: " + reason
                + "; an until-EOF container consumes everything up to the end of the stream,"
                + " so whatever is read after it always fails with an unexpected end of stream";
    }
}
