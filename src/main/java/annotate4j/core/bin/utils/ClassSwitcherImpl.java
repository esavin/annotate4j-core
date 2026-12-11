package annotate4j.core.bin.utils;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.exceptions.ResolveException;
import annotate4j.core.bin.exceptions.ResolvedClassNotFoundException;
import annotate4j.core.exceptions.InheritorNotFoundException;
import annotate4j.core.bin.loader.InputStreamLoader;

import java.lang.reflect.Constructor;
import java.util.*;

/**
 * @author Eugene Savin
 */
public class ClassSwitcherImpl<T, V extends T> implements ClassSwitcher<T, V> {
    private List<ExternalClassProvider> externalClassProviders = new ArrayList<ExternalClassProvider>();

    /**
     * Resolves the inheritor of {@code object}. The injection map arrives as a method
     * parameter (it is already part of the {@link ClassSwitcher} contract) and is used
     * only within this call: the switcher keeps no per-call state, so one switcher
     * instance can be shared by the whole loader clone tree — and by concurrent loads —
     * without races on the injected values (issue 13).
     *
     * <p>The inheritor is created through its no-argument constructor, which comes from
     * the cache of {@link MemberCache#noArgConstructor(Class)}: one value per class —
     * at most one computation per racing thread —, reused by every further switch to
     * it, where the lookup used to run for every instance. The instantiation itself
     * stays here — {@code Constructor.newInstance} checks access against its caller —
     * and so does the failure: a class without a no-argument constructor, an abstract
     * class, an inaccessible constructor and a constructor that throws fail every
     * switch with the same {@link ResolveException} and the same cause as before the
     * cache; on a cached miss the lookup runs once more, so that the
     * {@code NoSuchMethodException} of the JDK itself is the cause.
     */
    public V switchClass(T object, Map<String, Object> injectedVariable) throws ResolveException {
        if (!ReflectionHelper.isDirectImplementsOrExtends(object.getClass(), HasSubclass.class)) {
            return (V) object;
        }
        HasSubclass hs = (HasSubclass) object;
        // The instance is NOT re-injected here. Every injected value it accepts was
        // injected when the loader created it, before its own fields were read
        // (GenericLoader.readNestedClassInstance), so a value read from the stream
        // afterwards is the truth. Re-injecting the - possibly stale - map into the
        // populated instance overwrote it: a structure with an own field named like an
        // injected variable ended up with the ancestor's value instead of the one read
        // from the stream, and so did a root structure whose @Inject named a field that
        // is read after the @Inject declaration.
        Class<V> clazz = null;
        String key = "";
        try {
            clazz = hs.getSubclass();
        } catch (InheritorNotFoundException infe) {
            key = infe.getKey();
            if (externalClassProviders != null) {
                for (ExternalClassProvider ecp : externalClassProviders) {
                    clazz = ecp.getExternalClass(object, key);
                    if (clazz != null) {
                        break;
                    }
                }
            }
        }


        if (clazz == null) {
            throw new ResolvedClassNotFoundException(object.getClass().getName(), key);
        }
        try {
            // the constructor comes from the cache of MemberCache.noArgConstructor:
            // one value per class, at most one computation per racing thread; the
            // instantiation stays here, because Constructor.newInstance checks
            // access against its caller
            Constructor<?> constructor = MemberCache.noArgConstructor(clazz);
            if (constructor == null) {
                // a cached miss: the lookup throws the NoSuchMethodException of the JDK
                constructor = clazz.getDeclaredConstructor();
            }
            V instance = (V) constructor.newInstance();
            if (injectedVariable != null) {
                InputStreamLoader.injectVariable(instance, injectedVariable);
            }
            return instance;
        } catch (ReflectiveOperationException e) {
            // NoSuchMethodException: no no-arg constructor; InstantiationException: abstract
            // class or interface; IllegalAccessException: inaccessible constructor;
            // InvocationTargetException: the constructor itself threw
            throw new ResolveException("Can not instantiate new instance of " + clazz.getName() + " class", e);
        }
    }




    public void setExternalClassProviders(List<ExternalClassProvider> externalClassProviders) {
        this.externalClassProviders = externalClassProviders;
    }
}
