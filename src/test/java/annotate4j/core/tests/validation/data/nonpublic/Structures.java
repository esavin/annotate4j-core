package annotate4j.core.tests.validation.data.nonpublic;

import java.lang.reflect.InvocationTargetException;

/**
 * Access to the package-private test structures from the tests of another package.
 *
 * @author Eugene Savin
 */
public final class Structures {

    private Structures() {
    }

    public static Class<?> pkgPrivateStructure() {
        return PkgPrivateStructure.class;
    }

    public static Object newPkgPrivateStructure() {
        try {
            return PkgPrivateStructure.class.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Class<?> pkgPrivateChild() {
        return PkgPrivateChild.class;
    }

    public static int readValue(Object structure) {
        return (Integer) read(structure, "getValue");
    }

    private static Object read(Object target, String getter) {
        try {
            return target.getClass().getMethod(getter).invoke(target);
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException(e);
        }
    }
}
