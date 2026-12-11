package annotate4j.core.bin.utils;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.exceptions.ResolveException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * The instantiation of the inheritor of a class switch stays in the class that makes it
 * today (loader performance plan, task B.3): {@code MemberCache} resolves the
 * {@code Constructor} of a class and never calls {@code newInstance}, because the access
 * check of {@code Constructor.newInstance} is made against the caller. The site of the
 * loader is pinned by {@code PackagePrivateConstructorLoadTest} and the sites of the
 * dumper by {@code PackagePrivateGetterDumpTest}; the site of the class switch,
 * {@code ClassSwitcherImpl.switchClass}, is pinned here.
 *
 * <p>The test lives in the package of {@code ClassSwitcherImpl} because that is where a
 * constructor that is not public makes a difference for the switcher: a package-private
 * no-argument constructor of a fixture of this package is invocable from the switcher
 * and from no class of another package. The first case loads a structure that is
 * switched to an inheritor with such a constructor and must get the inheritor back —
 * a caller of {@code newInstance} of another package fails that load with an
 * {@code IllegalAccessException} before the first field of the inheritor is read.
 *
 * <p>Such a constructor can not tell {@code ClassSwitcherImpl} from any other class of
 * its package, {@code MemberCache} among them: between those the call makes no
 * difference today. The second case pins the caller by name instead. The constructor of
 * the inheritor throws, and on the stack trace of its exception — at the bottom of the
 * cause chain of the failed load — the frame below {@code Constructor.newInstance} is
 * {@code ClassSwitcherImpl.switchClass}. A call moved into any other class, of this
 * package or of another one, fails there.
 *
 * @author Eugene Savin
 */
public class PackagePrivateConstructorSwitchTest {

    /**
     * One load of a structure that is switched to an inheritor whose no-argument
     * constructor is package-private: the switcher, which is in this package,
     * instantiates the inheritor through it, and the load returns the inheritor with
     * its fields read. A caller of {@code newInstance} outside this package would fail
     * the load before the first field of the inheritor is read.
     */
    @Test
    public void testAnInheritorWithAPackagePrivateConstructorIsInstantiatedByTheSwitcher() throws Exception {
        Assert.assertTrue(Modifier.isPublic(SwitchChild.class.getModifiers()),
                "precondition: the class of the inheritor is public — only its constructor is not");
        Assert.assertEquals(SwitchChild.class.getDeclaredConstructor().getModifiers(), 0,
                "precondition: the no-argument constructor is package-private — accessible to a caller of this package alone");

        Object loaded;
        try {
            loaded = load(record(), new SwitchRoot());
        } catch (FieldReadException e) {
            throw new AssertionError("the switch must instantiate the inheritor: its constructor is invocable from"
                    + " ClassSwitcherImpl, which is in this package", e);
        }
        Assert.assertEquals(loaded.getClass(), SwitchChild.class,
                "the loaded object must be of the inheritor class");
        SwitchChild child = (SwitchChild) loaded;
        Assert.assertEquals(child.getSelector(), 7, "the field of the root, read before the switch");
        Assert.assertEquals(child.getOwn(), 42, "the own field of the inheritor, read after the switch");
    }

    /**
     * An inheritor whose constructor throws: the load fails with the
     * {@code FieldReadException} that wraps the {@code ResolveException} of the switch,
     * and the exception of the constructor is at the bottom of the cause chain. Its
     * stack trace names the caller of {@code Constructor.newInstance} — the class the
     * access check is made against —, and it has to be {@code ClassSwitcherImpl}:
     * the frame below {@code Constructor.newInstance} is {@code switchClass}. The
     * constructor is public here, so that the accessibility plays no part: only the
     * name of the caller decides.
     */
    @Test
    public void testTheInheritorIsInstantiatedByTheClassSwitcherItself() throws Exception {
        Assert.assertTrue(Modifier.isPublic(ThrowingChild.class.getDeclaredConstructor().getModifiers()),
                "precondition: the constructor of the inheritor is public — the accessibility plays no part here");

        FieldReadException failure = failureOf(record(), new ThrowingRoot());
        Assert.assertEquals(failure.getMessage(), ResolveException.class.getName()
                        + ": Can not instantiate new instance of " + ThrowingChild.class.getName() + " class",
                "the load wraps the ResolveException of the switch as it is");
        Assert.assertTrue(failure.getCause() instanceof ResolveException,
                "the cause must be the ResolveException of the switch, was: " + failure.getCause());
        Assert.assertEquals(failure.getCause().getMessage(),
                "Can not instantiate new instance of " + ThrowingChild.class.getName() + " class");
        Assert.assertEquals(failure.getCause().getCause().getClass(), InvocationTargetException.class,
                "the cause of the switch: the constructor itself threw");
        Assert.assertEquals(failure.getCause().getCause().getCause().getClass(), IllegalStateException.class,
                "the exception of the constructor must be at the bottom, was: "
                        + failure.getCause().getCause().getCause());
        Assert.assertEquals(failure.getCause().getCause().getCause().getMessage(), "constructor failure",
                "the message of the exception of the constructor");
        assertInstantiatedByTheSwitcher(failure.getCause().getCause().getCause());
    }

