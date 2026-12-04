package annotate4j.core.exceptions;

/**
 * @author Eugene Savin
 * @deprecated misspelled name (there is no word "convertation" in English);
 *             use {@link ConversionException} instead, which extends this class
 *             so existing {@code catch (ConvertationException)} blocks keep working
 */
@Deprecated
public class ConvertationException extends Exception {
    public ConvertationException() {
    }

    public ConvertationException(String message) {
        super(message);
    }

    public ConvertationException(String message, Throwable cause) {
        super(message, cause);
    }

    public ConvertationException(Throwable cause) {
        super(cause);
    }
}
