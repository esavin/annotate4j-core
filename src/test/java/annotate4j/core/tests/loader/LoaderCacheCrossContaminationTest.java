package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Tests for the setter cache behind GenericLoader (issue 08).
 *
 * The cache is {@code MemberCache.setter(Class, Field)}: one map per runtime class,
 * keyed by the {@link java.lang.reflect.Field}, shared by every loader instance and
 * every load for the life of the class. With sibling subclasses that each declare
 * their own setter for a field inherited from a common parent, each sibling must get
 * its own setter; a cache keyed by the {@code Field} alone would reuse the first
 * subclass's setter for the second, which is not invocable on the second subclass at
 * all (java.lang.IllegalArgumentException: object is not an instance of declaring
 * class).
 *
 * Note: a plain "override the parent's setter" scenario cannot demonstrate the defect,
 * because Method.invoke dispatches virtually to the runtime override anyway; the failure
 * needs the cached Method's declaring class to be unrelated to the second instance.
 *
 * @author Eugene Savin
 */
public class LoaderCacheCrossContaminationTest {

    @Test
    public void testSiblingSubclassesEachUseTheirOwnSetter() throws Exception {
        // stream: int value 42 (big-endian)
        byte[] data = {0, 0, 0, 42};

        Object resultA = new InputStreamLoader(new ByteArrayInputStream(data), new SubA()).load();
        Assert.assertEquals(((SubA) resultA).getValue(), 42,
                "the first subclass must receive the value read from the stream");
        Assert.assertEquals(((SubA) resultA).getSetterOwner(), "A",
                "the first subclass must be populated through its own setter");

        Object resultB = new InputStreamLoader(new ByteArrayInputStream(data), new SubB()).load();
        Assert.assertEquals(((SubB) resultB).getValue(), 42,
                "the second subclass must receive the value read from the stream, "
                        + "not reuse the setter cached for the first subclass");
        Assert.assertEquals(((SubB) resultB).getSetterOwner(), "B",
                "the second subclass must be populated through its own setter");
    }

