package annotate4j.core.exceptions;

/**
 * Raised by {@link annotate4j.core.Converter#convert} when a conversion fails.
 *
 * <p>Replaces the misspelled {@link ConvertationException} (there is no word
 * "convertation" in English). Extends it so that existing code catching
 * {@code ConvertationException} keeps catching conversion failures thrown as
 * {@code ConversionException}.
 *
 * @author Eugene Savin
 */
public class ConversionException extends ConvertationException {
    public ConversionException() {
    }

    public ConversionException(String message) {
        super(message);
    }

    public ConversionException(String message, Throwable cause) {
        super(message, cause);
    }

    public ConversionException(Throwable cause) {
        super(cause);
    }
}
