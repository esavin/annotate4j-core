package annotate4j.core.bin.exceptions;

/**
 * Raised when a field value can not be copied from the parent object to the
 * inheritor during a class switch (see CastHelper). Replaces the former
 * print-to-stderr-and-skip handling, which silently left the field uncopied
 * (issue 12).
 *
 * @author Eugene Savin
 */
public class CastException extends FieldReadException {

    /**
     * Constructs a new exception with the specified detail message and cause.
     *
     * @param message the detail message (which is saved for later retrieval
     *                by the {@link #getMessage()} method)
     * @param cause   the cause (which is saved for later retrieval by the
     *                {@link #getCause()} method)
     */
    public CastException(String message, Throwable cause) {
        super(message, cause);
    }
}
