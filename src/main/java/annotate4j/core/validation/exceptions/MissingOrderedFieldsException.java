package annotate4j.core.validation.exceptions;

/**
 * Raised when a class declares no {@code FieldOrder} fields and its superclass chain
 * provides none either, so there is nothing the loader could read into it.
 *
 * @author Eugene Savin
 */
public class MissingOrderedFieldsException extends ValidationException {

    private MissingOrderedFieldsException savedException = null;

    private Class clazz;

    public MissingOrderedFieldsException(Class clazz, MissingOrderedFieldsException savedException) {
        this.clazz = clazz;
        this.savedException = savedException;
    }

    public MissingOrderedFieldsException(Class clazz) {
        this.clazz = clazz;
    }

    public Class getClazz() {
        return clazz;
    }

    public MissingOrderedFieldsException getSavedException() {
        return savedException;
    }

    /**
     * The detail message. Before this override the exception carried its {@code Class}
     * fields but no message at all, so a log line or a {@code catch} that printed
     * {@code getMessage()} showed nothing but {@code null}.
     */
    @Override
    public String getMessage() {
        StringBuilder message = new StringBuilder("Class ").append(clazz.getName())
                .append(" declares no @FieldOrder fields: there is nothing to read from or"
                        + " write to the stream, so the class is not a structure");
        if (savedException != null) {
            message.append(" (its superclass chain provides no ordered fields either,")
                    .append(" starting with ").append(savedException.getClazz().getName()).append(")");
        }
        return message.toString();
    }
}
