package annotate4j.core;

import annotate4j.core.exceptions.ConvertationException;
import annotate4j.core.exceptions.UnsupportedGenericClassesException;

/**
 * @author Eugene Savin
 */
public interface Converter<F, T> {

    /**
     * Declares the deprecated misspelled supertype {@link ConvertationException} (not the
     * narrower {@code ConversionException}) until the next major release: an overriding
     * method may not widen its throws clause, so declaring the subtype would break source
     * compatibility of existing implementations written against the old interface.
     * New implementations may throw the narrower {@code ConversionException}.
     */
    @SuppressWarnings("deprecation")
    public T convert(F from, T to) throws UnsupportedGenericClassesException, ConvertationException;
}