    /**
     * The exception was thrown inside the constructor of the inheritor, so its stack
     * trace runs through {@code Constructor.newInstance}; the frame below it is the
     * class that called that method — the JVM checks the access against exactly that
     * class. It has to be {@code ClassSwitcherImpl.switchClass}. The frames of the
     * reflection machinery of the JDK that a JVM shows above {@code Constructor.newInstance}
     * are not looked at, and the caller is the first frame below it that does not belong
     * to that machinery, so that the test reads the same on a JVM that shows one more
     * of them there.
     */
    private static void assertInstantiatedByTheSwitcher(Throwable thrownByTheConstructor) {
        StackTraceElement[] trace = thrownByTheConstructor.getStackTrace();
        int caller = -1;
        for (int i = 0; i + 1 < trace.length; i++) {
            StackTraceElement frame = trace[i];
            if (frame.getClassName().equals(Constructor.class.getName())
                    && frame.getMethodName().equals("newInstance")) {
                caller = i + 1;
                break;
            }
        }
        Assert.assertTrue(caller >= 0,
                "the stack trace must run through Constructor.newInstance, was " + Arrays.toString(trace));
        while (caller + 1 < trace.length && isOfTheReflectionOfTheJdk(trace[caller])) {
            caller++;
        }
        Assert.assertEquals(trace[caller].getClassName(), ClassSwitcherImpl.class.getName(),
                "the frame below Constructor.newInstance must be the class switcher:"
                        + " Constructor.newInstance checks access against its caller, was " + Arrays.toString(trace));
        Assert.assertEquals(trace[caller].getMethodName(), "switchClass",
                "and the method of the call, was " + Arrays.toString(trace));
    }

    private static boolean isOfTheReflectionOfTheJdk(StackTraceElement frame) {
        return frame.getClassName().startsWith("java.lang.reflect.")
                || frame.getClassName().startsWith("jdk.internal.reflect.");
    }

    private static Object load(byte[] data, Object instance) throws FieldReadException {
        return new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
    }

    /**
     * Loads {@code instance} from {@code data} and returns the
     * {@code FieldReadException} of the load; fails when the load succeeds or ends
     * with anything else.
     */
    private static FieldReadException failureOf(byte[] data, Object instance) {
        try {
            load(data, instance);
        } catch (FieldReadException e) {
            return e;
        }
        throw new AssertionError("the load must fail: the constructor of the inheritor throws");
    }

    /** The stream of the class switch: the selector of the root, then the own field of the inheritor. */
    private static byte[] record() throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(7);
        out.writeInt(42);
        return buf.toByteArray();
    }

    /** The root of the first case: its field is read, then it is switched to {@link SwitchChild}. */
    public static class SwitchRoot implements HasSubclass<SwitchRoot> {
        @FieldOrder(index = 1)
        private int selector;

        public int getSelector() {
            return selector;
        }

        public void setSelector(int selector) {
            this.selector = selector;
        }

        @Override
        public Class<? extends SwitchRoot> getSubclass() {
            return SwitchChild.class;
        }

        @Override
        public Collection<Class<? extends SwitchRoot>> getSubclasses() {
            return List.of(SwitchChild.class);
        }
    }

    /**
     * The inheritor of the first case: a public class whose no-argument constructor is
     * package-private. The switcher finds the constructor by reflection — its
     * accessibility does not matter for the lookup — and can invoke it only because it
     * is in this package.
     */
    public static class SwitchChild extends SwitchRoot {
        @FieldOrder(index = 2)
        private int own;

        SwitchChild() {
        }

        public int getOwn() {
            return own;
        }

        public void setOwn(int own) {
            this.own = own;
        }
    }

    /** The root of the second case: its field is read, then it is switched to {@link ThrowingChild}. */
    public static class ThrowingRoot implements HasSubclass<ThrowingRoot> {
        @FieldOrder(index = 1)
        private int selector;

        public int getSelector() {
            return selector;
        }

        public void setSelector(int selector) {
            this.selector = selector;
        }

        @Override
        public Class<? extends ThrowingRoot> getSubclass() {
            return ThrowingChild.class;
        }

        @Override
        public Collection<Class<? extends ThrowingRoot>> getSubclasses() {
            return List.of(ThrowingChild.class);
        }
    }

    /** The inheritor of the second case: its public constructor throws, so the switch fails on every load. */
    public static class ThrowingChild extends ThrowingRoot {
        @FieldOrder(index = 2)
        private int own;

        public ThrowingChild() {
            throw new IllegalStateException("constructor failure");
        }

        public int getOwn() {
            return own;
        }

        public void setOwn(int own) {
            this.own = own;
        }
    }
}
