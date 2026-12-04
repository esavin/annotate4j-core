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
 * Tests for the setter/annotation caches of GenericLoader (issue 08).
 *
 * The caches are keyed only by {@link java.lang.reflect.Field}, but the cached setter was
 * resolved against the runtime class of a specific instance. With sibling subclasses that
 * each declare their own setter for a field inherited from a common parent, the second load
 * must resolve the second subclass's own setter; a cache shared across loader instances
 * reuses the first subclass's setter, which is not invocable on the second subclass at all
 * (java.lang.IllegalArgumentException: object is not an instance of declaring class).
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