    /**
     * Issue 11: the setter is resolved against the runtime class of the instance being
     * read, and that class is part of the key of the cache — which every clone of one
     * load tree shares with every other load, {@code MemberCache.setter(Class, Field)}.
     * When one root structure contains nested fields of two sibling subclasses that both
     * inherit the same field from a common parent, the loader of the second sibling must
     * not receive the setter cached for the first one: that Method is not invocable on
     * the second sibling's instance at all (a raw {@code IllegalArgumentException}
     * escapes load() on the unfixed code).
     */
    @Test
    public void testSiblingNestedStructuresInOneLoadTreeUseTheirOwnSetters() throws Exception {
        // stream: two big-endian ints — the value of the SubA field, then of the SubB field
        byte[] data = {0, 0, 0, 42, 0, 0, 0, 43};

        RootWithSiblings root = new RootWithSiblings();
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), root).load();

        RootWithSiblings loaded = (RootWithSiblings) result;
        Assert.assertEquals(loaded.getA().getValue(), 42,
                "the first sibling must receive the first value read from the stream");
        Assert.assertEquals(loaded.getA().getSetterOwner(), "A",
                "the first sibling must be populated through its own setter");
        Assert.assertEquals(loaded.getB().getValue(), 43,
                "the second sibling must receive the second value read from the stream, "
                        + "not fail on a setter cached for the first sibling");
        Assert.assertEquals(loaded.getB().getSetterOwner(), "B",
                "the second sibling must be populated through its own setter");
    }

    /**
     * Issue 11 for the string-read path: readString() asks the cache again for the setter
     * of the field — through GenericLoader.setterOf —, so a String field inherited from a
     * common parent must resolve each sibling's own setter as well.
     */
    @Test
    public void testSiblingNestedStringStructuresInOneLoadTreeUseTheirOwnSetters() throws Exception {
        // stream: two null-terminated strings (the default string format)
        byte[] data = {'x', 0, 'y', 0};

        RootWithStringSiblings root = new RootWithStringSiblings();
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), root).load();

        RootWithStringSiblings loaded = (RootWithStringSiblings) result;
        Assert.assertEquals(loaded.getA().getName(), "x",
                "the first sibling must receive the first string read from the stream");
        Assert.assertEquals(loaded.getA().getSetterOwner(), "A",
                "the first sibling must be populated through its own string setter");
        Assert.assertEquals(loaded.getB().getName(), "y",
                "the second sibling must receive the second string read from the stream, "
                        + "not fail on a string setter cached for the first sibling");
        Assert.assertEquals(loaded.getB().getSetterOwner(), "B",
                "the second sibling must be populated through its own string setter");
    }

    /**
     * Issue 11, cache-hit path: repeated nested structures of the SAME type — in one load
     * tree or in a later load — share one (runtime class, field) pair of the cache and
     * must keep sharing its cached setter: the runtime class being part of the key gives
     * every class its own setter and still computes each pair only once.
     */
    @Test
    public void testRepeatedNestedStructuresOfSameTypeAreBothPopulated() throws Exception {
        byte[] data = {0, 0, 0, 7, 0, 0, 0, 8};

        RootWithSameTypeTwice root = new RootWithSameTypeTwice();
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), root).load();

        RootWithSameTypeTwice loaded = (RootWithSameTypeTwice) result;
        Assert.assertEquals(loaded.getFirst().getValue(), 7,
                "the first element of the repeated type must receive the first value");
        Assert.assertEquals(loaded.getFirst().getSetterOwner(), "A",
                "the first element of the repeated type must use the type's own setter");
        Assert.assertEquals(loaded.getSecond().getValue(), 8,
                "the second element of the repeated type must receive the second value "
                        + "(the cached setter is reused)");
        Assert.assertEquals(loaded.getSecond().getSetterOwner(), "A",
                "the second element of the repeated type must use the type's own setter");
    }

    @Test
    public void testParallelLoadsOfDifferentStructuresCompleteWithCorrectResults() throws Exception {
        // best-effort thread-safety regression: two structures loaded concurrently in a loop
        final int iterations = 100;
        final byte[] dataA = {0, 0, 0, 7};
        final byte[] dataB = {0, 0, 0, 0, 0, 0, 0, 9};

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Callable<Void> loadA = new Callable<Void>() {
                public Void call() throws Exception {
                    for (int i = 0; i < iterations; i++) {
                        Object result = new InputStreamLoader(new ByteArrayInputStream(dataA), new ParallelStructA()).load();
                        Assert.assertEquals(((ParallelStructA) result).getAlpha(), 7,
                                "parallel load of structure A returned a wrong value at iteration " + i);
                    }
                    return null;
                }
            };
            Callable<Void> loadB = new Callable<Void>() {
                public Void call() throws Exception {
                    for (int i = 0; i < iterations; i++) {
                        Object result = new InputStreamLoader(new ByteArrayInputStream(dataB), new ParallelStructB()).load();
                        Assert.assertEquals(((ParallelStructB) result).getBeta(), 9L,
                                "parallel load of structure B returned a wrong value at iteration " + i);
                    }
                    return null;
                }
            };
            Future<Void> futureA = executor.submit(loadA);
            Future<Void> futureB = executor.submit(loadB);
            futureA.get(60, TimeUnit.SECONDS);
            futureB.get(60, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    public static class Parent {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        protected void setValue(int value) {
            this.value = value;
        }
    }

    public static class SubA extends Parent {
        private String setterOwner;

        public void setValue(int value) {
            super.setValue(value);
            setterOwner = "A";
        }

        public String getSetterOwner() {
            return setterOwner;
        }
    }

    public static class SubB extends Parent {
        private String setterOwner;

        public void setValue(int value) {
            super.setValue(value);
            setterOwner = "B";
        }

        public String getSetterOwner() {
            return setterOwner;
        }
    }

    /**
     * A root structure holding one nested field of each sibling subclass: reading it in one
     * load asks the cache — shared by the whole clone tree and by every other load — for
     * the setter of one and the same field on two runtime classes (issue 11).
     */
    public static class RootWithSiblings {
        @FieldOrder(index = 1)
        private SubA a;
        @FieldOrder(index = 2)
        private SubB b;

        public SubA getA() {
            return a;
        }

        public void setA(SubA a) {
            this.a = a;
        }

        public SubB getB() {
            return b;
        }

        public void setB(SubB b) {
            this.b = b;
        }
    }

    /**
     * A root structure holding two nested fields of the SAME sibling subclass: the second
     * read asks the cache for the same (runtime class, field) pair and reuses the setter
     * cached by the first (issue 11, cache-hit path).
     */
    public static class RootWithSameTypeTwice {
        @FieldOrder(index = 1)
        private SubA first;
        @FieldOrder(index = 2)
        private SubA second;

        public SubA getFirst() {
            return first;
        }

        public void setFirst(SubA first) {
            this.first = first;
        }

        public SubA getSecond() {
            return second;
        }

        public void setSecond(SubA second) {
            this.second = second;
        }
    }

    public static class StringParent {
        @FieldOrder(index = 1)
        private String name;

        public String getName() {
            return name;
        }

        protected void setName(String name) {
            this.name = name;
        }
    }

    public static class StringSubA extends StringParent {
        private String setterOwner;

        public void setName(String name) {
            super.setName(name);
            setterOwner = "A";
        }

        public String getSetterOwner() {
            return setterOwner;
        }
    }

    public static class StringSubB extends StringParent {
        private String setterOwner;

        public void setName(String name) {
            super.setName(name);
            setterOwner = "B";
        }

        public String getSetterOwner() {
            return setterOwner;
        }
    }

    /**
     * String-field counterpart of {@link RootWithSiblings}: readString() asks the cache for
     * the setter of the field as well, through GenericLoader.setterOf (issue 11).
     */
    public static class RootWithStringSiblings {
        @FieldOrder(index = 1)
        private StringSubA a;
        @FieldOrder(index = 2)
        private StringSubB b;

        public StringSubA getA() {
            return a;
        }

        public void setA(StringSubA a) {
            this.a = a;
        }

        public StringSubB getB() {
            return b;
        }

        public void setB(StringSubB b) {
            this.b = b;
        }
    }

    public static class ParallelStructA {
        @FieldOrder(index = 1)
        private int alpha;

        public int getAlpha() {
            return alpha;
        }

        public void setAlpha(int alpha) {
            this.alpha = alpha;
        }
    }

    public static class ParallelStructB {
        @FieldOrder(index = 1)
        private long beta;

        public long getBeta() {
            return beta;
        }

        public void setBeta(long beta) {
            this.beta = beta;
        }
    }
}
