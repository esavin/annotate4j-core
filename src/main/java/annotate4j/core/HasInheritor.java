package annotate4j.core;

import annotate4j.core.exceptions.InheritorNotFoundException;

import java.util.Collection;

/**
 * @author Eugene Savin
 * @deprecated "inheritor" in the meaning of "subclass" is a calque; use
 *             {@link HasSubclass} instead. This interface extends it with default
 *             bridges ({@link #getSubclass()} delegates to {@link #getInheritor()},
 *             {@link #getSubclasses()} to {@link #getInheritors()}), so existing
 *             implementations keep compiling and working unchanged
 */
@Deprecated
public interface HasInheritor<T> extends HasSubclass<T> {

    public Class<? extends T> getInheritor() throws InheritorNotFoundException;

    public Collection<Class<? extends T>> getInheritors();

    @Override
    default Class<? extends T> getSubclass() throws InheritorNotFoundException {
        return getInheritor();
    }

    @Override
    default Collection<Class<? extends T>> getSubclasses() {
        return getInheritors();
    }

}
