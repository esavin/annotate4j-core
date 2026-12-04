package annotate4j.core.bin.utils;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.exceptions.ResolveException;

import java.util.Map;

/**
 * Provides mechanism to switch class <code>T</code> to its subclass <code>V</code>
 * This mechanism will be performed if <code>T</code> implements {@link HasSubclass}
 * interface (or its deprecated predecessor {@code HasInheritor})
 *
 * @author Eugene Savin
 */
public interface ClassSwitcher<T, V extends T> {
    public V switchClass(T object, Map<String, Object> injectedVariable) throws ResolveException;
}
