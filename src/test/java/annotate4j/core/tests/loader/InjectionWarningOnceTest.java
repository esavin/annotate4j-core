package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.Inject;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Plan task 5.2: the missing-setter injection WARNING of issue 13 must be logged once per
 * (field name, target class) pair per load tree, not once per injected instance.
 *
 * <p>A class file load broadcasts {@code constantPoolList} to every nested object, and the
 * millions of objects without a matching setter each produced one identical WARNING line —
 * about 1.7 million lines per {@code jrt:/java.base} sweep, which also measurably slowed the
 * load. The first occurrence of each pair still logs the same WARNING (a typo in
 * {@code @Inject.fieldName} must not stay silent, issue 13); the repetitions for further
 * instances of the same class add no information and are skipped.
 *
 * @author Eugene Savin
 */
public class InjectionWarningOnceTest {

    @Test
    public void testMissingSetterWarnsOncePerTargetClassPerLoad() throws Exception {
        // stream (big-endian ints): root.token=999, one.value=1, two.value=2, three.value=3
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(buf);
        dos.writeInt(999);
        dos.writeInt(1);
        dos.writeInt(2);
        dos.writeInt(3);

        Logger logger = Logger.getLogger(InputStreamLoader.class.getName());
        Level previousLevel = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = warningCollectingHandler(records);
        logger.addHandler(handler);
        logger.setLevel(Level.WARNING);
        try {
            RootStructure root = new RootStructure();
            Object result = new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()), root).load();

            Assert.assertSame(result, root);
            Assert.assertEquals(root.getToken(), 999, "the root's own field must be read");
            Assert.assertEquals(root.getOne().getValue(), 1, "the first child's field must be read");
            Assert.assertEquals(root.getTwo().getValue(), 2, "the second child's field must be read");
            Assert.assertEquals(root.getThree().getValue(), 3, "the third child's field must be read");

            int childWarnings = 0;
            int otherChildWarnings = 0;
            int setterWarnings = 0;
            for (LogRecord record : records) {
                if (record.getLevel().intValue() != Level.WARNING.intValue() || record.getMessage() == null
                        || !record.getMessage().contains("no suitable setter found")) {
                    continue;
                }
                setterWarnings++;
                Assert.assertTrue(record.getMessage().contains("token"),
                        "the WARNING must keep naming the field: " + record.getMessage());
                if (record.getMessage().contains(ChildStructure.class.getName())) {
                    childWarnings++;
                } else if (record.getMessage().contains(OtherChildStructure.class.getName())) {
                    otherChildWarnings++;
                }
            }
            Assert.assertEquals(childWarnings, 1,
                    "two instances of the same class without the setter must produce exactly ONE "
                            + "WARNING per load tree (plan task 5.2): the repetition added no "
                            + "information, but the first occurrence (a possible typo in "
                            + "@Inject.fieldName, issue 13) must still be logged");
            Assert.assertEquals(otherChildWarnings, 1,
                    "a different target class without the setter must produce its own one WARNING");
            Assert.assertEquals(setterWarnings, 2,
                    "no WARNING may be logged for any other (field, target class) pair");
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    @Test
    public void testDirectCallWarnsOncePerPairPerCall() throws Exception {
        // the public 2-arg injectVariable has no load tree to share the warn-once state
        // with: a fresh set per call keeps it behavior-compatible — every manual call warns
        // once per (key, target class) pair, exactly like before the deduplication
        Logger logger = Logger.getLogger(InputStreamLoader.class.getName());
        Level previousLevel = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = warningCollectingHandler(records);
        logger.addHandler(handler);
        logger.setLevel(Level.WARNING);
        try {
            Map<String, Object> injectedVariable = new HashMap<>();
            injectedVariable.put("typoField", Integer.valueOf(123));

            InputStreamLoader.injectVariable(new NoSetterTarget(), injectedVariable);
            InputStreamLoader.injectVariable(new NoSetterTarget(), injectedVariable);

            int warnings = 0;
            for (LogRecord record : records) {
                if (record.getLevel().intValue() == Level.WARNING.intValue()
                        && record.getMessage() != null && record.getMessage().contains("typoField")) {
                    warnings++;
                }
            }
            Assert.assertEquals(warnings, 2, "each direct call of the 2-arg injectVariable must "
                    + "warn once per pair, so two calls produce two WARNINGs");
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    private static Handler warningCollectingHandler(List<LogRecord> records) {
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handler.setLevel(Level.WARNING);
        return handler;
    }

    public static class RootStructure {
        @FieldOrder(index = 1)
        private int token;

        @FieldOrder(index = 2)
        @Inject(fieldName = "token")
        private ChildStructure one;

        @FieldOrder(index = 3)
        private ChildStructure two;

        @FieldOrder(index = 4)
        private OtherChildStructure three;

        public int getToken() {
            return token;
        }

        public void setToken(int token) {
            this.token = token;
        }

        public ChildStructure getOne() {
            return one;
        }

        public void setOne(ChildStructure one) {
            this.one = one;
        }

        public ChildStructure getTwo() {
            return two;
        }

        public void setTwo(ChildStructure two) {
            this.two = two;
        }

        public OtherChildStructure getThree() {
            return three;
        }

        public void setThree(OtherChildStructure three) {
            this.three = three;
        }
    }

    public static class ChildStructure {
        @FieldOrder(index = 1)
        private int value;

        // no setToken: the injected 'token' matches nothing in this class

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class OtherChildStructure {
        @FieldOrder(index = 1)
        private int value;

        // no setToken: the injected 'token' matches nothing in this class either

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class NoSetterTarget {
        // no setTypoField: the injection key matches nothing in this class
    }
}
