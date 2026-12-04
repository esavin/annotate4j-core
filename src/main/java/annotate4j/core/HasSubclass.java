package annotate4j.core;

import annotate4j.core.exceptions.InheritorNotFoundException;

import java.util.Collection;

/**
 * Marks a structure class that can be switched to a concrete subclass while loading:
 * after the fields of this class are read, the loader asks the instance for the actual
 * subclass and continues loading on it (see
 * {@link annotate4j.core.bin.utils.ClassSwitcher}).
 *
 * <p>Replaces the deprecated {@link HasInheritor} ("inheritor" in the meaning of
 * "subclass" is a calque; the standard Java terminology is {@code subclass}).
 *
 * @author Eugene Savin
 */
public interface HasSubclass<T> {

    public Class<? extends T> getSubclass() throws InheritorNotFoundException;

    public Collection<Class<? extends T>> getSubclasses();

}
